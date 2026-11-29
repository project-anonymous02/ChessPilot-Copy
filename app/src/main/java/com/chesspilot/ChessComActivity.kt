package com.chesspilot

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.chesspilot.automation.AutoMoveDelayBudgetManager
import com.chesspilot.automation.AutoMoveSide
import com.chesspilot.automation.AutoMoveTurnDetector
import com.chesspilot.automation.human.HumanEloProfile
import com.chesspilot.automation.human.HumanMoveSelector
import com.chesspilot.engine.EngineResult
import com.chesspilot.engine.StockfishEngine
import org.json.JSONObject

/** Chess.com browser, board monitor, Stockfish analysis, and optional Auto Move controls. */
class ChessComActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private lateinit var status: TextView
    private lateinit var engine: StockfishEngine
    private lateinit var autoMoveButton: Button
    private lateinit var sideSpinner: Spinner
    private lateinit var timeBudgetSpinner: Spinner
    private lateinit var humanEloSpinner: Spinner
    private lateinit var humanModeButton: Button
    private lateinit var budgetStatusView: TextView
    private val autoMoveHandler = Handler(Looper.getMainLooper())
    private var autoMoveEnabled = false
    private var selectedSide = AutoMoveSide.WHITE
    private var timeBudgetSeconds = 600
    private var humanModeEnabled = false
    private var humanEloProfile = HumanEloProfile.ELO_1000
    private var delayBudgetManager: AutoMoveDelayBudgetManager? = null
    private var pendingAutoMoveRunnable: Runnable? = null
    private var pendingAutoMoveStartedAtMs: Long? = null
    private var pendingAutoMovePlannedDelayMs = 0L
    private var pendingAutoMoveFen: String? = null
    private var latestBoardFen: String? = null
    private var latestBoardPayload: String? = null
    private var autoMoveScheduleGeneration = 0L
    private val budgetUiRunnable = object : Runnable {
        override fun run() {
            updateBudgetStatus()
            if (autoMoveEnabled && !isFinishing && !isDestroyed) {
                autoMoveHandler.postDelayed(this, 1_000L)
            }
        }
    }
    private var lastPositionKey = ""
    private var pendingPositionKey = ""
    private var generation = 0
    private val bridgeToken = java.util.UUID.randomUUID().toString()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = StockfishEngine(this)
        val prefs = getSharedPreferences("chesspilot_preferences", MODE_PRIVATE)
        autoMoveEnabled = prefs.getBoolean("auto_move_enabled", false)
        selectedSide = AutoMoveSide.fromPreference(prefs.getString("auto_move_side", "white"))
        timeBudgetSeconds = prefs.getInt("auto_move_budget_seconds", 600)
            .takeIf { seconds -> TIME_BUDGET_OPTIONS.any { it.seconds == seconds } } ?: 600
        humanModeEnabled = prefs.getBoolean("human_mode_enabled", false)
        humanEloProfile = HumanEloProfile.fromPreference(prefs.getString("human_mode_elo", "ELO_1000"))
        delayBudgetManager = if (autoMoveEnabled) newDelayBudgetManager() else null

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16, 24, 32))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "♞ ChessPilot"
            textSize = 20f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        autoMoveButton = Button(this).apply {
            text = if (autoMoveEnabled) "Auto Move: ON" else "Auto Move: OFF"
            contentDescription = "Toggle Auto Move"
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                if (autoMoveEnabled) Color.rgb(25, 135, 84) else Color.rgb(75, 85, 99)
            )
            setOnClickListener { setAutoMoveEnabled(!autoMoveEnabled) }
        }
        header.addView(autoMoveButton)
        header.addView(Button(this).apply {
            text = "Analisis FEN"
            setOnClickListener { startActivity(Intent(this@ChessComActivity, MainActivity::class.java)) }
        })
        root.addView(header)
        addAutomationSettings(root, prefs)

        status = TextView(this).apply {
            text = "Chess.com • Menunggu papan"
            textSize = 12f
            setTextColor(Color.rgb(190, 205, 218))
            setPadding(dp(14), dp(7), dp(14), dp(7))
        }
        root.addView(status)
        root.addView(TextView(this).apply {
            text = "PERINGATAN: Auto Move mengirim langkah engine ke papan secara otomatis. Penggunaan bantuan engine saat bermain dapat melanggar aturan Chess.com dan berisiko menyebabkan sanksi akun. ChessPilot tidak bertanggung jawab atas konsekuensi penggunaan fitur ini; pengguna tetap bertanggung jawab memahami dan mematuhi aturan."
            textSize = 11f
            setTextColor(Color.rgb(255, 213, 138))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(Color.rgb(48, 39, 25))
        })

        webView = WebView(this)
        webView.setBackgroundColor(Color.rgb(16, 24, 32))
        webView.addJavascriptInterface(BoardBridge(), "ChessPilotNative")
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            loadsImagesAutomatically = true
        }
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (uri.scheme != "https") return true
                val host = uri.host?.lowercase().orEmpty()
                if (host == "chess.com" || host.endsWith(".chess.com")) return false
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                    true
                } catch (_: Exception) { true }
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                // A navigation creates a fresh JavaScript document and overlay. Reset
                // native deduplication so an identical FEN on the new page is analyzed again.
                generation++
                cancelPendingAutoMove(countElapsed = true)
                delayBudgetManager = if (autoMoveEnabled) newDelayBudgetManager() else null
                updateBudgetStatus()
                latestBoardFen = null
                latestBoardPayload = null
                lastPositionKey = ""
                pendingPositionKey = ""
                if (::engine.isInitialized) engine.stop()
                status.text = "Memuat Chess.com…"
            }

            override fun onPageFinished(view: WebView, url: String?) {
                val host = runCatching { android.net.Uri.parse(url).host.orEmpty() }.getOrDefault("")
                if (host == "chess.com" || host.endsWith(".chess.com")) {
                    status.text = "Chess.com • DOM monitor aktif"
                    view.evaluateJavascript(BOARD_MONITOR_SCRIPT.replace("__CP_TOKEN__", bridgeToken), null)
                    applyAutomationSettings()
                }
            }
        }
        root.addView(webView, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        if (savedInstanceState == null) webView.loadUrl("https://www.chess.com/")
        else webView.restoreState(savedInstanceState)
        showFairPlayNotice()
    }

    inner class BoardBridge {
        @JavascriptInterface
        fun onBoardState(payload: String, token: String) {
            if (token != bridgeToken || payload.length > 4096) return
            runOnUiThread {
                if (!isFinishing && !isDestroyed) handleBoardState(payload)
            }
        }

        @JavascriptInterface
        fun onMonitorStatus(message: String, token: String) {
            if (token != bridgeToken) return
            runOnUiThread {
                if (!isFinishing && !isDestroyed && lastPositionKey.isBlank()) status.text = message
            }
        }

        @JavascriptInterface
        fun onAutomationStatus(message: String, token: String) {
            if (token != bridgeToken) return
            runOnUiThread {
                if (!isFinishing && !isDestroyed) status.text = message
            }
        }
    }

    private fun handleBoardState(payload: String) {
        val data = runCatching { JSONObject(payload) }.getOrNull() ?: return
        val fen = data.optString("fen").trim()
        val source = data.optString("source", "DOM")
        val metadataComplete = data.optBoolean("metadataComplete", true)
        if (fen.isBlank()) return
        if (pendingAutoMoveFen != null && pendingAutoMoveFen != fen) {
            cancelPendingAutoMove(countElapsed = true)
        }
        latestBoardFen = fen
        latestBoardPayload = payload
        val fallbackKey = fen + if (metadataComplete) "|complete" else "|incomplete"
        val positionKey = data.optString("key").ifBlank { fallbackKey }
        if (positionKey == pendingPositionKey ||
            (positionKey == lastPositionKey && pendingPositionKey.isBlank())
        ) return

        // Do not mark a position as processed until validation and analysis succeed.
        // A failed request is acknowledged as retryable by the JavaScript monitor.
        pendingPositionKey = positionKey
        val requestId = ++generation
        status.text = if (metadataComplete) {
            "Memvalidasi posisi • " + source + "…"
        } else {
            "Memvalidasi posisi • DOM fallback (metadata riwayat tidak lengkap)…"
        }
        val useHumanProfile = autoMoveEnabled && humanModeEnabled &&
            humanEloProfile != HumanEloProfile.STOCKFISH
        val onAnalysis: (EngineResult) -> Unit = { result ->
            runOnUiThread {
                if (requestId != generation || isFinishing || isDestroyed) return@runOnUiThread
                pendingPositionKey = ""
                when (result) {
                    is EngineResult.Failure -> {
                        status.text = "Posisi/engine gagal: " + result.reason
                        acknowledgeMonitor(positionKey, accepted = false)
                    }
                    is EngineResult.Success -> {
                        lastPositionKey = positionKey
                        acknowledgeMonitor(positionKey, accepted = true)
                        val move = if (useHumanProfile) {
                            HumanMoveSelector.select(fen, result.analysis.candidates, humanEloProfile)
                                ?: result.analysis.bestMoveUci
                        } else result.analysis.bestMoveUci
                        if (move.length >= 4 && move != "(none)") {
                            val from = JSONObject.quote(move.substring(0, 2))
                            val to = JSONObject.quote(move.substring(2, 4))
                            webView.evaluateJavascript(
                                "window.ChessPilotOverlay && window.ChessPilotOverlay.draw(" + from + "," + to + ")",
                                null
                            )
                            val accuracyNote = if (metadataComplete) "" else
                                " • ESTIMASI: metadata rokade/en-passant/clock tidak diketahui"
                            status.text = "Papan " + source + accuracyNote + " • " + move.substring(0, 2) +
                                " → " + move.substring(2, 4) + " • depth " +
                                (result.analysis.depth?.toString() ?: "—") + " • " +
                                (result.analysis.score ?: "—")
                            if (autoMoveEnabled) {
                                when {
                                    !metadataComplete -> status.text = "Auto Move dilewati: FEN tidak lengkap; gunakan langkah manual."
                                    move.length > 4 -> status.text = "Auto Move dilewati: promosi bidak perlu dipilih manual."
                                    !AutoMoveTurnDetector.shouldEngineMove(fen, selectedSide) -> {
                                        status.text = "Menunggu giliran ${selectedSide.label.lowercase()} • Auto Move aktif."
                                    }
                                    else -> scheduleAutoMove(fen, move)
                                }
                            }
                        } else status.text = "Tidak ada langkah legal."
                    }
                }
            }
        }
        if (useHumanProfile) engine.analyzeCandidates(fen, onAnalysis)
        else engine.analyze(fen, depth = 12, callback = onAnalysis)
    }

    private fun acknowledgeMonitor(positionKey: String, accepted: Boolean) {
        if (!::webView.isInitialized || isFinishing || isDestroyed) return
        val key = JSONObject.quote(positionKey)
        webView.evaluateJavascript(
            "window.ChessPilotMonitor && window.ChessPilotMonitor.acknowledge(" + key + "," + accepted + ")",
            null
        )
    }

    private fun addAutomationSettings(root: LinearLayout, prefs: android.content.SharedPreferences) {
        sideSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@ChessComActivity,
                android.R.layout.simple_spinner_item,
                AutoMoveSide.values().map { it.label }
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(AutoMoveSide.values().indexOf(selectedSide), false)
        }
        timeBudgetSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@ChessComActivity,
                android.R.layout.simple_spinner_item,
                TIME_BUDGET_OPTIONS.map { it.label }
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(TIME_BUDGET_OPTIONS.indexOfFirst { it.seconds == timeBudgetSeconds }.coerceAtLeast(0), false)
        }
        humanEloSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@ChessComActivity,
                android.R.layout.simple_spinner_item,
                HumanEloProfile.values().map { it.label }
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(HumanEloProfile.values().indexOf(humanEloProfile), false)
        }
        humanModeButton = Button(this).apply {
            setTextColor(Color.WHITE)
            setOnClickListener {
                humanModeEnabled = !humanModeEnabled
                prefs.edit().putBoolean("human_mode_enabled", humanModeEnabled).apply()
                updateHumanModeButton()
                if (autoMoveEnabled) reanalyzeLatestPosition()
            }
        }
        updateHumanModeButton()

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(2), dp(12), dp(6))
        }
        panel.addView(selectorRow("Kamu di bidak mana?", sideSpinner))
        panel.addView(selectorRow("Total time budget", timeBudgetSpinner))
        panel.addView(selectorRow("Human Mode Elo", humanEloSpinner))
        panel.addView(humanModeButton)
        panel.addView(TextView(this).apply {
            text = "Preset Elo adalah tingkat kesulitan latihan, bukan rating terkalibrasi. Human Mode aktif saat Auto Move ON."
            textSize = 10f
            setTextColor(Color.rgb(155, 170, 185))
            setPadding(dp(4), dp(2), dp(4), dp(4))
        })
        budgetStatusView = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.rgb(190, 205, 218))
            setPadding(dp(4), dp(4), dp(4), dp(6))
        }
        panel.addView(budgetStatusView)
        root.addView(panel)
        updateBudgetStatus()

        sideSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                val nextSide = AutoMoveSide.values().getOrNull(position) ?: return
                if (nextSide == selectedSide) return
                cancelPendingAutoMove(countElapsed = true)
                selectedSide = nextSide
                prefs.edit().putString("auto_move_side", nextSide.preferenceValue).apply()
                applyAutomationSettings()
                if (autoMoveEnabled) reanalyzeLatestPosition()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        timeBudgetSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                val option = TIME_BUDGET_OPTIONS.getOrNull(position) ?: return
                if (option.seconds == timeBudgetSeconds) return
                cancelPendingAutoMove(countElapsed = true)
                timeBudgetSeconds = option.seconds
                prefs.edit().putInt("auto_move_budget_seconds", timeBudgetSeconds).apply()
                delayBudgetManager = if (autoMoveEnabled) newDelayBudgetManager() else null
                updateBudgetStatus()
                status.text = "Time budget diubah: ${option.label}."
                if (autoMoveEnabled) reanalyzeLatestPosition()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        humanEloSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                val profile = HumanEloProfile.values().getOrNull(position) ?: return
                if (profile == humanEloProfile) return
                humanEloProfile = profile
                prefs.edit().putString("human_mode_elo", profile.name).apply()
                if (autoMoveEnabled && humanModeEnabled) reanalyzeLatestPosition()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun updateHumanModeButton() {
        if (!::humanModeButton.isInitialized) return
        humanModeButton.text = if (humanModeEnabled) {
            "Human Mode: ON" + if (autoMoveEnabled) " • Aktif" else " • menunggu Auto Move"
        } else "Human Mode: OFF"
        humanModeButton.backgroundTintList = android.content.res.ColorStateList.valueOf(
            if (humanModeEnabled) Color.rgb(42, 105, 145) else Color.rgb(75, 85, 99)
        )
    }

    private fun selectorRow(labelText: String, spinner: Spinner): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        addView(TextView(this@ChessComActivity).apply {
            text = labelText
            textSize = 12f
            setTextColor(Color.rgb(220, 228, 236))
        }, LinearLayout.LayoutParams(dp(132), dp(42)))
        addView(spinner, LinearLayout.LayoutParams(0, dp(44), 1f))
    }

    private fun setAutoMoveEnabled(enabled: Boolean) {
        cancelPendingAutoMove(countElapsed = true)
        autoMoveEnabled = enabled
        delayBudgetManager = if (enabled) newDelayBudgetManager() else null
        autoMoveHandler.removeCallbacks(budgetUiRunnable)
        if (enabled) autoMoveHandler.post(budgetUiRunnable)
        updateBudgetStatus()
        getSharedPreferences("chesspilot_preferences", MODE_PRIVATE)
            .edit().putBoolean("auto_move_enabled", enabled).apply()
        autoMoveButton.text = if (enabled) "Auto Move: ON" else "Auto Move: OFF"
        autoMoveButton.backgroundTintList = android.content.res.ColorStateList.valueOf(
            if (enabled) Color.rgb(25, 135, 84) else Color.rgb(75, 85, 99)
        )
        updateHumanModeButton()
        status.text = if (enabled) {
            "Auto Move aktif • menunggu giliran yang dipilih dan time budget."
        } else {
            "Auto Move nonaktif • analisis dan panah tetap tersedia"
        }
        applyAutomationSettings()
        if (enabled) reanalyzeLatestPosition()
    }

    private fun applyAutomationSettings() {
        if (!::webView.isInitialized) return
        val side = JSONObject.quote(selectedSide.preferenceValue)
        webView.evaluateJavascript(
            "window.ChessPilotAutomation && window.ChessPilotAutomation.setSide($side)", null
        )
        webView.evaluateJavascript(
            "window.ChessPilotAutomation && window.ChessPilotAutomation.setEnabled($autoMoveEnabled)", null
        )
    }

    private fun reanalyzeLatestPosition() {
        val payload = latestBoardPayload ?: return
        pendingPositionKey = ""
        lastPositionKey = ""
        handleBoardState(payload)
    }

    private fun newDelayBudgetManager() = AutoMoveDelayBudgetManager(timeBudgetSeconds * 1_000L)

    private fun scheduleAutoMove(fen: String, move: String) {
        cancelPendingAutoMove(countElapsed = true)
        val manager = delayBudgetManager ?: newDelayBudgetManager().also { delayBudgetManager = it }
        val delayMs = manager.nextDelayMs(fen, selectedSide)

        val from = move.substring(0, 2)
        val to = move.substring(2, 4)
        val startedAt = SystemClock.elapsedRealtime()
        val scheduleToken = autoMoveScheduleGeneration
        pendingAutoMoveFen = fen
        pendingAutoMoveStartedAtMs = startedAt
        pendingAutoMovePlannedDelayMs = delayMs
        val runnable = object : Runnable {
            override fun run() {
                if (scheduleToken != autoMoveScheduleGeneration) return
                val elapsed = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
                if (delayMs > 0L && elapsed < delayMs) {
                    autoMoveHandler.postDelayed(this, delayMs - elapsed)
                    updateBudgetStatus()
                    return
                }
                if (delayMs > 0L) manager.recordWaitedMs(elapsed)
                pendingAutoMoveRunnable = null
                pendingAutoMoveStartedAtMs = null
                pendingAutoMovePlannedDelayMs = 0L
                pendingAutoMoveFen = null
                updateBudgetStatus()

                if (!autoMoveEnabled || isFinishing || isDestroyed) return
                if (latestBoardFen != fen || !AutoMoveTurnDetector.shouldEngineMove(fen, selectedSide)) {
                    status.text = "Auto Move dibatalkan: posisi atau giliran sudah berubah."
                    return
                }

                manager.recordMoveAttempted()
                val script = "window.ChessPilotAutomation && window.ChessPilotAutomation.play(" +
                    JSONObject.quote(fen) + "," + JSONObject.quote(from) + "," +
                    JSONObject.quote(to) + ",null)"
                webView.evaluateJavascript(script, null)
            }
        }
        pendingAutoMoveRunnable = runnable
        status.text = when {
            manager.isImmediateMode() -> "Auto Move: 0 menit • langkah dijalankan segera setelah Stockfish selesai."
            manager.isBudgetExhausted() -> "Time budget delay habis • langkah berikutnya diteruskan tanpa penundaan."
            delayMs == 0L -> "Auto Move siap menjalankan langkah segera."
            else -> {
                val remaining = (manager.remainingBudgetMs() - delayMs).coerceAtLeast(0L)
                "Auto Move menunggu ${formatDelay(delayMs)} • sisa budget setelah langkah ${formatDelay(remaining)}."
            }
        }
        if (delayMs == 0L) autoMoveHandler.post(runnable) else autoMoveHandler.postDelayed(runnable, delayMs)
        updateBudgetStatus()
    }

    private fun cancelPendingAutoMove(countElapsed: Boolean) {
        autoMoveScheduleGeneration++
        pendingAutoMoveRunnable?.let { autoMoveHandler.removeCallbacks(it) }
        val startedAt = pendingAutoMoveStartedAtMs
        if (countElapsed && startedAt != null && pendingAutoMovePlannedDelayMs > 0L) {
            val elapsed = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
            delayBudgetManager?.recordWaitedMs(elapsed)
        }
        pendingAutoMoveRunnable = null
        pendingAutoMoveStartedAtMs = null
        pendingAutoMovePlannedDelayMs = 0L
        pendingAutoMoveFen = null
        updateBudgetStatus()
    }

    private fun updateBudgetStatus() {
        if (!::budgetStatusView.isInitialized) return
        val manager = delayBudgetManager
        if (!autoMoveEnabled || manager == null) {
            budgetStatusView.text = "Time budget ${formatClock(timeBudgetSeconds * 1_000L)} • Auto Move OFF"
            return
        }

        val now = SystemClock.elapsedRealtime()
        val pendingElapsed = pendingAutoMoveStartedAtMs
            ?.let { (now - it).coerceAtLeast(0L) } ?: 0L
        val state = manager.snapshot(pendingElapsed)
        val waitRemaining = (pendingAutoMovePlannedDelayMs - pendingElapsed).coerceAtLeast(0L)
        val decision = manager.lastDecision()
        val allocationText = decision?.let { " • Alokasi ${formatClock(it.delayMs)}" }.orEmpty()
        val waitingText = if (pendingAutoMoveStartedAtMs != null && pendingAutoMovePlannedDelayMs > 0L) {
            " • Menunggu ${formatClock(waitRemaining)}"
        } else {
            ""
        }
        budgetStatusView.text =
            "Budget ${formatClock(state.totalBudgetMs)} • Terpakai ${formatClock(state.consumedBudgetMs)} • Sisa ${formatClock(state.remainingBudgetMs)}\n" +
                "${state.phase.displayName} • Estimasi ${state.estimatedRemainingMoves} langkah$allocationText$waitingText"
    }

    private fun formatClock(milliseconds: Long): String {
        val seconds = milliseconds.coerceAtLeast(0L) / 1_000L
        return String.format(java.util.Locale.US, "%02d:%02d", seconds / 60L, seconds % 60L)
    }

    private fun formatDelay(milliseconds: Long): String {
        val seconds = (milliseconds.coerceAtLeast(0L) + 999L) / 1_000L
        return if (seconds < 60L) "$seconds detik" else "${seconds / 60L} menit ${seconds % 60L} detik"
    }

    private fun showFairPlayNotice() {
        val prefs = getSharedPreferences("chesspilot_preferences", MODE_PRIVATE)
        if (prefs.getBoolean("live_analysis_notice_acknowledged", false)) return
        android.app.AlertDialog.Builder(this)
            .setTitle("Peringatan Fair Play")
            .setMessage("ChessPilot membaca posisi papan Chess.com, menganalisisnya dengan Stockfish, dan jika Auto Move diaktifkan akan mengirim langkah ke papan secara otomatis. Bantuan engine saat bermain dapat melanggar aturan Fair Play Chess.com dan berisiko menyebabkan sanksi akun. ChessPilot tidak bertanggung jawab atas konsekuensi penggunaan fitur ini; pengguna tetap bertanggung jawab memahami dan mematuhi aturan sebelum melanjutkan.")
            .setCancelable(false)
            .setPositiveButton("Saya mengerti") { dialog, _ ->
                prefs.edit().putBoolean("live_analysis_notice_acknowledged", true).apply()
                dialog.dismiss()
            }
            .show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        webView.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack()
        else super.onBackPressed()
    }

    override fun onDestroy() {
        generation++
        cancelPendingAutoMove(countElapsed = false)
        autoMoveHandler.removeCallbacksAndMessages(null)
        if (::engine.isInitialized) engine.close()
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.removeJavascriptInterface("ChessPilotNative")
            webView.webChromeClient = null
            webView.webViewClient = WebViewClient()
            webView.destroy()
        }
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private data class BudgetOption(val label: String, val seconds: Int)

    private companion object {
        private val TIME_BUDGET_OPTIONS = listOf(
            BudgetOption("0 menit", 0),
            BudgetOption("30 detik", 30),
            BudgetOption("1 menit", 60),
            BudgetOption("3 menit", 180),
            BudgetOption("5 menit", 300),
            BudgetOption("10 menit", 600),
            BudgetOption("15 menit", 900),
            BudgetOption("20 menit", 1_200),
            BudgetOption("30 menit", 1_800)
        )

        private const val BOARD_MONITOR_SCRIPT = """
(function () {
  if (window.__chessPilotMonitorInstalled) return;
  window.__chessPilotMonitorInstalled = true;
  const TOKEN = "__CP_TOKEN__";
  const notify = (s) => { try { window.ChessPilotNative.onMonitorStatus(s, TOKEN); } catch (_) {} };

  let cachedBoard=null;
  function boardElement() {
    if (cachedBoard && !cachedBoard.isConnected) cachedBoard=null;
    if (cachedBoard) {
      const current=cachedBoard.getBoundingClientRect();
      if (current.width<=100 || current.height<=100 || Math.abs(current.width-current.height)>=40) cachedBoard=null;
    }
    if (!cachedBoard) {
      const candidates=document.querySelectorAll('wc-chess-board');
      for (const candidate of candidates) {
        const r=candidate.getBoundingClientRect();
        if (r.width>100 && r.height>100 && Math.abs(r.width-r.height)<40) {
          cachedBoard=candidate;
          break;
        }
      }
    }
    if (!cachedBoard) return null;
    const r=cachedBoard.getBoundingClientRect();
    return r.width>100 && r.height>100 && Math.abs(r.width-r.height)<40 ? cachedBoard : null;
  }

  function normalizeFullFen(value) {
    if (typeof value !== 'string') return null;
    const fields = value.trim().split(/\s+/);
    return fields.length === 6 ? fields.join(' ') : null;
  }

  function getFullFen(board) {
    const candidates = [];
    try {
      const game = board.game;
      if (game && typeof game.getFEN === 'function') candidates.push(game.getFEN());
    } catch (_) {}
    try {
      const game = board.game;
      if (game && typeof game.getFen === 'function') candidates.push(game.getFen());
    } catch (_) {}
    try { candidates.push(board.getAttribute('game-fen')); } catch (_) {}
    try { candidates.push(board.getAttribute('fen')); } catch (_) {}
    for (const candidate of candidates) {
      const complete = normalizeFullFen(candidate);
      if (complete) return complete;
    }
    return null;
  }

  function getDomFen(board) {
    const scope = board.shadowRoot || board;
    const pieces = Array.from(scope.querySelectorAll('.piece'));
    const squares = new Map();
    for (const node of pieces) {
      const c = String(node.className || '');
      const p = c.match(/\b([wb])([pnbrqk])\b/i);
      const s = c.match(/\bsquare-([1-8])([1-8])\b/);
      if (!p || !s) continue;
      const key = s[1] + ',' + s[2];
      if (squares.has(key)) return null;
      const type = p[2].toLowerCase();
      squares.set(key, p[1].toLowerCase() === 'w' ? type.toUpperCase() : type);
    }
    if (squares.size < 2 || squares.size > 32) return null;
    let kingsW = 0, kingsB = 0;
    for (const p of squares.values()) { if (p === 'K') kingsW++; if (p === 'k') kingsB++; }
    if (kingsW !== 1 || kingsB !== 1) return null;

    let placement = '';
    for (let rank=8; rank>=1; rank--) {
      let empty=0;
      for (let file=1; file<=8; file++) {
        const p=squares.get(file+','+rank);
        if (!p) empty++;
        else { if (empty) placement+=empty; empty=0; placement+=p; }
      }
      if (empty) placement+=empty;
      if (rank>1) placement+='/';
    }
    let gameTurn = '';
    try {
      const game = board.game;
      if (game && typeof game.getTurn === 'function') gameTurn = game.getTurn();
      else if (game && typeof game.turn === 'function') gameTurn = game.turn();
    } catch (_) {}
    const rawTurn = board.getAttribute('data-turn') || gameTurn;
    const turn = rawTurn === 'white' ? 'w' : rawTurn === 'black' ? 'b' : rawTurn;
    if (turn !== 'w' && turn !== 'b') return null;
    // Approximation only: board placement cannot recover castling/en-passant history
    // or move counters. stateFor() marks this result as metadata-incomplete.
    return placement + ' ' + turn + ' - - 0 1';
  }

  function stateFor(board) {
    const fen = getFullFen(board);
    if (fen) return {fen,source:'Chess.com game state',metadataComplete:true};
    const fallback = getDomFen(board);
    // DOM placement alone cannot recover move-history metadata. Keep the fallback
    // available, but label its analysis as an estimate instead of a complete FEN.
    return fallback ? {fen:fallback,source:'DOM fallback',metadataComplete:false} : null;
  }

  function ensureOverlay() {
    let svg=document.getElementById('chesspilot-live-overlay');
    if (svg) return svg;
    svg=document.createElementNS('http://www.w3.org/2000/svg','svg');
    svg.id='chesspilot-live-overlay';
    svg.setAttribute('style','position:fixed;inset:0;width:100vw;height:100vh;pointer-events:none;z-index:2147483646;overflow:visible');
    svg.innerHTML='<defs><marker id="cp-arrow-head" markerWidth="7" markerHeight="7" refX="5" refY="3" orient="auto"><path d="M0,0 L6,3 L0,6 Z" fill="#20c878"/></marker></defs><path id="cp-arrow" d="" stroke="#20c878" stroke-width="7" stroke-linecap="round" marker-end="url(#cp-arrow-head)" opacity=".92" fill="none"/>';
    document.documentElement.appendChild(svg);
    return svg;
  }

  let autoMoveEnabled = false;
  let autoMoveInProgress = false;
  let selectedSide = 'white';
  window.ChessPilotAutomation = {
    setSide(value) {
      selectedSide = value === 'white' || value === 'black' || value === 'ignore' ? value : 'white';
    },
    setEnabled(value) {
      autoMoveEnabled = !!value;
      if (!autoMoveEnabled) autoMoveInProgress = false;
    },
    play(expectedFen, from, to, promotion) {
      if (!autoMoveEnabled || autoMoveInProgress) return;
      if (!/^[a-h][1-8]$/.test(from) || !/^[a-h][1-8]$/.test(to)) {
        notify('Auto Move gagal: koordinat langkah tidak valid.');
        return;
      }
      if (promotion) {
        notify('Auto Move dilewati: promosi bidak belum didukung.');
        return;
      }
      const board = boardElement();
      const state = board && stateFor(board);
      if (!board || !state || !state.metadataComplete || state.fen !== expectedFen) {
        notify('Auto Move dibatalkan: posisi papan berubah atau FEN tidak lengkap.');
        return;
      }
      const turn = state.fen.split(/\s+/)[1];
      const selectedTurn = selectedSide === 'white' ? 'w' : selectedSide === 'black' ? 'b' : null;
      if (selectedTurn !== null && turn !== selectedTurn) {
        notify('Auto Move dilewati: bukan giliran warna yang dipilih.');
        return;
      }
      const rect = board.getBoundingClientRect();
      if (rect.width < 100 || rect.height < 100) {
        notify('Auto Move gagal: ukuran papan tidak valid.');
        return;
      }
      const flipped = board.classList.contains('flipped');
      const point = (square) => {
        let file = square.charCodeAt(0) - 97;
        let rank = Number(square[1]) - 1;
        if (flipped) { file = 7 - file; rank = 7 - rank; }
        const cell = rect.width / 8;
        return {x: rect.left + (file + 0.5) * cell, y: rect.top + (7 - rank + 0.5) * cell};
      };
      const start = point(from), end = point(to);
      const targetAt = (p) => {
        try {
          const inner = board.shadowRoot && board.shadowRoot.elementFromPoint(p.x, p.y);
          return inner || document.elementFromPoint(p.x, p.y) || board;
        } catch (_) { return board; }
      };
      const startTarget = targetAt(start), endTarget = targetAt(end);
      const pointerEvent = (name, p, buttons) => new PointerEvent(name, {
        bubbles: true, cancelable: true, composed: true, pointerId: 1,
        pointerType: 'mouse', isPrimary: true, clientX: p.x, clientY: p.y,
        button: 0, buttons
      });
      const mouseEvent = (name, p, buttons) => new MouseEvent(name, {
        bubbles: true, cancelable: true, composed: true,
        clientX: p.x, clientY: p.y, button: 0, buttons
      });
      const sendPointer = () => {
        startTarget.dispatchEvent(pointerEvent('pointerdown', start, 1));
        document.dispatchEvent(pointerEvent('pointermove', end, 1));
        endTarget.dispatchEvent(pointerEvent('pointerup', end, 0));
      };
      const sendMouse = () => {
        startTarget.dispatchEvent(mouseEvent('mousedown', start, 1));
        document.dispatchEvent(mouseEvent('mousemove', end, 1));
        endTarget.dispatchEvent(mouseEvent('mouseup', end, 0));
        endTarget.dispatchEvent(mouseEvent('click', end, 0));
      };
      autoMoveInProgress = true;
      const finish = (success) => {
        autoMoveInProgress = false;
        if (success) {
          if (window.ChessPilotOverlay) window.ChessPilotOverlay.clear();
          notify('Auto Move berhasil • ' + from + ' → ' + to);
        } else {
          notify('Auto Move gagal: papan tidak menerima input otomatis; langkah belum terkonfirmasi.');
        }
      };
      sendPointer();
      setTimeout(() => {
        if (!autoMoveEnabled) { autoMoveInProgress = false; return; }
        const afterPointer = stateFor(boardElement());
        if (afterPointer && afterPointer.fen !== expectedFen) { finish(true); return; }
        sendMouse();
        setTimeout(() => {
          if (!autoMoveEnabled) { autoMoveInProgress = false; return; }
          const afterMouse = stateFor(boardElement());
          finish(!!afterMouse && afterMouse.fen !== expectedFen);
        }, 500);
      }, 350);
    }
  };

  window.ChessPilotOverlay = {
    draw(from,to) {
      const b=boardElement();
      if (!b || !/^[a-h][1-8]$/.test(from) || !/^[a-h][1-8]$/.test(to)) return;
      const r=b.getBoundingClientRect(), flipped=b.classList.contains('flipped');
      const center=(s) => {
        let f=s.charCodeAt(0)-97, rank=Number(s[1])-1;
        if (flipped) { f=7-f; rank=7-rank; }
        const t=r.width/8;
        return [r.left+(f+.5)*t,r.top+(7-rank+.5)*t];
      };
      const a=center(from),z=center(to),svg=ensureOverlay();
      svg.querySelector('#cp-arrow').setAttribute('d','M'+a[0]+' '+a[1]+' L'+z[0]+' '+z[1]);
      this.last={from,to};
    },
    clear() {
      const p=document.querySelector('#chesspilot-live-overlay #cp-arrow');
      if (p) p.setAttribute('d','');
      this.last=null;
    }
  };

  let previousKey='', stable=0, sentKey='', pendingKey='', retryCount=0, retryAfter=0;
  window.ChessPilotMonitor = {
    acknowledge(key, accepted) {
      if (pendingKey !== key) return;
      pendingKey = '';
      if (accepted) {
        sentKey = key;
        retryCount = 0;
        retryAfter = 0;
      } else {
        retryCount = Math.min(retryCount + 1, 4);
        retryAfter = Date.now() + Math.min(1000 * Math.pow(2, retryCount - 1), 8000);
      }
    }
  };

  function scan(boardHint) {
    const b=boardHint || boardElement();
    if (!b) { notify('Chess.com • papan belum ditemukan'); return; }
    const state=stateFor(b);
    if (!state) { stable=0; notify('Papan ditemukan • menunggu FEN lengkap dan giliran'); return; }
    const key = state.fen + (state.metadataComplete ? '|complete' : '|incomplete');
    if (key===previousKey) stable++; else {
      previousKey=key;
      stable=1;
      retryCount=0;
      retryAfter=0;
    }
    // A different in-flight request must be superseded even when this position
    // matches the last successful one (for example A → B → A before B completes).
    if (stable<2 || pendingKey===key || (sentKey===key && !pendingKey) || Date.now()<retryAfter) return;
    pendingKey=key;
    // Keep the previous recommendation visible until Stockfish returns the next one.
    try {
      state.key=key;
      window.ChessPilotNative.onBoardState(JSON.stringify(state), TOKEN);
    } catch (_) {
      if (pendingKey===key) pendingKey='';
      retryCount=Math.min(retryCount+1,4);
      retryAfter=Date.now()+Math.min(1000*Math.pow(2,retryCount-1),8000);
    }
  }
  let redrawScheduled=false;
  const redraw=()=>{
    if(!window.ChessPilotOverlay.last || redrawScheduled) return;
    redrawScheduled=true;
    requestAnimationFrame(()=>{
      redrawScheduled=false;
      if(window.ChessPilotOverlay.last) window.ChessPilotOverlay.draw(window.ChessPilotOverlay.last.from,window.ChessPilotOverlay.last.to);
    });
  };
  let scanScheduled=false, observedBoard=null;
  const boardObserver=new MutationObserver((records)=>{
    // Flipping the board changes coordinates without necessarily changing FEN.
    if(records.some(record=>record.type==='attributes' && record.target===observedBoard && record.attributeName==='class')) redraw();
    if(scanScheduled) return;
    scanScheduled=true;
    setTimeout(()=>{scanScheduled=false;scan(observedBoard);},250);
  });
  function bindBoard(board) {
    if(board===observedBoard) return false;
    boardObserver.disconnect();
    observedBoard=board;
    if(!board) return true;
    const options={subtree:true,childList:true,attributes:true,attributeFilter:['class','data-turn','game-fen','fen']};
    boardObserver.observe(board,options);
    if(board.shadowRoot) boardObserver.observe(board.shadowRoot,options);
    return true;
  }
  setInterval(()=>{
    const board=boardElement();
    const boardChanged=bindBoard(board);
    scan(board);
    if(boardChanged) redraw();
  },1000);
  window.addEventListener('resize',redraw,{passive:true});
  window.addEventListener('scroll',redraw,{passive:true});
  scan();
  notify('Chess.com • DOM monitor aktif');
})();
"""
    }
}
