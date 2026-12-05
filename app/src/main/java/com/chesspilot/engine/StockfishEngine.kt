package com.chesspilot.engine

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.chesspilot.chess.ChessRulesResult
import com.chesspilot.chess.ChessRulesValidator
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class EngineCandidate(
    val multipv: Int,
    val moveUci: String,
    val scoreCentipawns: Int,
    val depth: Int,
    val score: EngineScore? = null,
    val scorePerspective: ScorePerspective = ScorePerspective.SIDE_TO_MOVE
)

data class EngineAnalysis(
    val bestMoveUci: String,
    val ponderMoveUci: String?,
    val depth: Int?,
    val score: String?,
    val principalVariationUci: List<String>,
    val candidates: List<EngineCandidate> = emptyList(),
    val searchTimeMs: Long = 0L,
    val scoreDetail: EngineScore? = null,
    val scorePerspective: ScorePerspective = ScorePerspective.SIDE_TO_MOVE,
    val selectiveDepth: Int? = null,
    val nodes: Long? = null,
    val searchComplete: Boolean = true
)

sealed interface EngineResult {
    data class Success(val analysis: EngineAnalysis) : EngineResult
    data class Failure(val reason: String, val searchTimeMs: Long = 0L) : EngineResult
}

/** Persistent UCI adapter backed by the offline Stockfish.js 19 Lite single-threaded WASM worker. */
class StockfishEngine(context: Context) : Closeable {
    private val activity = context as? Activity
        ?: throw IllegalArgumentException("StockfishEngine memerlukan Activity context untuk WebView lokal.")
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val requestGeneration = AtomicLong(0)
    private val interruptedSearchMs = AtomicLong(0L)
    @Volatile private var activeSearchStartedAtNanos = 0L
    private val executor = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue())
    private val requestLock = Any()
    private val outputQueue = LinkedBlockingQueue<String>()
    private val assetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", object : WebViewAssetLoader.PathHandler {
            override fun handle(path: String): WebResourceResponse? = try {
                val mimeType = when {
                    path.endsWith(".wasm", ignoreCase = true) -> "application/wasm"
                    path.endsWith(".js", ignoreCase = true) -> "text/javascript"
                    path.endsWith(".html", ignoreCase = true) -> "text/html"
                    else -> "application/octet-stream"
                }
                WebResourceResponse(mimeType, null, appContext.assets.open(path))
            } catch (_: IOException) {
                null
            }
        })
        .build()

    @Volatile private var webView: WebView? = null
    @Volatile private var pageReady = CountDownLatch(1)
    @Volatile private var workerError: String? = null
    @Volatile private var searching = false
    @Volatile private var initialized = false
    @Volatile private var closed = false

    /** True only after the WebView worker completed UCI + isready initialization. */
    val isReady: Boolean
        get() = initialized && !closed && workerError == null

    init {
        check(Looper.myLooper() == Looper.getMainLooper()) {
            "StockfishEngine harus dibuat pada main thread Android."
        }
        mainHandler.post { createWorkerWebView() }
    }

    /** Initialize the persistent worker off the UI thread without running a search. */
    fun warmUp(callback: ((Boolean, String?) -> Unit)? = null) {
        if (closed || initialized) {
            callback?.let { done -> mainHandler.post { done(isReady, workerError) } }
            return
        }
        executor.execute {
            val result = runCatching { ensureEngine() }
            result.onFailure { resetWorker() }
            callback?.let { done ->
                val error = result.exceptionOrNull()?.message
                mainHandler.post { if (!closed) done(result.isSuccess && isReady, error) }
            }
        }
    }

    fun analyze(fen: String, depth: Int = 12, callback: (EngineResult) -> Unit) {
        enqueue(fen, depth, movetimeMs = null, validate = true, multiPv = 1, callback = callback)
    }

    /** Analyze a position with a small ranked set for non-automated previews. */
    fun analyzeCandidates(fen: String, callback: (EngineResult) -> Unit) {
        enqueue(fen, depth = 12, movetimeMs = null, validate = true, multiPv = 4, callback = callback)
    }

    /** Analyze one position with a UCI movetime limit instead of a fixed depth. */
    fun analyzeForTime(fen: String, movetimeMs: Long, callback: (EngineResult) -> Unit) {
        require(movetimeMs in 1L..120_000L) { "Waktu pencarian harus 1–120000 ms." }
        enqueue(fen, depth = 12, movetimeMs = movetimeMs, validate = true, multiPv = 1, callback = callback)
    }

    /** Time-limited MultiPV search for Elo-based candidate selection. */
    fun analyzeCandidatesForTime(
        fen: String,
        movetimeMs: Long,
        multiPv: Int = 8,
        callback: (EngineResult) -> Unit
    ) {
        require(movetimeMs in 1L..120_000L) { "Waktu pencarian harus 1–120000 ms." }
        require(multiPv in 1..16) { "MultiPV harus berada di antara 1 dan 16." }
        enqueue(fen, depth = 12, movetimeMs = movetimeMs, validate = true, multiPv = multiPv, callback = callback)
    }

    /** Use only when the caller has already validated this exact FEN. */
    fun analyzeValidated(fen: String, depth: Int = 12, callback: (EngineResult) -> Unit) {
        enqueue(fen, depth, movetimeMs = null, validate = false, multiPv = 1, callback = callback)
    }

    private fun enqueue(
        fen: String,
        depth: Int,
        movetimeMs: Long?,
        validate: Boolean,
        multiPv: Int,
        callback: (EngineResult) -> Unit
    ) {
        require(depth in 1..20) { "Depth harus berada di antara 1 dan 20." }
        synchronized(requestLock) {
            if (closed) return
            val requestId = requestGeneration.incrementAndGet()
            executor.queue.clear()
            if (searching) interruptActiveSearch()
            executor.execute {
                if (closed || requestId != requestGeneration.get()) return@execute
                val result = runAnalysis(fen, depth, movetimeMs, requestId, validate, multiPv)
                if (!closed && requestId == requestGeneration.get()) callback(result)
            }
        }
    }

    private fun runAnalysis(
        fen: String,
        depth: Int,
        movetimeMs: Long?,
        requestId: Long,
        validate: Boolean,
        multiPv: Int
    ): EngineResult {
        if (closed) return EngineResult.Failure("Engine sudah ditutup.")
        if (validate) {
            when (val validation = ChessRulesValidator.inspect(fen)) {
                is ChessRulesResult.Invalid -> return EngineResult.Failure(validation.reason)
                is ChessRulesResult.Valid -> Unit
            }
        }
        if (closed || requestId != requestGeneration.get()) {
            return EngineResult.Failure("Analisis digantikan posisi terbaru.")
        }

        var searchStartedAtNanos = 0L
        var searchElapsedMs = 0L
        return try {
            ensureEngine()
            synchronized(requestLock) {
                if (closed || requestId != requestGeneration.get()) {
                    return EngineResult.Failure("Analisis digantikan posisi terbaru.")
                }
                sendCommand("setoption name MultiPV value $multiPv")
                sendCommand("position fen $fen")
                searching = true
                searchStartedAtNanos = System.nanoTime()
                activeSearchStartedAtNanos = searchStartedAtNanos
                if (movetimeMs != null) sendCommand("go movetime $movetimeMs")
                else sendCommand("go depth $depth")
            }

            var latestDepth: Int? = null
            var latestScore: String? = null
            var latestScoreDetail: EngineScore? = null
            var latestSelectiveDepth: Int? = null
            var latestNodes: Long? = null
            var latestPv: List<String> = emptyList()
            var bestMove: String? = null
            var ponder: String? = null
            val candidatesByRank = sortedMapOf<Int, EngineCandidate>()
            var lineCount = 0
            while (lineCount++ < 100_000) {
                val line = readLine()
                if (line.startsWith("info depth ") && line.contains(" pv ")) {
                    val info = UciInfoParser.parseInfo(line)
                    if (info != null) {
                        if ((info.depth ?: 0) >= (latestDepth ?: 0) && info.multipv == 1) {
                            latestDepth = info.depth ?: latestDepth
                            latestScore = info.score ?: latestScore
                            latestScoreDetail = info.engineScore ?: latestScoreDetail
                            latestSelectiveDepth = info.selectiveDepth ?: latestSelectiveDepth
                            latestNodes = info.nodes ?: latestNodes
                            if (info.principalVariation.isNotEmpty()) latestPv = info.principalVariation
                        }
                        val candidateMove = info.principalVariation.firstOrNull()
                        val candidateScore = info.scoreCentipawns
                        val candidateDepth = info.depth
                        if (candidateMove != null && candidateScore != null && candidateDepth != null) {
                            val previous = candidatesByRank[info.multipv]
                            if (previous == null || candidateDepth >= previous.depth) {
                                candidatesByRank[info.multipv] = EngineCandidate(
                                    multipv = info.multipv,
                                    moveUci = candidateMove,
                                    scoreCentipawns = candidateScore,
                                    depth = candidateDepth,
                                    score = info.engineScore,
                                    scorePerspective = info.scorePerspective
                                )
                            }
                        }
                    }
                }
                val parsedBest = UciInfoParser.parseBestMove(line)
                if (parsedBest != null) {
                    bestMove = parsedBest.first
                    ponder = parsedBest.second
                    if (searchStartedAtNanos > 0L) {
                        searchElapsedMs = ((System.nanoTime() - searchStartedAtNanos) / 1_000_000L).coerceAtLeast(0L)
                    }
                    if (multiPv != 1) sendCommand("setoption name MultiPV value 1")
                    break
                }
                if (line.contains("CRITICAL ERROR", ignoreCase = true)) throw IllegalStateException(line)
            }
            val move = bestMove ?: throw IllegalStateException("Stockfish tidak menghasilkan langkah terbaik.")
            EngineResult.Success(
                EngineAnalysis(
                    move,
                    ponder,
                    latestDepth,
                    latestScore,
                    latestPv,
                    candidatesByRank.values.toList().let { all ->
                        val deepest = all.maxOfOrNull { it.depth }
                        if (deepest == null) emptyList() else all.filter { it.depth == deepest }
                    },
                    searchTimeMs = searchElapsedMs,
                    scoreDetail = latestScoreDetail,
                    selectiveDepth = latestSelectiveDepth,
                    nodes = latestNodes
                )
            )
        } catch (exception: Exception) {
            resetWorker()
            EngineResult.Failure(
                exception.message ?: "Analisis Stockfish gagal.",
                if (searchStartedAtNanos > 0L) ((System.nanoTime() - searchStartedAtNanos) / 1_000_000L).coerceAtLeast(0L) else 0L
            )
        } finally {
            synchronized(requestLock) {
                searching = false
                if (activeSearchStartedAtNanos == searchStartedAtNanos) activeSearchStartedAtNanos = 0L
            }
        }
    }

    private fun ensureEngine() {
        if (closed) throw IllegalStateException("Engine sudah ditutup.")
        if (initialized) return
        val readyLatch = pageReady
        if (!readyLatch.await(30, TimeUnit.SECONDS)) {
            throw IllegalStateException("WebView lokal Stockfish tidak selesai dimuat.")
        }
        workerError?.let { throw IllegalStateException(it) }
        outputQueue.clear()
        sendCommand("uci")
        waitForToken("uciok")
        // Lite single-threaded has no effective Threads option. Keep the hash bounded for mobile.
        sendCommand("setoption name Hash value 16")
        sendCommand("isready")
        waitForToken("readyok")
        initialized = true
    }

    private fun waitForToken(token: String, maxLines: Int = 20_000) {
        repeat(maxLines) {
            val line = readLine()
            if (line.trim() == token) return
            if (line.contains("CRITICAL ERROR", ignoreCase = true)) throw IllegalStateException(line)
        }
        throw IllegalStateException("Respons Stockfish tidak valid: $token tidak ditemukan.")
    }

    private fun readLine(): String {
        workerError?.let { throw IllegalStateException(it) }
        return outputQueue.poll(120, TimeUnit.SECONDS)
            ?: throw IllegalStateException("Timeout menunggu respons Stockfish Lite.")
    }

    private fun sendCommand(command: String) {
        if (closed) return
        val encoded = JSONObject.quote(command)
        mainHandler.post {
            val view = webView
            if (view == null) {
                workerError = "WebView Stockfish belum tersedia."
                outputQueue.offer("CRITICAL ERROR: WebView Stockfish belum tersedia.")
            } else {
                view.evaluateJavascript("window.stockfishHost && window.stockfishHost.send($encoded)", null)
            }
        }
    }

    private fun createWorkerWebView() {
        if (closed || activity.isFinishing || activity.isDestroyed) return
        try {
            val view = WebView(activity)
            view.alpha = 0f
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            view.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = false
                allowContentAccess = false
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                safeBrowsingEnabled = true
            }
            view.addJavascriptInterface(EngineBridge(), "ChessPilotEngine")
            view.webChromeClient = WebChromeClient()
            view.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                    assetLoader.shouldInterceptRequest(request.url)

                override fun onPageFinished(view: WebView, url: String?) {
                    if (url == ENGINE_HOST_URL) pageReady.countDown()
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: android.webkit.WebResourceError
                ) {
                    if (request.isForMainFrame) {
                        workerError = "Gagal memuat runtime Stockfish: ${error.description}"
                        pageReady.countDown()
                    }
                }

                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    workerError = "Proses WebView Stockfish berhenti (crash=${detail.didCrash()})."
                    pageReady.countDown()
                    return true
                }
            }
            val decor = activity.window.decorView as? ViewGroup
                ?: throw IllegalStateException("Root window Android tidak tersedia.")
            decor.addView(view, ViewGroup.LayoutParams(1, 1))
            webView = view
            view.loadUrl(ENGINE_HOST_URL)
        } catch (exception: Exception) {
            workerError = exception.message ?: "Gagal membuat WebView Stockfish."
            pageReady.countDown()
        }
    }

    private inner class EngineBridge {
        @JavascriptInterface
        fun onOutput(value: String) {
            if (closed || value.length > 16_384) return
            value.split(Regex("[\r\n]+"))
                .filter { it.isNotBlank() }
                .forEach { outputQueue.offer(it) }
        }

        @JavascriptInterface
        fun onError(message: String) {
            workerError = message.take(512).ifBlank { "Stockfish Worker gagal dijalankan." }
            outputQueue.offer("CRITICAL ERROR: $workerError")
        }
    }

    private fun resetWorker() {
        initialized = false
        workerError = null
        outputQueue.clear()
        pageReady = CountDownLatch(1)
        mainHandler.post {
            val old = webView
            webView = null
            if (old != null) {
                runCatching { old.evaluateJavascript("window.stockfishHost && window.stockfishHost.terminate()", null) }
                runCatching { old.removeJavascriptInterface("ChessPilotEngine") }
                (old.parent as? ViewGroup)?.removeView(old)
                old.stopLoading()
                old.destroy()
            }
            if (!closed) createWorkerWebView()
        }
    }

    fun stop() {
        synchronized(requestLock) {
            requestGeneration.incrementAndGet()
            executor.queue.clear()
            if (searching) interruptActiveSearch()
        }
    }

    /** Returns compute time spent in searches cancelled before their callback could complete. */
    fun consumeInterruptedSearchTimeMs(): Long = interruptedSearchMs.getAndSet(0L)

    private fun interruptActiveSearch() {
        val started = activeSearchStartedAtNanos
        if (started > 0L) {
            val elapsed = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L)
            interruptedSearchMs.addAndGet(elapsed)
            activeSearchStartedAtNanos = 0L
        }
        sendCommand("stop")
    }

    override fun close() {
        synchronized(requestLock) {
            if (closed) return
            closed = true
            requestGeneration.incrementAndGet()
            executor.queue.clear()
        }
        executor.shutdownNow()
        mainHandler.post {
            val old = webView
            webView = null
            if (old != null) {
                runCatching { old.evaluateJavascript("window.stockfishHost && window.stockfishHost.terminate()", null) }
                runCatching { old.removeJavascriptInterface("ChessPilotEngine") }
                (old.parent as? ViewGroup)?.removeView(old)
                old.stopLoading()
                old.destroy()
            }
        }
    }

    private companion object {
        const val ENGINE_HOST_URL = "https://appassets.androidplatform.net/assets/engine-host.html"
    }
}
