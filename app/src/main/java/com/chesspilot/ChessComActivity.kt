package com.chesspilot
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.AdapterView
import android.widget.EditText
import android.widget.ListView
import android.text.Editable
import android.text.TextWatcher
import android.app.AlertDialog
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import com.chesspilot.automation.AutoMoveSide
import com.chesspilot.automation.AutoMoveTurnDetector
import com.chesspilot.automation.human.HumanEloProfile
import com.chesspilot.automation.human.HumanMoveSelector
import com.chesspilot.engine.EngineResult
import com.chesspilot.engine.StockfishEngine
import com.chesspilot.recording.GameRecorder
import com.chesspilot.recording.GameRecordingStore
import com.chesspilot.recording.RecordedAnalysisMetadata
import com.chesspilot.recording.RecordedOpeningMetadata
import com.chesspilot.opening.AdaptiveOpeningEngine
import com.chesspilot.opening.OpeningEntry
import com.chesspilot.opening.OpeningRepository
import com.chesspilot.opening.OpeningState
import com.chesspilot.opening.OpeningMatcher
import com.chesspilot.opening.OpeningSuggestionEngine
import com.chesspilot.opening.OpeningSuggestion
import com.chesspilot.opening.OpeningPlayerColor
import com.chesspilot.opening.OpeningPolicyResolver
import com.chesspilot.opening.OpeningSessionController
import com.chesspilot.opening.OpeningSessionState
import com.chesspilot.opening.StrictOpeningMoveResolver
import com.chesspilot.intelligence.ReviewAnalyzer
import com.chesspilot.intelligence.ReviewMoveInput
import com.chesspilot.intelligence.MaterialSacrificeValidator
import com.github.bhlangonijr.chesslib.Side
import com.chesspilot.engine.AdaptiveSearchBudgetManager
import com.chesspilot.intelligence.AutoMove3Coordinator
import com.chesspilot.intelligence.AutoMove3State
import com.chesspilot.intelligence.SearchBudgetAllocation
import com.chesspilot.intelligence.LocalSimulationPlaybackManager
import com.chesspilot.intelligence.ThinkingEvent
import com.chesspilot.intelligence.ThinkingEventStatus
import com.chesspilot.intelligence.ThinkingEventType
import org.json.JSONObject
/** Chess.com browser, board monitor, Stockfish analysis, and optional Auto Move controls. */
class ChessComActivity : ComponentActivity() {
private lateinit var webView: WebView
private lateinit var status: TextView
private lateinit var engine: StockfishEngine
private lateinit var gameRecorder: GameRecorder
private var pendingRecorderBoardPayload: String? = null
private var boardRecordingGeneration = 0L
private lateinit var autoMoveButton: Button
private lateinit var sideSpinner: Spinner
private lateinit var timeBudgetSpinner: Spinner
private lateinit var humanEloSpinner: Spinner
private lateinit var humanModeButton: Button
private lateinit var fastModeButton: Button
private lateinit var openingButton: Button
private lateinit var openingRepository: OpeningRepository
private lateinit var adaptiveOpeningEngine: AdaptiveOpeningEngine
private lateinit var openingSuggestionEngine: OpeningSuggestionEngine
private var selectedOpening: OpeningEntry? = null
private var openingCatalogReady = false
private var openingCatalogError: String? = null
private var openingPickerEnabled = false
private val openingSessionController = OpeningSessionController()
private val openingPickerWaiting: Boolean
    get() = openingSessionController.snapshot().state in setOf(
        OpeningSessionState.WAITING_FOR_SELECTION, OpeningSessionState.WAITING_FOR_TURN
    )
private var openingPickerDialog: AlertDialog? = null
private var openingPickerSuppressedSessionId: String? = null
private var openingPolicySuppressedSessionId: String? = null
private var lastOpeningSyncKey = ""
private var lastActualOpeningMatch: com.chesspilot.opening.OpeningMatch? = null
private lateinit var budgetStatusView: TextView
private lateinit var budgetProgressBar: ProgressBar
private lateinit var overlayRoot: FrameLayout
private lateinit var controlPanel: LinearLayout
private lateinit var panelScroll: ScrollView
private lateinit var floatingLogo: TextView
private val autoMoveHandler = Handler(Looper.getMainLooper())
private val eventPlaybackManager = LocalSimulationPlaybackManager()
private var autoMoveEnabled = false
private var selectedSide = AutoMoveSide.WHITE
private var timeBudgetSeconds = 600
private var humanModeEnabled = false
private var fastModeEnabled = false
private var humanEloProfile = HumanEloProfile.ELO_1000
private var searchBudgetManager: AdaptiveSearchBudgetManager? = null
private var autoMove3Coordinator: AutoMove3Coordinator? = null
private var intelligenceGameId = java.util.UUID.randomUUID().toString()
private var lastIntelligenceFullmove = 0
private var latestAutoMove3State: AutoMove3State? = null
private var pendingPlayedMoveBeforeFen: String? = null
private var pendingPlayedMoveUci: String? = null
private var pendingSearchRecoveryFen: String? = null
private var pendingAutoMoveRunnable: Runnable? = null
private var pendingAutoMoveFen: String? = null
private var pendingEventPlaybackRunnable: Runnable? = null
private var pendingEventId: String? = null
private var pendingEventTitle: String? = null
private var pendingEventFen: String? = null
private var postEventSearchOverrideMs: Long? = null
private var restoreSearchAllocationMs: Long? = null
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
engine.warmUp { ready, error ->
    if (isFinishing || isDestroyed) return@warmUp
    updateFastModeButton()
    if (!ready && !error.isNullOrBlank() && ::status.isInitialized) {
        status.text = "Menyiapkan ulang engine: $error"
    }
}
Thread({
    val recorder = GameRecorder(GameRecordingStore(applicationContext))
    runOnUiThread {
        if (isFinishing || isDestroyed) return@runOnUiThread
        gameRecorder = recorder
        recorder.storageError()?.let { error ->
            if (::status.isInitialized) status.text = "Review Game read-only • arsip gagal dibaca: $error"
        }
        pendingRecorderBoardPayload?.also {
            pendingRecorderBoardPayload = null
            handleBoardState(it)
        }
    }
}, "ChessPilot-RecordingInit").apply { isDaemon = true }.start()
val prefs = getSharedPreferences("chesspilot_preferences", MODE_PRIVATE)
openingPickerEnabled = prefs.getBoolean("opening_picker_enabled", false)
openingRepository = OpeningRepository(this)
adaptiveOpeningEngine = AdaptiveOpeningEngine(openingRepository)
openingSuggestionEngine = OpeningSuggestionEngine(openingRepository)
Thread {
    val loaded = runCatching { openingRepository.all().size }
    runOnUiThread {
        if (isFinishing || isDestroyed) return@runOnUiThread
        loaded.onSuccess {
            openingCatalogReady = true
            selectedOpening = openingRepository.findById(prefs.getString("selected_opening_id", null))
            if (fastModeEnabled && !fastModeEligibility().allowed) {
                setFastModeEnabled(false, "Mode Fast otomatis OFF karena Opening aktif.")
            }
            selectedOpening?.let { entry ->
                adaptiveOpeningEngine.select(entry)
                Thread {
                    openingRepository.prepareRepertoire(entry)
                    runOnUiThread { if (!isFinishing && !isDestroyed && selectedOpening?.id == entry.id) reanalyzeLatestPosition() }
                }.start()
            }
            openingCatalogError = null
            if (prefs.getBoolean("opening_manually_cancelled", false) && selectedOpening != null) adaptiveOpeningEngine.cancel()
            updateOpeningButton()
            if (latestBoardPayload != null) reanalyzeLatestPosition()
        }.onFailure { error ->
            openingCatalogError = error.message ?: error.javaClass.simpleName
            statusOrDeferOpeningError(openingCatalogError ?: "Opening catalog gagal dimuat")
            updateOpeningButton()
        }
    }
}.start()
autoMoveEnabled = prefs.getBoolean("auto_move_enabled", false)
selectedSide = AutoMoveSide.fromPreference(prefs.getString("auto_move_side", "white"))
timeBudgetSeconds = prefs.getInt("auto_move_budget_seconds", 600)
.takeIf { seconds -> TIME_BUDGET_OPTIONS.any { it.seconds == seconds } } ?: 600
humanModeEnabled = prefs.getBoolean("human_mode_enabled", false)
fastModeEnabled = prefs.getBoolean("fast_mode_enabled", false)
humanEloProfile = HumanEloProfile.fromPreference(prefs.getString("human_mode_elo", "ELO_1000"))
searchBudgetManager = if (autoMoveEnabled) newSearchBudgetManager() else null
autoMove3Coordinator = AutoMove3Coordinator(intelligenceGameId, intelligenceProfile())
overlayRoot = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
val content = LinearLayout(this).apply {
orientation = LinearLayout.VERTICAL
setPadding(dp(14), dp(10), dp(14), dp(12))
}
controlPanel = content
val header = LinearLayout(this).apply {
orientation = LinearLayout.HORIZONTAL
setPadding(dp(2), dp(2), dp(2), dp(6))
gravity = android.view.Gravity.CENTER_VERTICAL
}
val panelDragHandle = TextView(this).apply {
text = "♞  ChessPilot"
textSize = 18f
setTextColor(Color.WHITE)
setTypeface(null, android.graphics.Typeface.BOLD)
contentDescription = "Geser untuk memindahkan panel ChessPilot"
setPadding(dp(8), 0, dp(8), 0)
}
header.addView(panelDragHandle, LinearLayout.LayoutParams(0, dp(44), 1f))
autoMoveButton = Button(this).apply {
text = if (autoMoveEnabled) "Auto Move 3.0: ON" else "Auto Move 3.0: OFF"
contentDescription = "Toggle Auto Move"
setTextColor(Color.WHITE)
backgroundTintList = android.content.res.ColorStateList.valueOf(
if (autoMoveEnabled) Color.rgb(25, 135, 84) else Color.rgb(75, 85, 99)
)
setOnClickListener { setAutoMoveEnabled(!autoMoveEnabled) }
}
header.addView(autoMoveButton)
header.addView(Button(this).apply {
text = "−"
contentDescription = "Minimize ChessPilot"
setTextColor(Color.WHITE)
backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(55, 69, 83))
setOnClickListener { minimizeOverlay() }
})
content.addView(header)
addAutomationSettings(content, prefs)
// The catalog worker may finish before the button exists; refresh its state after creation.
updateOpeningButton()
content.addView(Button(this).apply {
text = "Review Game"
setTextColor(Color.WHITE)
backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(39, 105, 132))
setOnClickListener { startActivity(Intent(this@ChessComActivity, ReviewGameActivity::class.java)) }
})
content.addView(Button(this).apply {
text = "Analisis FEN"
setTextColor(Color.WHITE)
backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(35, 119, 132))
setOnClickListener { startActivity(Intent(this@ChessComActivity, MainActivity::class.java)) }
})
status = TextView(this).apply {
text = "Chess.com • Menunggu papan"
textSize = 12f
setTextColor(Color.rgb(190, 205, 218))
setPadding(dp(4), dp(8), dp(4), dp(8))
}
content.addView(status)
if (::gameRecorder.isInitialized) {
    gameRecorder.storageError()?.let { error ->
        status.text = "Review Game read-only • arsip gagal dibaca, penulisan diblokir: $error"
    }
}
content.addView(TextView(this).apply {
text = "PERINGATAN: Gunakan analisis dan automasi hanya pada latihan, bot, atau posisi yang memang diizinkan. Bantuan engine saat pertandingan melawan manusia dapat melanggar aturan Fair Play Chess.com dan berisiko menyebabkan sanksi akun. Event playback dapat menahan langkah sementara; gunakan hanya pada latihan atau permainan yang diizinkan."
textSize = 10f
setTextColor(Color.rgb(255, 213, 138))
setPadding(dp(10), dp(8), dp(10), dp(8))
background = roundedBackground(Color.rgb(48, 39, 25), dp(10))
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
generation++
cancelPendingAutoMove()
cancelEventPlayback()
searchBudgetManager = if (autoMoveEnabled) newSearchBudgetManager() else null
updateBudgetStatus()
latestBoardFen = null
latestBoardPayload = null
pendingPlayedMoveBeforeFen = null
pendingPlayedMoveUci = null
pendingSearchRecoveryFen = null
lastPositionKey = ""
pendingPositionKey = ""
if (::engine.isInitialized) engine.stop()
status.text = "Memuat Chess.com…"
}
override fun onPageFinished(view: WebView, url: String?) {
val host = runCatching { android.net.Uri.parse(url).host.orEmpty() }.getOrDefault("")
if (host == "chess.com" || host.endsWith(".chess.com")) {
status.text = "Chess.com • DOM monitor aktif"
view.evaluateJavascript(loadBoardMonitorScript(), null)
applyAutomationSettings()
}
}
}
overlayRoot.addView(webView, FrameLayout.LayoutParams(-1, -1))
panelScroll = ScrollView(this).apply {
isFillViewport = false
clipToPadding = false
overScrollMode = View.OVER_SCROLL_NEVER
setBackground(roundedBackground(Color.rgb(20, 29, 40), dp(18)))
clipToOutline = true
elevation = dp(12).toFloat()
addView(content, FrameLayout.LayoutParams(-1, -2))
}
val screenWidth = resources.displayMetrics.widthPixels
val screenHeight = resources.displayMetrics.heightPixels
val panelWidth = minOf(dp(340), (screenWidth - dp(24)).coerceAtLeast(dp(220)))
val panelHeight = minOf(
    dp(360),
    (screenHeight - dp(24)).coerceAtLeast(dp(180)),
    maxOf(dp(220), (screenHeight * 0.48f).toInt())
)
overlayRoot.addView(panelScroll, FrameLayout.LayoutParams(
panelWidth, panelHeight, android.view.Gravity.TOP or android.view.Gravity.END
).apply { setMargins(dp(12), dp(12), dp(12), dp(12)) })
attachPanelDragGesture(panelDragHandle)
floatingLogo = TextView(this).apply {
text = "♞"
textSize = 27f
gravity = android.view.Gravity.CENTER
setTextColor(Color.rgb(240, 217, 181))
typeface = android.graphics.Typeface.create("serif", android.graphics.Typeface.BOLD)
background = roundedBackground(Color.rgb(20, 29, 40), dp(28)).also {
it.setStroke(dp(1), Color.rgb(74, 105, 119))
}
elevation = dp(16).toFloat()
contentDescription = "Buka ChessPilot"
visibility = View.GONE
}
val logoSize = dp(58)
overlayRoot.addView(floatingLogo, FrameLayout.LayoutParams(logoSize, logoSize))
floatingLogo.setOnClickListener { expandOverlay() }
attachFloatingLogoGestures()
overlayRoot.addOnLayoutChangeListener { _, _, _, right, bottom, _, _, _, _ ->
floatingLogo.x = floatingLogo.x.coerceIn(0f, (right - floatingLogo.width).coerceAtLeast(0).toFloat())
floatingLogo.y = floatingLogo.y.coerceIn(0f, (bottom - floatingLogo.height).coerceAtLeast(0).toFloat())
val updated = panelScroll.layoutParams as FrameLayout.LayoutParams
updated.width = minOf(dp(340), (right - dp(24)).coerceAtLeast(dp(220)))
updated.height = minOf(
    dp(360),
    (bottom - dp(24)).coerceAtLeast(dp(180)),
    maxOf(dp(220), (bottom * 0.48f).toInt())
)
panelScroll.layoutParams = updated
panelScroll.post { clampPanelPosition() }
}
setContentView(overlayRoot)
restorePanelPosition()
restoreFloatingLogoPosition()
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
fun onGameStateCandidate(fen: String, metadataComplete: Boolean, token: String) {
if (token != bridgeToken || !metadataComplete || fen.length > 256) return
runOnUiThread {
if (!isFinishing && !isDestroyed) {
if (::gameRecorder.isInitialized) {
    gameRecorder.observeTerminalCandidateAsync(fen) { completed ->
        runOnUiThread {
            if (!isFinishing && !isDestroyed && completed != null) {
                status.text = "Review Game tersimpan • ${completed.result} • ${completed.terminationReason}"
            }
        }
    }
}
}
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
    val metadataComplete = data.optBoolean("metadataComplete", true)
    if (fen.isBlank()) return
    if (pendingEventFen != null && pendingEventFen != fen) cancelEventPlayback()
    if (pendingEventFen == fen && eventPlaybackManager.snapshot().activeEventId != null) {
        updateBudgetStatus()
        return
    }
    if (pendingAutoMoveFen != null && pendingAutoMoveFen != fen) cancelPendingAutoMove()
    if (!::gameRecorder.isInitialized) {
        pendingRecorderBoardPayload = payload
        return
    }

    val previousObservedFen = latestBoardFen
    latestBoardFen = fen
    latestBoardPayload = payload
    val requestGeneration = ++boardRecordingGeneration
    if (metadataComplete) {
        gameRecorder.observePositionAsync(fen, startIfMissing = autoMoveEnabled) { recorded ->
            runOnUiThread {
                if (requestGeneration != boardRecordingGeneration || isFinishing || isDestroyed) return@runOnUiThread
                processBoardState(payload, previousObservedFen, recorded)
            }
        }
    } else {
        processBoardState(payload, previousObservedFen, null)
    }
}

private fun processBoardState(
    payload: String,
    previousObservedFen: String?,
    recorded: com.chesspilot.recording.RecordedGame?
) {
    val data = runCatching { JSONObject(payload) }.getOrNull() ?: return
    val fen = data.optString("fen").trim()
    val source = data.optString("source", "DOM")
    val metadataComplete = data.optBoolean("metadataComplete", true)
    if (fen.isBlank()) return
    if (recorded != null && recorded.moves.isNotEmpty()) {
        status.text = "Review Game • ${recorded.moves.size} ply tersimpan"
        val lastRecordedMove = recorded.moves.lastOrNull()
        if (previousObservedFen != null && previousObservedFen != fen &&
            lastRecordedMove != null && lastRecordedMove.fenAfter == fen &&
            lastRecordedMove.fenBefore == previousObservedFen
        ) {
            pendingPlayedMoveBeforeFen = previousObservedFen
            pendingPlayedMoveUci = lastRecordedMove.uci
        }
    }
    if (metadataComplete && openingCatalogReady) {
        val gamePly = recorded?.moves?.size ?: fenToPly(fen)
        syncOpeningMetadata(fen, gamePly, recorded?.id)
    }
val fallbackKey = fen + if (metadataComplete) "|complete" else "|incomplete"
val positionKey = data.optString("key").ifBlank { fallbackKey }
if (positionKey == pendingPositionKey ||
(positionKey == lastPositionKey && pendingPositionKey.isBlank())
) return
// Cancel the previous position's search before computing the next allocation,
// so its measured partial work is charged to the game budget first.
engine.stop()
val cancelledSearchMs = engine.consumeInterruptedSearchTimeMs()
if (cancelledSearchMs > 0L) searchBudgetManager?.recordSearchTime(cancelledSearchMs)
pendingPositionKey = positionKey
val requestId = ++generation
status.text = if (metadataComplete) {
"Memvalidasi posisi • " + source + "…"
} else {
"Memvalidasi posisi • DOM fallback (metadata riwayat tidak lengkap)…"
}
val shouldEngineMoveNow = autoMoveEnabled && AutoMoveTurnDetector.shouldEngineMove(fen, selectedSide)
val useHumanProfile = shouldEngineMoveNow && humanModeEnabled &&
humanEloProfile != HumanEloProfile.STOCKFISH
val activeLiveGame = recordedGamesSnapshot().firstOrNull {
    it.source == com.chesspilot.recording.RecordedGame.SOURCE_LIVE &&
        it.recordingStatus == com.chesspilot.recording.RecordedGame.STATUS_RECORDING
}
val fastSearchGameId = activeLiveGame?.id ?: intelligenceGameId
val gamePlyForOpening = activeLiveGame?.moves?.size ?: fenToPly(fen)
val openingSessionKey = activeLiveGame?.id ?: intelligenceGameId
openingSessionController.observe(openingSessionKey, fen)
val openingMovesForPosition = if (shouldEngineMoveNow && openingCatalogReady) {
    adaptiveOpeningEngine.repertoireCandidateMoves(fen, gamePlyForOpening)
} else emptySet()
if (openingPickerWaiting) {
    if (previousObservedFen != fen) {
        openingPickerDialog?.dismiss()
        if (!shouldEngineMoveNow) {
            openingSessionController.waitForTurn(openingSessionKey, fen)
            updateOpeningButton()
            status.text = "Posisi berubah • Opening Picker menunggu giliran warna yang dipilih sebelum memperbarui saran."
            return
        }
        val waitingColor = when (selectedSide) {
            AutoMoveSide.WHITE -> OpeningPlayerColor.WHITE
            AutoMoveSide.BLACK -> OpeningPlayerColor.BLACK
            AutoMoveSide.IGNORE -> null
        }
        val refreshedSuggestions = waitingColor?.let { color ->
            runCatching { openingSuggestionEngine.findCompatibleOpenings(fen, gamePlyForOpening, color) }
                .getOrDefault(emptyList())
        }.orEmpty()
        openingPickerDialog?.dismiss()
        if (refreshedSuggestions.isNotEmpty()) {
            openingSessionController.waitForSelection(openingSessionKey, fen, refreshedSuggestions.map { it.entry.id })
            updateOpeningButton()
            showOpeningPicker(getSharedPreferences("chesspilot_preferences", MODE_PRIVATE), refreshedSuggestions)
            return
        }
        openingSessionController.cancelWaiting(openingSessionKey, fen)
        updateOpeningButton()
        status.text = "Posisi berubah dan tidak ada lagi opening yang cocok • Auto Move kembali ke kebijakan normal."
    } else {
        return
    }
}
if (shouldEngineMoveNow && openingCatalogReady && openingPickerEnabled && selectedOpening == null && openingPickerSuppressedSessionId != openingSessionKey) {
    openingSessionController.markMatching(openingSessionKey, fen)
    updateOpeningButton()
    status.text = "Mencari opening yang cocok dengan posisi aktual…"
    val playerColor = when (selectedSide) {
        AutoMoveSide.WHITE -> OpeningPlayerColor.WHITE
        AutoMoveSide.BLACK -> OpeningPlayerColor.BLACK
        AutoMoveSide.IGNORE -> null
    }
    val liveSuggestions = playerColor?.let {
        runCatching { openingSuggestionEngine.findCompatibleOpenings(fen, gamePlyForOpening, it) }
            .getOrElse { error ->
                status.text = "Opening suggestions gagal dimuat: ${error.message ?: error.javaClass.simpleName}"
                emptyList()
            }
    }.orEmpty()
    if (liveSuggestions.isNotEmpty()) {
        cancelPendingAutoMove()
        engine.stop()
        openingSessionController.waitForSelection(openingSessionKey, fen, liveSuggestions.map { it.entry.id })
        updateOpeningButton()
        status.text = "Opening cocok ditemukan • menunggu pilihan. Auto Move ditahan, board monitor tetap aktif."
        showOpeningPicker(getSharedPreferences("chesspilot_preferences", MODE_PRIVATE), liveSuggestions)
        return
    }
    openingSessionController.finishMatchingWithoutSuggestions(openingSessionKey, fen)
    updateOpeningButton()
}
val automaticOpeningColor = when (selectedSide) {
    AutoMoveSide.WHITE -> OpeningPlayerColor.WHITE
    AutoMoveSide.BLACK -> OpeningPlayerColor.BLACK
    AutoMoveSide.IGNORE -> null
}
val automaticOpeningPolicy = if (
    shouldEngineMoveNow && useHumanProfile && selectedOpening == null &&
    openingPolicySuppressedSessionId != openingSessionKey && automaticOpeningColor != null
) OpeningPolicyResolver.resolve(humanEloProfile, automaticOpeningColor) else null
val automaticOpeningSuggestions = if (automaticOpeningPolicy != null && automaticOpeningColor != null && openingCatalogReady) {
    runCatching {
        openingSuggestionEngine.findPolicyOpenings(fen, gamePlyForOpening, automaticOpeningColor, automaticOpeningPolicy)
    }.getOrDefault(emptyList())
} else emptyList()
val automaticOpeningMoves = automaticOpeningSuggestions.map { it.nextMoveUci.lowercase() }.toSet()
if (automaticOpeningMoves.isNotEmpty()) {
    openingSessionController.markAutomaticExecution(openingSessionKey, fen)
    updateOpeningButton()
}
val fullmove = fen.split(Regex("\\s+")).getOrNull(5)?.toIntOrNull() ?: 0
if (lastIntelligenceFullmove > 0 && fullmove in 1 until lastIntelligenceFullmove) {
    cancelEventPlayback()
    intelligenceGameId = java.util.UUID.randomUUID().toString()
    autoMove3Coordinator = AutoMove3Coordinator(intelligenceGameId, intelligenceProfile())
    latestAutoMove3State = null
    pendingSearchRecoveryFen = null
    pendingPlayedMoveBeforeFen = null
    pendingPlayedMoveUci = null
    searchBudgetManager = if (autoMoveEnabled) newSearchBudgetManager() else null
}
if (fullmove > 0) lastIntelligenceFullmove = fullmove
val coordinator = autoMove3Coordinator ?: AutoMove3Coordinator(intelligenceGameId, intelligenceProfile())
    .also { autoMove3Coordinator = it }
// A recreated coordinator must recover confirmed quality outcomes from the active
// archive before selecting the next move. Only restore when the archive is at this FEN.
if (coordinator.humanQualitySnapshot().confirmedMoveCount == 0 && activeLiveGame?.finalFen == fen) {
    com.chesspilot.automation.human.HumanModeSessionTracker
        .fromRecordedGame(activeLiveGame, intelligenceProfile())
        ?.let(coordinator::restoreHumanQualitySession)
}
val budgetManager = if (autoMoveEnabled) {
    searchBudgetManager ?: newSearchBudgetManager().also { searchBudgetManager = it }
} else null
if (budgetManager != null) {
    val interruptedMs = engine.consumeInterruptedSearchTimeMs()
    if (interruptedMs > 0L) budgetManager.recordSearchTime(interruptedMs)
}
val shortEventSearchMs = postEventSearchOverrideMs
val restoredEventAllocationMs = restoreSearchAllocationMs
val adaptiveAllocation: SearchBudgetAllocation? = if (
    shouldEngineMoveNow && budgetManager != null && budgetManager.remainingTimeMs() > 0L &&
    shortEventSearchMs == null && restoredEventAllocationMs == null
) {
    coordinator.allocate(fen, budgetManager.remainingTimeMs(), estimatedRemainingPlies = 60)
} else null
val fastModeForPosition = fastModeEnabled && fastModeEligibility().allowed && shouldEngineMoveNow
val searchBudget = when {
    fastModeForPosition -> FAST_MODE_SEARCH_MS
    shortEventSearchMs != null -> shortEventSearchMs.coerceAtMost(maxOf(90L, budgetManager?.remainingTimeMs() ?: 0L))
    shouldEngineMoveNow && restoredEventAllocationMs != null ->
        restoredEventAllocationMs.coerceAtMost(maxOf(90L, budgetManager?.remainingTimeMs() ?: 0L))
    shouldEngineMoveNow && adaptiveAllocation != null && adaptiveAllocation.allocatedMs > 0L -> adaptiveAllocation.allocatedMs
    shouldEngineMoveNow && budgetManager != null ->
        budgetManager.nextSearchBudgetMs(fen, if (useHumanProfile) humanEloProfile.searchTimeMultiplier else 1.0)
    shouldEngineMoveNow -> 120L
    else -> null
}
val searchRequestId = coordinator.beginSearch(
    fen,
    allocatedBudgetMs = searchBudget ?: if (autoMoveEnabled) OPPONENT_PREVIEW_MS else null
)
val onAnalysis: (EngineResult) -> Unit = { result ->
runOnUiThread {
if (requestId != generation || isFinishing || isDestroyed) return@runOnUiThread
if (fastModeForPosition && fastSearchGameId != currentAutomationGameId()) return@runOnUiThread
pendingPositionKey = ""
when (result) {
is EngineResult.Failure -> {
if ((shouldEngineMoveNow || shortEventSearchMs != null) && result.searchTimeMs > 0L) {
    budgetManager?.recordSearchTime(result.searchTimeMs)
}
if (coordinator.latestValidAnalysis(fen) != null) pendingSearchRecoveryFen = fen
status.text = "Posisi/engine gagal: " + result.reason
acknowledgeMonitor(positionKey, accepted = false)
}
is EngineResult.Success -> {
lastPositionKey = positionKey
acknowledgeMonitor(positionKey, accepted = true)
if (shouldEngineMoveNow || shortEventSearchMs != null) budgetManager?.recordSearchTime(result.analysis.searchTimeMs)
val moveBeforeFen = pendingPlayedMoveBeforeFen
val moveBeforeUci = pendingPlayedMoveUci
var moveBeforeAllocationMs: Long? = null
if (moveBeforeFen != null && moveBeforeUci != null) {
    val beforeMoveState = coordinator.currentState()
    moveBeforeAllocationMs = beforeMoveState.lastSearchAllocationMs
    val mover = if (moveBeforeFen.split(' ').getOrNull(1) == "b") Side.BLACK else Side.WHITE
    val moverIsControlledSide = selectedSide == AutoMoveSide.IGNORE ||
        (selectedSide == AutoMoveSide.WHITE && mover == Side.WHITE) ||
        (selectedSide == AutoMoveSide.BLACK && mover == Side.BLACK)
    val moveQuality = coordinator.evaluatePlayedMove(
        moveBeforeFen, moveBeforeUci, result.analysis,
        moveIndex = fullmove,
        trackInHumanSession = moverIsControlledSide
    )
    val moveEventIds = coordinator.events().filter { it.positionFen == moveBeforeFen }.map { it.id }
    val beforeAnalysis = beforeMoveState.latestAnalysis
    val bookMove = openingCatalogReady && moveBeforeUci in OpeningMatcher(openingRepository).repertoireMoves(moveBeforeFen, null, cachedOnly = true)
    val reviewMove = beforeAnalysis?.let { before ->
        ReviewAnalyzer().analyze(listOf(ReviewMoveInput(
            ply = gamePlyForOpening.coerceAtLeast(1),
            mover = mover,
            playedMoveUci = moveBeforeUci,
            bestMoveUci = before.bestMoveUci,
            beforeScore = before.scoreDetail ?: before.score?.let(::parseReviewScore),
            beforePerspective = before.scorePerspective,
            beforeFen = moveBeforeFen,
            afterScore = result.analysis.scoreDetail ?: result.analysis.score?.let(::parseReviewScore),
            afterPerspective = result.analysis.scorePerspective,
            afterFen = fen,
            bookMove = bookMove,
            brilliantValidated = !(humanModeEnabled && humanEloProfile == HumanEloProfile.ELO_100) &&
                MaterialSacrificeValidator.isValidated(moveBeforeFen, moveBeforeUci, beforeAnalysis, result.analysis)
        ))).results.firstOrNull()
    }
    gameRecorder.updateLastMoveAnalysisForMoveAsync(
        gameId = activeLiveGame?.id,
        moveUci = moveBeforeUci,
        metadata = RecordedAnalysisMetadata(
            phase = beforeMoveState.lastSearchPhase?.phase?.label,
            complexity = beforeMoveState.lastSearchComplexity?.category?.name,
            budgetAllocatedMs = beforeMoveState.lastSearchAllocationMs,
            budgetConsumedMs = beforeMoveState.lastSearchTimeMs,
            engineScore = beforeMoveState.latestAnalysis?.score,
            mateDistance = (beforeMoveState.latestAnalysis?.scoreDetail as? com.chesspilot.engine.EngineScore.Mate)?.distance,
            searchDepth = beforeMoveState.latestAnalysis?.depth,
            humanMode = intelligenceProfile().label,
            humanModeControlled = autoMoveEnabled && moverIsControlledSide && humanModeEnabled &&
                humanEloProfile != HumanEloProfile.STOCKFISH,
            eventIds = moveEventIds,
            moveQuality = reviewMove?.label?.name ?: moveQuality.quality.name,
            bestMoveUci = beforeAnalysis?.bestMoveUci,
            centipawnLoss = reviewMove?.centipawnLoss,
            accuracyContribution = reviewMove?.accuracy,
            missedWin = reviewMove?.missedWin ?: false,
            missedMate = reviewMove?.missedMate ?: false,
            reviewLabel = reviewMove?.label?.name
        )
    )
    pendingPlayedMoveBeforeFen = null
    pendingPlayedMoveUci = null
}
var intelligenceState = coordinator.onSearchCompleted(
    fen = fen,
    analysis = result.analysis,
    moveIndex = fullmove,
    requestId = searchRequestId
)
if (shortEventSearchMs != null) postEventSearchOverrideMs = null
else if (restoredEventAllocationMs != null && shouldEngineMoveNow) restoreSearchAllocationMs = null
if (pendingSearchRecoveryFen == fen) {
    coordinator.recordSearchRecovery(fen, fullmove)
    pendingSearchRecoveryFen = null
    intelligenceState = coordinator.currentState()
} else if (pendingSearchRecoveryFen != null) {
    pendingSearchRecoveryFen = null
}
latestAutoMove3State = intelligenceState
updateBudgetStatus()
if (autoMoveEnabled && !fastModeForPosition) {
    val specialEvent = intelligenceState.events.firstOrNull {
        it.status == ThinkingEventStatus.DETECTED && (
            ((shouldEngineMoveNow || it.type == ThinkingEventType.FORCED_MATE) &&
                it.type in setOf(ThinkingEventType.CRITICAL_POSITION, ThinkingEventType.UNEXPECTED_MOVE,
                    ThinkingEventType.FORCED_MATE, ThinkingEventType.TACTICAL_OPPORTUNITY) && it.positionFen == fen) ||
                (it.type == ThinkingEventType.BRILLIANT_MOVE && moveBeforeFen != null && it.positionFen == moveBeforeFen)
        )
    }
    val eventAllocation = searchBudget ?: moveBeforeAllocationMs ?: OPPONENT_PREVIEW_MS
    if (specialEvent != null && startEventPlayback(specialEvent, fen, eventAllocation, requestId)) {
        return@runOnUiThread
    }
}
val repertoireCandidates = if (openingMovesForPosition.isEmpty()) emptyList() else {
    result.analysis.candidates.filter { it.moveUci.lowercase() in openingMovesForPosition }
}
val automaticRepertoireCandidates = if (automaticOpeningMoves.isEmpty()) emptyList() else {
    result.analysis.candidates.filter { it.moveUci.lowercase() in automaticOpeningMoves }
}
val openingProgress = adaptiveOpeningEngine.progress()
val strictOpeningActive = selectedOpening != null && openingProgress.state in setOf(
    OpeningState.SELECTED, OpeningState.ACTIVE, OpeningState.TRANSPOSITION
)
val strictBookMove = if (strictOpeningActive) {
    StrictOpeningMoveResolver.resolve(
        fen,
        adaptiveOpeningEngine.recommendedMove(fen, gamePlyForOpening),
        openingMovesForPosition
    )
} else null
if (strictOpeningActive && strictBookMove == null) {
    cancelPendingAutoMove()
    status.text = "Strict Opening berhenti: tidak ada langkah repertoire yang legal untuk FEN saat ini. Posisi perlu diperiksa; langkah engine bebas tidak akan dimainkan."
    return@runOnUiThread
}
val move = when {
    fastModeForPosition -> result.analysis.bestMoveUci
    strictOpeningActive && useHumanProfile ->
        HumanMoveSelector.select(
            fen, repertoireCandidates, humanEloProfile,
            session = autoMove3Coordinator?.humanQualitySnapshot()
        )?.takeIf { it.lowercase() in openingMovesForPosition }
            ?: strictBookMove
    strictOpeningActive -> strictBookMove
    automaticOpeningPolicy?.strictBookExecution == true && automaticOpeningMoves.isNotEmpty() && useHumanProfile ->
        HumanMoveSelector.select(
            fen, automaticRepertoireCandidates, humanEloProfile,
            session = autoMove3Coordinator?.humanQualitySnapshot()
        )?.takeIf { it.lowercase() in automaticOpeningMoves }
            ?: StrictOpeningMoveResolver.resolve(
                fen, automaticOpeningSuggestions.firstOrNull()?.nextMoveUci, automaticOpeningMoves
            )
    automaticOpeningPolicy?.strictBookExecution == true && automaticOpeningMoves.isNotEmpty() ->
        StrictOpeningMoveResolver.resolve(
            fen, automaticOpeningSuggestions.firstOrNull()?.nextMoveUci, automaticOpeningMoves
        )
    repertoireCandidates.isNotEmpty() && useHumanProfile ->
        HumanMoveSelector.select(
            fen, repertoireCandidates, humanEloProfile,
            session = autoMove3Coordinator?.humanQualitySnapshot()
        ) ?: repertoireCandidates.minByOrNull { it.multipv }?.moveUci
    repertoireCandidates.isNotEmpty() -> repertoireCandidates.minByOrNull { it.multipv }?.moveUci
    useHumanProfile -> HumanMoveSelector.select(
        fen, result.analysis.candidates, humanEloProfile,
        session = autoMove3Coordinator?.humanQualitySnapshot()
    ) ?: result.analysis.bestMoveUci
    else -> result.analysis.bestMoveUci
}
if (move == null) {
    status.text = "Tidak ada langkah yang dapat dipilih dari analisis saat ini."
    return@runOnUiThread
}
if (fastModeForPosition && !com.chesspilot.chess.ChessRulesValidator.isLegalMove(fen, move)) {
    status.text = "Mode Fast dibatalkan: Stockfish mengembalikan langkah yang tidak legal untuk FEN ini."
    cancelPendingAutoMove()
    return@runOnUiThread
}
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
(result.analysis.score ?: "—") +
    (intelligenceState.phase?.let { " • ${it.phase.label}" } ?: "") +
    (intelligenceState.complexity?.let { " • kompleksitas ${it.category}" } ?: "") +
    (intelligenceState.events.firstOrNull { it.status == com.chesspilot.intelligence.ThinkingEventStatus.DETECTED }
        ?.let { " • event ${it.type.name}" } ?: "")
if (autoMoveEnabled) {
when {
!metadataComplete -> status.text = "Auto Move dilewati: FEN tidak lengkap; gunakan langkah manual."
move.length > 4 -> status.text = "Auto Move dilewati: promosi bidak perlu dipilih manual."
!AutoMoveTurnDetector.shouldEngineMove(fen, selectedSide) -> {
status.text = "Menunggu giliran ${selectedSide.label.lowercase()} • Auto Move aktif."
}
else -> scheduleAutoMove(fen, move, if (fastModeForPosition) fastSearchGameId else null)
}
}
} else status.text = "Tidak ada langkah legal."
}
}
}
}
if (fastModeForPosition) {
    // Single-PV is the lowest-overhead path; the persistent Stockfish worker and
    // existing request-generation cancellation remain the sole engine pipeline.
    engine.analyzeForTime(fen, FAST_MODE_SEARCH_MS, onAnalysis)
} else if (searchBudget != null) {
engine.analyzeCandidatesForTime(
    fen,
    searchBudget,
    maxOf(if (useHumanProfile) humanEloProfile.multiPvCount else 4, if (openingMovesForPosition.isNotEmpty()) 16 else 1),
    onAnalysis
)
} else if (autoMoveEnabled) {
// The opponent's turn is preview-only: avoid a full depth-12 search that
// could occupy the single Stockfish worker before our next move.
engine.analyzeCandidatesForTime(fen, OPPONENT_PREVIEW_MS, 2, onAnalysis)
} else engine.analyze(fen, depth = 12, callback = onAnalysis)
}
private fun acknowledgeMonitor(positionKey: String, accepted: Boolean) {
if (!::webView.isInitialized || isFinishing || isDestroyed) return
val key = JSONObject.quote(positionKey)
webView.evaluateJavascript(
"window.ChessPilotMonitor && window.ChessPilotMonitor.acknowledge(" + key + "," + accepted + ")",
null
)
}
private fun roundedBackground(color: Int, radius: Int): GradientDrawable =
GradientDrawable().apply {
setColor(color)
cornerRadius = radius.toFloat()
}
private fun minimizeOverlay() {
if (!::floatingLogo.isInitialized || !::panelScroll.isInitialized) return
panelScroll.visibility = View.GONE
floatingLogo.visibility = View.VISIBLE
floatingLogo.bringToFront()
}
private fun expandOverlay() {
if (!::floatingLogo.isInitialized || !::panelScroll.isInitialized) return
panelScroll.visibility = View.VISIBLE
floatingLogo.visibility = View.GONE
panelScroll.bringToFront()
}
private fun restorePanelPosition() {
    if (!::panelScroll.isInitialized) return
    val prefs = getSharedPreferences("chesspilot_preferences", MODE_PRIVATE)
    panelScroll.post {
        val defaultX = (overlayRoot.width - panelScroll.width - dp(12)).coerceAtLeast(0).toFloat()
        val savedX = prefs.getFloat("overlay_panel_x", -1f)
        val savedY = prefs.getFloat("overlay_panel_y", -1f)
        panelScroll.x = if (savedX >= 0f) savedX else defaultX
        panelScroll.y = if (savedY >= 0f) savedY else dp(12).toFloat()
        clampPanelPosition()
    }
}

private fun clampPanelPosition() {
    if (!::panelScroll.isInitialized || overlayRoot.width <= 0 || overlayRoot.height <= 0) return
    panelScroll.x = panelScroll.x.coerceIn(
        0f, (overlayRoot.width - panelScroll.width).coerceAtLeast(0).toFloat()
    )
    panelScroll.y = panelScroll.y.coerceIn(
        0f, (overlayRoot.height - panelScroll.height).coerceAtLeast(0).toFloat()
    )
}

private fun attachPanelDragGesture(handle: View) {
    var downRawX = 0f
    var downRawY = 0f
    var startX = 0f
    var startY = 0f
    var moved = false
    val touchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop
    handle.setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = panelScroll.x
                startY = panelScroll.y
                moved = false
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!moved && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) moved = true
                if (moved) {
                    panelScroll.x = (startX + dx).coerceIn(
                        0f, (overlayRoot.width - panelScroll.width).coerceAtLeast(0).toFloat()
                    )
                    panelScroll.y = (startY + dy).coerceIn(
                        0f, (overlayRoot.height - panelScroll.height).coerceAtLeast(0).toFloat()
                    )
                }
                true
            }
            MotionEvent.ACTION_UP -> {
                if (moved) {
                    getSharedPreferences("chesspilot_preferences", MODE_PRIVATE).edit()
                        .putFloat("overlay_panel_x", panelScroll.x)
                        .putFloat("overlay_panel_y", panelScroll.y)
                        .apply()
                }
                true
            }
            MotionEvent.ACTION_CANCEL -> true
            else -> true
        }
    }
}

private fun restoreFloatingLogoPosition() {
val prefs = getSharedPreferences("chesspilot_preferences", MODE_PRIVATE)
floatingLogo.post {
val defaultX = (overlayRoot.width - floatingLogo.width - dp(14)).coerceAtLeast(0).toFloat()
val savedX = prefs.getFloat("overlay_logo_x", -1f)
val savedY = prefs.getFloat("overlay_logo_y", -1f)
floatingLogo.x = (if (savedX >= 0f) savedX else defaultX)
.coerceIn(0f, (overlayRoot.width - floatingLogo.width).coerceAtLeast(0).toFloat())
floatingLogo.y = (if (savedY >= 0f) savedY else dp(140).toFloat())
.coerceIn(0f, (overlayRoot.height - floatingLogo.height).coerceAtLeast(0).toFloat())
}
}
private fun attachFloatingLogoGestures() {
var downRawX = 0f
var downRawY = 0f
var startX = 0f
var startY = 0f
var moved = false
val touchSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop
floatingLogo.setOnTouchListener { view, event ->
when (event.actionMasked) {
MotionEvent.ACTION_DOWN -> {
downRawX = event.rawX
downRawY = event.rawY
startX = view.x
startY = view.y
moved = false
true
}
MotionEvent.ACTION_MOVE -> {
val dx = event.rawX - downRawX
val dy = event.rawY - downRawY
if (!moved && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) moved = true
if (moved) {
view.x = (startX + dx).coerceIn(0f, (overlayRoot.width - view.width).coerceAtLeast(0).toFloat())
view.y = (startY + dy).coerceIn(0f, (overlayRoot.height - view.height).coerceAtLeast(0).toFloat())
}
true
}
MotionEvent.ACTION_UP -> {
if (moved) {
getSharedPreferences("chesspilot_preferences", MODE_PRIVATE).edit()
.putFloat("overlay_logo_x", view.x)
.putFloat("overlay_logo_y", view.y)
.apply()
} else view.performClick()
true
}
MotionEvent.ACTION_CANCEL -> true
else -> true
}
}
}
private fun addAutomationSettings(root: LinearLayout, prefs: android.content.SharedPreferences) {
sideSpinner = Spinner(this).apply {
adapter = styledSpinnerAdapter(AutoMoveSide.values().map { it.label })
setSelection(AutoMoveSide.values().indexOf(selectedSide), false)
}
timeBudgetSpinner = Spinner(this).apply {
adapter = styledSpinnerAdapter(TIME_BUDGET_OPTIONS.map { it.label })
setSelection(TIME_BUDGET_OPTIONS.indexOfFirst { it.seconds == timeBudgetSeconds }.coerceAtLeast(0), false)
}
humanEloSpinner = Spinner(this).apply {
adapter = styledSpinnerAdapter(HumanEloProfile.values().map { it.label })
setSelection(HumanEloProfile.values().indexOf(humanEloProfile), false)
}
openingButton = Button(this).apply {
    text = "Pilih Opening: memuat katalog…"
    setTextColor(Color.WHITE)
    backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(48, 89, 112))
    setOnClickListener { showOpeningPicker(prefs) }
}
humanModeButton = Button(this).apply {
setTextColor(Color.WHITE)
setOnClickListener {
cancelEventPlayback()
humanModeEnabled = !humanModeEnabled
if (humanModeEnabled) setFastModeEnabled(false, "Mode Fast otomatis OFF karena Human Mode aktif.")
intelligenceGameId = java.util.UUID.randomUUID().toString()
autoMove3Coordinator = AutoMove3Coordinator(intelligenceGameId, intelligenceProfile())
latestAutoMove3State = null
pendingSearchRecoveryFen = null
prefs.edit().putBoolean("human_mode_enabled", humanModeEnabled).apply()
updateHumanModeButton()
updateFastModeButton()
if (autoMoveEnabled) reanalyzeLatestPosition()
}
}
updateHumanModeButton()
val panel = LinearLayout(this).apply {
orientation = LinearLayout.VERTICAL
setPadding(dp(2), dp(2), dp(2), dp(6))
}
panel.addView(TextView(this).apply {
text = "AUTOMATION SETTINGS"
textSize = 10f
letterSpacing = 0.08f
setTextColor(Color.rgb(116, 164, 174))
setPadding(dp(4), dp(4), dp(4), dp(4))
})
panel.addView(selectorRow("Kamu di bidak mana?", sideSpinner))
panel.addView(selectorRow("Engine search budget", timeBudgetSpinner))
panel.addView(selectorRow("Human Mode Elo", humanEloSpinner))
panel.addView(openingButton)
panel.addView(humanModeButton)
fastModeButton = Button(this).apply {
    setTextColor(Color.WHITE)
    setOnClickListener {
        if (fastModeEnabled) {
            setFastModeEnabled(false, "Mode Fast dimatikan.")
            reanalyzeLatestPosition()
        } else {
            val eligibility = fastModeEligibility()
            if (!eligibility.allowed) {
                status.text = "Mode Fast tidak tersedia: ${eligibility.reason}."
            } else {
                setFastModeEnabled(true, "Mode Fast aktif • target pencarian 100 ms.")
                reanalyzeLatestPosition()
            }
        }
    }
}
panel.addView(fastModeButton)
updateFastModeButton()
if (fastModeEnabled && !fastModeEligibility().allowed) {
    setFastModeEnabled(false, "Mode Fast otomatis OFF karena konfigurasi tersimpan tidak memenuhi syarat.")
}
panel.addView(TextView(this).apply {
text = "Budget adalah total waktu pencarian Stockfish, bukan jeda. Human Mode mensimulasikan tingkat akurasi: Elo rendah lebih sering memilih langkah inferior; Elo tinggi memilih kandidat teratas. Ini perkiraan latihan, bukan rating Elo terkalibrasi."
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
budgetProgressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
    max = 1_000
    progress = 0
    progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(88, 174, 190))
    progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(48, 61, 74))
    contentDescription = "Pemakaian budget pencarian engine"
}
panel.addView(budgetProgressBar, LinearLayout.LayoutParams(-1, dp(4)).apply {
    topMargin = dp(2)
    bottomMargin = dp(8)
})
root.addView(panel)
updateBudgetStatus()
sideSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
val nextSide = AutoMoveSide.values().getOrNull(position) ?: return
if (nextSide == selectedSide) return
cancelPendingAutoMove()
cancelEventPlayback()
selectedSide = nextSide
searchBudgetManager = if (autoMoveEnabled) newSearchBudgetManager() else null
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
cancelPendingAutoMove()
cancelEventPlayback()
timeBudgetSeconds = option.seconds
if (timeBudgetSeconds != 0) setFastModeEnabled(false, "Mode Fast otomatis OFF karena Time Budget bukan 0 menit.")
prefs.edit().putInt("auto_move_budget_seconds", timeBudgetSeconds).apply()
searchBudgetManager = if (autoMoveEnabled) newSearchBudgetManager() else null
updateBudgetStatus()
updateFastModeButton()
status.text = "Time budget diubah: ${option.label}."
if (autoMoveEnabled) reanalyzeLatestPosition()
}
override fun onNothingSelected(parent: AdapterView<*>?) = Unit
}
humanEloSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
val profile = HumanEloProfile.values().getOrNull(position) ?: return
if (profile == humanEloProfile) return
cancelEventPlayback()
humanEloProfile = profile
intelligenceGameId = java.util.UUID.randomUUID().toString()
autoMove3Coordinator = AutoMove3Coordinator(intelligenceGameId, intelligenceProfile())
latestAutoMove3State = null
pendingSearchRecoveryFen = null
prefs.edit().putString("human_mode_elo", profile.name).apply()
if (autoMoveEnabled && humanModeEnabled) reanalyzeLatestPosition()
}
override fun onNothingSelected(parent: AdapterView<*>?) = Unit
}
}
private fun parseReviewScore(raw: String): com.chesspilot.engine.EngineScore? {
    val parts = raw.trim().split(Regex("\\s+"))
    val value = parts.getOrNull(1)?.toIntOrNull() ?: return null
    return when (parts.firstOrNull()) {
        "cp" -> com.chesspilot.engine.EngineScore.Centipawn(value)
        "mate" -> com.chesspilot.engine.EngineScore.Mate(value)
        else -> null
    }
}

private fun fenToPly(fen: String): Int {
    val fields = fen.trim().split(Regex("\\s+"))
    val fullmove = fields.getOrNull(5)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
    val blackToMove = fields.getOrNull(1) == "b"
    return ((fullmove - 1) * 2 + if (blackToMove) 1 else 0).coerceAtLeast(0)
}

private fun recordedGamesSnapshot(): List<com.chesspilot.recording.RecordedGame> =
    if (::gameRecorder.isInitialized) gameRecorder.games() else emptyList()

private fun currentOpeningSessionKey(): String = recordedGamesSnapshot().firstOrNull {
    it.source == com.chesspilot.recording.RecordedGame.SOURCE_LIVE &&
        it.recordingStatus == com.chesspilot.recording.RecordedGame.STATUS_RECORDING
}?.id ?: intelligenceGameId

private fun syncOpeningMetadata(fen: String, gamePly: Int, gameId: String?) {
    val progress = adaptiveOpeningEngine.evaluatePosition(fen, gamePly)
    if (gamePly == 0) lastActualOpeningMatch = null
    val actualNow = if (gamePly > 0) adaptiveOpeningEngine.identifyActualOpening(fen, gamePly) else null
    if (actualNow != null) lastActualOpeningMatch = actualNow
    val actual = actualNow ?: lastActualOpeningMatch
    val selected = progress.selected
    openingSessionController.reflectOpeningState(currentOpeningSessionKey(), fen, progress.state)
    val previousOpening = gameId?.let { id -> recordedGamesSnapshot().firstOrNull { it.id == id }?.opening }
    syncRecordedOpeningMoveMetadata(gameId, progress)
    val policyColor = when (selectedSide) {
        AutoMoveSide.WHITE -> OpeningPlayerColor.WHITE
        AutoMoveSide.BLACK -> OpeningPlayerColor.BLACK
        AutoMoveSide.IGNORE -> null
    }
    val currentSessionId = currentOpeningSessionKey()
    val automaticPolicy = if (
        humanModeEnabled && selected == null && policyColor != null &&
        openingPolicySuppressedSessionId != currentSessionId
    ) OpeningPolicyResolver.resolve(humanEloProfile, policyColor) else null
    val policyDescriptor = selected?.let { "MANUAL:${it.id}" }
        ?: automaticPolicy?.repertoireIds?.sorted()?.joinToString(",")?.let { "AUTO:${humanEloProfile.name}:$it" }
        ?: if (humanModeEnabled) "NO_AUTOMATIC_POLICY" else "STOCKFISH_NATIVE"
    val selectionMode = when {
        selected != null -> "MANUAL_LOCKED"
        openingPolicySuppressedSessionId == currentSessionId -> "NO_OPENING_FOR_GAME"
        openingPickerEnabled -> "PICKER_ON"
        humanModeEnabled -> "AUTOMATIC_POLICY"
        else -> "STOCKFISH_NATIVE"
    }
    // Include the recording identity: identical opening positions in two games
    // must not suppress metadata persistence for the second game.
    val syncKey = listOf(gameId.orEmpty(), currentSessionId, fen, selected?.id.orEmpty(), progress.state.name, progress.manuallyCancelled.toString(), humanModeEnabled.toString(), humanEloProfile.name, policyDescriptor, selectionMode).joinToString("|")
    if (syncKey == lastOpeningSyncKey) {
        updateOpeningButton()
        return
    }
    lastOpeningSyncKey = syncKey
    val metadata = RecordedOpeningMetadata(
        selectedOpeningId = selected?.id,
        selectedOpeningName = selected?.name,
        actualOpeningName = actual?.entry?.name ?: previousOpening?.actualOpeningName,
        actualOpeningId = actual?.entry?.id ?: previousOpening?.actualOpeningId,
        eco = actual?.entry?.eco ?: previousOpening?.eco,
        variation = actual?.entry?.name?.substringAfter(":", "")?.takeIf(String::isNotBlank) ?: previousOpening?.variation,
        state = progress.state.name,
        lastMatchingPly = progress.lastMatchingPly,
        manuallyCancelled = progress.manuallyCancelled,
        openingPolicy = policyDescriptor,
        selectionMode = selectionMode
    )
    if (gameId != null) {
        gameRecorder.updateGameMetadataAsync(
            gameId,
            humanModeElo = if (humanModeEnabled) humanEloProfile.label else "Stockfish",
            opening = metadata
        )
    }
    updateOpeningButton()
}

private fun syncRecordedOpeningMoveMetadata(
    gameId: String?,
    progress: com.chesspilot.opening.OpeningProgress
) {
    if (gameId.isNullOrBlank() || !openingCatalogReady) return
    val game = recordedGamesSnapshot().firstOrNull { it.id == gameId } ?: return
    val move = game.moves.lastOrNull() ?: return
    if (move.fenBefore.isBlank() || move.uci.isBlank()) return
    val selected = progress.selected
    val candidates = runCatching { openingRepository.indexedMatches(move.fenBefore) }
        .getOrDefault(emptyList())
        .filter { it.nextMoveUci.equals(move.uci, ignoreCase = true) }
        .mapNotNull { indexed ->
            openingRepository.findById(indexed.entryId)?.let { it to indexed }
        }
        .filter { (entry, _) -> selected == null || entry.family.equals(selected.family, ignoreCase = true) }
    val chosen = candidates.maxWithOrNull(
        compareBy<Pair<OpeningEntry, com.chesspilot.opening.OpeningIndexMatch>> { it.second.ply }
            .thenBy { it.first.name.length }
            .thenBy { it.first.eco }
    )?.first
    val isBookMove = chosen != null
    val metadata = com.chesspilot.recording.RecordedOpeningMoveMetadata(
        openingId = selected?.id ?: chosen?.id,
        openingName = selected?.name ?: chosen?.family,
        variationId = chosen?.id,
        variationName = chosen?.name,
        isBookMove = isBookMove,
        wasDeviation = com.chesspilot.recording.RecordedOpeningMovePolicy.isFirstDeviation(
            openingActive = selected != null,
            openingState = progress.state.name,
            isBookMove = isBookMove,
            previousMoves = game.moves.dropLast(1)
        )
    )
    gameRecorder.updateLastMoveOpeningMetadataForMoveAsync(gameId, move.uci, metadata)
}

private fun statusOrDeferOpeningError(message: String) {
    openingCatalogError = message
    if (::status.isInitialized) status.text = "Opening catalog gagal: $message"
}

private fun updateOpeningButton() {
    if (!::openingButton.isInitialized) return
    val selected = selectedOpening
    val state = adaptiveOpeningEngine.progress().state
    val sessionState = openingSessionController.snapshot().state
    openingButton.text = when {
        !openingCatalogReady && openingCatalogError != null -> "Pilih Opening: gagal dimuat • ketuk untuk coba lagi"
        !openingCatalogReady -> "Pilih Opening: memuat katalog…"
        sessionState == OpeningSessionState.MATCHING -> "Opening: mencari kecocokan…"
        sessionState == OpeningSessionState.WAITING_FOR_SELECTION -> "Opening Picker: menunggu pilihan"
        sessionState == OpeningSessionState.WAITING_FOR_TURN -> "Opening Picker: menunggu giliran"
        sessionState == OpeningSessionState.EXECUTING && selected == null -> "Opening Policy: otomatis"
        sessionState == OpeningSessionState.COMPLETED -> "Opening: completed"
        sessionState == OpeningSessionState.DEVIATED -> "Opening: deviated • kembali ke Human Mode"
        selected == null -> "Pilih Opening: No Opening"
        state == OpeningState.CANCELLED -> "Opening: Cancelled • ${selected.name}"
        else -> "Opening: ${selected.name} • ${state.name}"
    }
}

private fun showOpeningPicker(prefs: android.content.SharedPreferences, suppliedSuggestions: List<OpeningSuggestion> = emptyList()) {
    if (openingSessionController.snapshot().state == OpeningSessionState.WAITING_FOR_TURN) {
        status.text = "Opening Picker menunggu giliran warna yang dipilih sebelum pilihan dapat dikunci."
        return
    }
    if (!openingCatalogReady) {
        if (::status.isInitialized) status.text = "Opening catalog sedang dimuat di background…"
        Thread {
            val loaded = runCatching { openingRepository.all() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                loaded.onSuccess {
                    openingCatalogReady = it.isNotEmpty()
                    openingCatalogError = if (openingCatalogReady) null else "katalog kosong"
                    updateOpeningButton()
                    if (openingCatalogReady) showOpeningPicker(prefs)
                    else statusOrDeferOpeningError("katalog tidak berisi opening")
                }.onFailure { error ->
                    statusOrDeferOpeningError(error.message ?: error.javaClass.simpleName)
                    updateOpeningButton()
                }
            }
        }.start()
        return
    }
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(8), dp(16), dp(4))
    }
    val liveSuggestions = suppliedSuggestions.ifEmpty {
        val fen = latestBoardFen
        val color = when (selectedSide) {
            AutoMoveSide.WHITE -> OpeningPlayerColor.WHITE
            AutoMoveSide.BLACK -> OpeningPlayerColor.BLACK
            AutoMoveSide.IGNORE -> null
        }
        if (fen != null && color != null) runCatching {
            openingSuggestionEngine.findCompatibleOpenings(fen, fenToPly(fen), color)
        }.getOrDefault(emptyList()) else emptyList()
    }
    var expectedGeneration: Long? = if (openingPickerWaiting) openingSessionController.snapshot().generation else null
    val pickerSwitch = Switch(this).apply {
        text = "Opening Picker: ON (tunggu pilihan saat opening cocok)"
        setTextColor(Color.WHITE)
        isChecked = openingPickerEnabled
        setOnCheckedChangeListener { _, checked ->
            openingPickerEnabled = checked
            if (checked) setFastModeEnabled(false, "Mode Fast otomatis OFF karena Opening Picker aktif.")
            updateFastModeButton()
            prefs.edit().putBoolean("opening_picker_enabled", checked).apply()
            text = if (checked) "Opening Picker: ON (tunggu pilihan saat opening cocok)" else "Opening Picker: OFF (Auto Move berjalan normal)"
            if (checked) {
                openingPickerSuppressedSessionId = null
                val currentFen = latestBoardFen
                if (autoMoveEnabled && selectedOpening == null && currentFen != null && liveSuggestions.isNotEmpty()) {
                    // The picker is already visible: turn it into the live waiting picker
                    // instead of opening a duplicate dialog.
                    cancelPendingAutoMove()
                    engine.stop()
                    val waiting = openingSessionController.waitForSelection(
                        currentOpeningSessionKey(), currentFen, liveSuggestions.map { it.entry.id }
                    )
                    expectedGeneration = waiting.generation
                    updateOpeningButton()
                    status.text = "Opening cocok ditemukan • Auto Move ditahan sampai pilihan dikonfirmasi. Board monitor tetap aktif."
                } else if (autoMoveEnabled && liveSuggestions.isEmpty()) {
                    reanalyzeLatestPosition()
                }
            } else if (openingPickerWaiting) {
                latestBoardFen?.let { openingSessionController.cancelWaiting(currentOpeningSessionKey(), it) }
                expectedGeneration = null
                openingPickerDialog?.dismiss()
                updateOpeningButton()
                status.text = "Opening Picker OFF • Auto Move dilanjutkan tanpa menunggu pilihan."
                reanalyzeLatestPosition()
            }
        }
    }
    pickerSwitch.text = if (openingPickerEnabled) "Opening Picker: ON (tunggu pilihan saat opening cocok)" else "Opening Picker: OFF (Auto Move berjalan normal)"
    val suggestionSummary = TextView(this).apply {
        text = if (liveSuggestions.isEmpty()) "Tidak ada opening yang cocok dengan posisi saat ini. Gunakan pencarian untuk memilih manual."
        else "OPENING YANG COCOK (${liveSuggestions.size})\n" + liveSuggestions.take(8).joinToString("\n") {
            "${it.entry.eco} • ${it.entry.name} • langkah: ${it.nextMoveUci}${if (it.transposition) " • transposisi" else ""}"
        }
        textSize = 11f
        setTextColor(Color.rgb(190, 215, 230))
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }
    val search = EditText(this).apply {
        hint = "Cari nama opening, variasi, atau ECO…"
        isSingleLine = true
        setText(selectedOpening?.name.orEmpty())
    }
    val list = ListView(this)
    container.addView(pickerSwitch, LinearLayout.LayoutParams(-1, dp(44)))
    container.addView(suggestionSummary, LinearLayout.LayoutParams(-1, -2))
    container.addView(search, LinearLayout.LayoutParams(-1, dp(48)))
    container.addView(list, LinearLayout.LayoutParams(-1, dp(380)))
    var results = emptyList<OpeningEntry>()
    val adapter = object : ArrayAdapter<OpeningEntry>(this, android.R.layout.simple_list_item_2, android.R.id.text1, mutableListOf()) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = super.getView(position, convertView, parent)
            val entry = getItem(position) ?: return row
            row.findViewById<TextView>(android.R.id.text1).apply {
                text = entry.name
                setTextColor(Color.WHITE)
                textSize = 14f
            }
            row.findViewById<TextView>(android.R.id.text2).apply {
                text = "${entry.eco} • ${entry.playingStyle} • kompleksitas ${entry.complexity}/5"
                setTextColor(Color.rgb(166, 184, 199))
                textSize = 11f
            }
            row.setBackgroundColor(Color.rgb(31, 43, 57))
            return row
        }
    }
    list.adapter = adapter
    fun refresh(query: String) {
        val searched = openingRepository.search(query, limit = 180)
        results = (liveSuggestions.map { it.entry } + searched).distinctBy { it.id }.take(200)
        adapter.clear()
        adapter.addAll(results)
        adapter.notifyDataSetChanged()
    }
    refresh(search.text.toString())
    search.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = refresh(s?.toString().orEmpty())
        override fun afterTextChanged(s: Editable?) = Unit
    })
    val dialog = AlertDialog.Builder(this)
        .setTitle("Pilih Opening")
        .setView(container)
        .setNeutralButton("Batalkan Opening", null)
        .setNegativeButton("No Opening", null)
        .setPositiveButton("Tutup", null)
        .create()
    openingPickerDialog = dialog
    dialog.setOnDismissListener {
        if (openingPickerDialog === dialog) openingPickerDialog = null
    }
    fun commitSelection(entry: OpeningEntry) {
        cancelPendingAutoMove()
        val currentFen = latestBoardFen
        if (currentFen == null) {
            status.text = "Tidak bisa mengunci opening: posisi papan belum tersedia."
            return
        }
        val selectedColor = when (selectedSide) {
            AutoMoveSide.WHITE -> OpeningPlayerColor.WHITE
            AutoMoveSide.BLACK -> OpeningPlayerColor.BLACK
            AutoMoveSide.IGNORE -> null
        }
        val sideToMove = currentFen.trim().split(Regex("\\s+")).getOrNull(1)
        val currentTurnColor = when (sideToMove) {
            "w" -> OpeningPlayerColor.WHITE
            "b" -> OpeningPlayerColor.BLACK
            else -> null
        }
        // Revalidate the selected catalog line against the exact current board,
        // including when the opponent is to move. The next book move must belong
        // to the actual side-to-move and remain legal before the selection is locked.
        if (selectedColor != null) {
            if (currentTurnColor == null) {
                status.text = "Tidak bisa mengunci opening: FEN terbaru tidak memiliki giliran yang valid."
                return
            }
            val currentMatches = runCatching { openingRepository.indexedMatches(currentFen) }
                .getOrElse {
                    status.text = "Tidak bisa memverifikasi opening pada posisi terbaru: ${it.message ?: it.javaClass.simpleName}"
                    return
                }
            val selectedMatch = currentMatches.firstOrNull { it.entryId == entry.id }
            val validation = com.chesspilot.opening.OpeningCompatibilityResolver.resolve(
                currentFen, currentTurnColor, selectedMatch
            )
            if (!validation.compatible) {
                status.text = "Pilihan ${entry.name} tidak lagi cocok dengan posisi terbaru (${validation.status}). Pilih ulang dari saran terkini."
                dialog.dismiss()
                showOpeningPicker(prefs)
                return
            }
        }
        val sessionId = currentOpeningSessionKey()
        val selectionGeneration = expectedGeneration
        val accepted = if (selectionGeneration != null) {
            openingSessionController.select(sessionId, currentFen, selectionGeneration, entry.id)
        } else {
            openingSessionController.selectManual(sessionId, currentFen, entry.id)
            true
        }
        if (!accepted) {
            status.text = "Pilihan opening kedaluwarsa karena posisi berubah. Pilih ulang dari posisi terbaru."
            dialog.dismiss()
            return
        }
        // Selecting a repertoire is a hard Fast Mode conflict. Disable before
        // mutating selectedOpening so the toggle, pending search, and persisted state
        // cannot temporarily disagree with eligibility.
        if (fastModeEnabled) {
            setFastModeEnabled(false, "Mode Fast otomatis OFF karena Opening dipilih.")
        }
        selectedOpening = entry
        openingPickerSuppressedSessionId = null
        openingPolicySuppressedSessionId = null
        adaptiveOpeningEngine.select(entry)
        status.text = "Menyiapkan repertoire ${entry.name} di background…"
        Thread {
            val prepared = openingRepository.prepareRepertoire(entry)
            runOnUiThread {
                if (!isFinishing && !isDestroyed && selectedOpening?.id == entry.id) {
                    status.text = "Repertoire siap • $prepared jalur tervalidasi"
                    reanalyzeLatestPosition()
                }
            }
        }.start()
        prefs.edit()
            .putString("selected_opening_id", entry.id)
            .putBoolean("opening_manually_cancelled", false)
            .apply()
        updateOpeningButton()
        dialog.dismiss()
        status.text = "Repertoire dipilih: ${entry.name}. Engine akan mengikuti jalur yang cocok dengan posisi aktual."
        if (autoMoveEnabled) reanalyzeLatestPosition()
    }

    list.setOnItemClickListener { _, _, position, _ ->
        val entry = results.getOrNull(position) ?: return@setOnItemClickListener
        val color = when (selectedSide) {
            AutoMoveSide.WHITE -> OpeningPlayerColor.WHITE
            AutoMoveSide.BLACK -> OpeningPlayerColor.BLACK
            AutoMoveSide.IGNORE -> null
        }
        val currentFen = latestBoardFen
        val sideToMove = currentFen?.trim()?.split(Regex("\\s+"))?.getOrNull(1)
        val selectedTurn = when (color) {
            OpeningPlayerColor.WHITE -> "w"
            OpeningPlayerColor.BLACK -> "b"
            null -> null
        }
        if (color != null && currentFen != null && sideToMove == selectedTurn) {
            val indexed = runCatching { openingRepository.indexedMatches(currentFen) }.getOrDefault(emptyList())
            val selectedMatch = indexed.firstOrNull { it.entryId == entry.id }
            val compatibility = com.chesspilot.opening.OpeningCompatibilityResolver.resolve(currentFen, color, selectedMatch)
            if (!compatibility.compatible) {
                val alternatives = openingSuggestionEngine.findCompatibleAlternatives(
                    entry, currentFen, fenToPly(currentFen), color
                )
                if (alternatives.isNotEmpty()) {
                    val alternativesText = alternatives.take(8).joinToString("\n") {
                        "${it.entry.name} (${it.entry.eco}) — ${it.nextMoveUci} • ${it.alternativeRelation?.name?.lowercase()?.replace('_', ' ')}"
                    }
                    AlertDialog.Builder(this)
                        .setTitle("Alternatif Opening yang Kompatibel")
                        .setMessage("Tidak ditemukan kelanjutan legal untuk ${entry.name} pada posisi ini. Berikut alternatif yang terhubung melalui family, urutan langkah bersama, atau transposisi, dan memiliki langkah legal untuk warna yang dipilih:\n\n$alternativesText\n\nPilih alternatif untuk melihat konfirmasi. NO akan mengembalikan lu ke opening picker tanpa mengubah pilihan sebelumnya.")
                        .setItems(alternatives.take(8).map {
                            "${it.entry.name} (${it.entry.eco}) — ${it.nextMoveUci} • ${it.alternativeRelation?.name?.lowercase()?.replace('_', ' ')}"
                        }.toTypedArray()) { _, index ->
                            val chosen = alternatives.getOrNull(index) ?: return@setItems
                            AlertDialog.Builder(this)
                                .setTitle("Konfirmasi Opening")
                                .setMessage("Pilih ${chosen.entry.name} dan kunci repertoire ini?")
                                .setPositiveButton("YES") { _, _ -> commitSelection(chosen.entry) }
                                .setNegativeButton("NO", null)
                                .show()
                        }
                        .setNegativeButton("NO", null)
                        .show()
                } else {
                    status.text = "Tidak ada alternatif yang terbukti terhubung dengan ${entry.name} dan memiliki kelanjutan legal untuk warna serta posisi saat ini. Pilihan sebelumnya tidak diubah."
                }
                return@setOnItemClickListener
            }
        }
        showOpeningDetails(entry) { commitSelection(entry) }
    }
    dialog.setOnShowListener {
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = selectedOpening != null
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            cancelPendingAutoMove()
            cancelEventPlayback()
            adaptiveOpeningEngine.clear()
            val currentFen = latestBoardFen
            if (currentFen == null) {
                status.text = "Tidak bisa memilih No Opening: posisi papan belum tersedia."
                return@setOnClickListener
            }
            openingSessionController.cancel(currentOpeningSessionKey(), currentFen)
            openingPickerSuppressedSessionId = recordedGamesSnapshot().firstOrNull {
                it.source == com.chesspilot.recording.RecordedGame.SOURCE_LIVE &&
                    it.recordingStatus == com.chesspilot.recording.RecordedGame.STATUS_RECORDING
            }?.id ?: intelligenceGameId
            openingPolicySuppressedSessionId = openingPickerSuppressedSessionId
            selectedOpening = null
            lastOpeningSyncKey = ""
            lastActualOpeningMatch = null
            prefs.edit().remove("selected_opening_id").putBoolean("opening_manually_cancelled", false).apply()
            updateOpeningButton()
            dialog.dismiss()
            status.text = "No Opening dipilih. Engine kembali menggunakan pencarian normal."
            if (autoMoveEnabled) reanalyzeLatestPosition()
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            cancelPendingAutoMove()
            cancelEventPlayback()
            adaptiveOpeningEngine.cancel()
            latestBoardFen?.let { openingSessionController.cancel(currentOpeningSessionKey(), it) }
            prefs.edit().putBoolean("opening_manually_cancelled", true).apply()
            updateOpeningButton()
            dialog.dismiss()
            status.text = "Opening dibatalkan. Human Mode Elo dan Engine Search Budget tidak diubah."
            if (autoMoveEnabled) reanalyzeLatestPosition()
        }
    }
    dialog.show()
}

private fun showOpeningDetails(entry: OpeningEntry, onSelect: () -> Unit) {
    val message = buildString {
        append("ECO: ${entry.eco}\n")
        append("Sisi: ${entry.side}\n")
        append("Gaya: ${entry.playingStyle}\n")
        append("Kompleksitas: ${entry.complexity}/5\n\n")
        append("${entry.description}\n\n")
        append("Kekuatan\n• ${entry.strengths.joinToString("\n• ")}\n\n")
        append("Kelemahan\n• ${entry.weaknesses.joinToString("\n• ")}\n\n")
        append("Tujuan strategis\n• ${entry.strategicGoals.joinToString("\n• ")}\n\n")
        append("Posisi umum: ${entry.typicalPositions}\n")
        append("Cocok untuk: ${entry.recommendedFor}")
    }
    AlertDialog.Builder(this)
        .setTitle(entry.name)
        .setMessage(message)
        .setPositiveButton("Pilih Opening") { _, _ -> onSelect() }
        .setNegativeButton("Kembali", null)
        .show()
}

private fun intelligenceProfile(): HumanEloProfile =
    if (humanModeEnabled) humanEloProfile else HumanEloProfile.STOCKFISH

private fun intelligenceSummary(): String {
    val state = latestAutoMove3State ?: return "Intelligence menunggu analisis"
    val phase = state.phase?.phase?.label ?: "fase —"
    val complexity = state.complexity?.category?.name ?: "kompleksitas —"
    val event = state.events.lastOrNull { it.status != com.chesspilot.intelligence.ThinkingEventStatus.REJECTED }
        ?.let { "event ${it.type.name}" }
    val history = "${state.phaseHistory.size} transisi fase"
    val benchmarkSamples = state.benchmark.phases.values.sumOf { it.samples }
    val benchmark = "benchmark $benchmarkSamples samples${if (state.benchmark.calibrated) " • calibrated" else " • belum terkalibrasi"}"
    return listOfNotNull(phase, complexity, history, benchmark, event).joinToString(" • ")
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
private fun styledSpinnerAdapter(items: List<String>): ArrayAdapter<String> =
object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
return (super.getView(position, convertView, parent) as TextView).apply {
setTextColor(Color.WHITE)
textSize = 13f
setPadding(dp(8), 0, dp(8), 0)
}
}
override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
return (super.getDropDownView(position, convertView, parent) as TextView).apply {
setTextColor(Color.WHITE)
setBackgroundColor(Color.rgb(31, 43, 57))
setPadding(dp(12), dp(10), dp(12), dp(10))
}
}
}.also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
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
cancelPendingAutoMove()
cancelEventPlayback()
if (!enabled && openingPickerWaiting) {
    latestBoardFen?.let { openingSessionController.cancelWaiting(currentOpeningSessionKey(), it) }
    openingPickerDialog?.dismiss()
    updateOpeningButton()
}
autoMoveEnabled = enabled
if (!enabled) setFastModeEnabled(false, "Mode Fast otomatis OFF karena Auto Move nonaktif.")
searchBudgetManager = if (enabled) newSearchBudgetManager() else null
intelligenceGameId = java.util.UUID.randomUUID().toString()
autoMove3Coordinator = AutoMove3Coordinator(intelligenceGameId, intelligenceProfile())
latestAutoMove3State = null
pendingSearchRecoveryFen = null
pendingPlayedMoveBeforeFen = null
pendingPlayedMoveUci = null
lastIntelligenceFullmove = 0
autoMoveHandler.removeCallbacks(budgetUiRunnable)
if (enabled) autoMoveHandler.post(budgetUiRunnable)
updateBudgetStatus()
getSharedPreferences("chesspilot_preferences", MODE_PRIVATE)
.edit().putBoolean("auto_move_enabled", enabled).apply()
autoMoveButton.text = if (enabled) "Auto Move 3.0: ON" else "Auto Move 3.0: OFF"
autoMoveButton.backgroundTintList = android.content.res.ColorStateList.valueOf(
if (enabled) Color.rgb(25, 135, 84) else Color.rgb(75, 85, 99)
)
updateHumanModeButton()
updateFastModeButton()
status.text = if (enabled) {
"Auto Move aktif • menunggu giliran yang dipilih dan time budget."
} else {
"Auto Move nonaktif • analisis dan panah tetap tersedia"
}
applyAutomationSettings()
if (enabled) reanalyzeLatestPosition()
}
private fun currentAutomationGameId(): String = recordedGamesSnapshot().firstOrNull {
    it.source == com.chesspilot.recording.RecordedGame.SOURCE_LIVE &&
        it.recordingStatus == com.chesspilot.recording.RecordedGame.STATUS_RECORDING
}?.id ?: intelligenceGameId

private fun fastModeEligibility(): com.chesspilot.automation.FastModeEligibilityResult =
    com.chesspilot.automation.FastModeEligibility.resolve(
        engineActive = ::engine.isInitialized,
        autoMoveEnabled = autoMoveEnabled,
        humanModeEnabled = humanModeEnabled,
        openingPickerEnabled = openingPickerEnabled || selectedOpening != null,
        timeBudgetSeconds = timeBudgetSeconds
    )

private fun setFastModeEnabled(enabled: Boolean, message: String? = null) {
    val accepted = enabled && fastModeEligibility().allowed
    fastModeEnabled = accepted
    getSharedPreferences("chesspilot_preferences", MODE_PRIVATE).edit()
        .putBoolean("fast_mode_enabled", accepted).apply()
    if (!accepted) {
        cancelPendingAutoMove()
        if (::engine.isInitialized) engine.stop()
        generation++
        pendingPositionKey = ""
    }
    updateFastModeButton()
    if (!message.isNullOrBlank() && ::status.isInitialized) status.text = message
}

private fun updateFastModeButton() {
    if (!::fastModeButton.isInitialized) return
    val eligibility = fastModeEligibility()
    fastModeButton.isEnabled = fastModeEnabled || eligibility.allowed
    fastModeButton.text = if (fastModeEnabled) {
        "Mode Fast — 0.1 detik: ON"
    } else if (eligibility.allowed) {
        "Mode Fast — 0.1 detik: OFF"
    } else {
        "Mode Fast — tidak tersedia (${eligibility.reason})"
    }
    fastModeButton.backgroundTintList = android.content.res.ColorStateList.valueOf(
        if (fastModeEnabled) Color.rgb(25, 135, 84) else Color.rgb(75, 85, 99)
    )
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
private fun newSearchBudgetManager() = AdaptiveSearchBudgetManager(
timeBudgetSeconds * 1_000L,
expectedPlies = if (selectedSide == AutoMoveSide.IGNORE) 70 else 35
)
private fun scheduleAutoMove(fen: String, move: String, expectedGameId: String? = null) {
cancelPendingAutoMove()
val from = move.substring(0, 2)
val to = move.substring(2, 4)
val scheduleToken = autoMoveScheduleGeneration
pendingAutoMoveFen = fen
val runnable = object : Runnable {
override fun run() {
if (scheduleToken != autoMoveScheduleGeneration) return
pendingAutoMoveRunnable = null
pendingAutoMoveFen = null
updateBudgetStatus()
if (!autoMoveEnabled || isFinishing || isDestroyed) return
if (expectedGameId != null && expectedGameId != currentAutomationGameId()) return
if (fastModeEnabled && !fastModeEligibility().allowed) {
    setFastModeEnabled(false, "Mode Fast dibatalkan karena syarat aktivasi berubah.")
    return
}
if (latestBoardFen != fen || !AutoMoveTurnDetector.shouldEngineMove(fen, selectedSide)) {
status.text = "Auto Move dibatalkan: posisi atau giliran sudah berubah."
return
}
val script = "window.ChessPilotAutomation && window.ChessPilotAutomation.play(" +
JSONObject.quote(fen) + "," + JSONObject.quote(from) + "," +
JSONObject.quote(to) + ",null)"
webView.evaluateJavascript(script, null)
}
}
pendingAutoMoveRunnable = runnable
val decision = searchBudgetManager?.lastDecision()
status.text = if (decision != null) {
"Auto Move cepat • Stockfish berpikir ${formatDelay(decision.searchTimeMs)} (${decision.complexity})."
} else "Auto Move: menjalankan langkah segera."
autoMoveHandler.post(runnable)
updateBudgetStatus()
}
private fun cancelEventPlayback() {
    pendingEventPlaybackRunnable?.let(autoMoveHandler::removeCallbacks)
    pendingEventPlaybackRunnable = null
    pendingEventId?.let { autoMove3Coordinator?.cancelEvent(it) }
    pendingEventId = null
    pendingEventTitle = null
    pendingEventFen = null
    eventPlaybackManager.cancel()
    postEventSearchOverrideMs = null
    restoreSearchAllocationMs = null
    updateBudgetStatus()
}

private fun startEventPlayback(event: ThinkingEvent, fen: String, currentAllocationMs: Long?, token: Int): Boolean {
    val coordinator = autoMove3Coordinator ?: return false
    val pending = coordinator.confirmEventForPlayback(event.id) ?: return false
    val playback = eventPlaybackManager.begin(
        pending,
        currentDelayMs = currentAllocationMs ?: 0L,
        remainingBudgetMs = searchBudgetManager?.remainingTimeMs()
    )
        ?: run { coordinator.cancelEvent(pending.id); return false }
    coordinator.markEventPlaying(pending.id)
    pendingEventId = pending.id
    pendingEventTitle = eventTitle(pending.type)
    pendingEventFen = fen
    if (restoreSearchAllocationMs == null) restoreSearchAllocationMs = currentAllocationMs
    status.text = "${pendingEventTitle} • berpikir ${formatDelay(playback.remainingMs)} • alokasi ${currentAllocationMs ?: 0L}ms disimpan"
    updateBudgetStatus()
    scheduleEventPlaybackContinuation(token, playback.remainingMs)
    return true
}

private fun eventTitle(type: ThinkingEventType): String = when (type) {
    ThinkingEventType.BRILLIANT_MOVE -> "FOUND_BRILLIANT"
    ThinkingEventType.UNEXPECTED_MOVE -> "UNEXPECTED_MOVE"
    ThinkingEventType.CRITICAL_POSITION -> "CRITICAL_POSITION"
    ThinkingEventType.FORCED_MATE -> "FORCED_MATE"
    ThinkingEventType.TACTICAL_OPPORTUNITY -> "TACTICAL_OPPORTUNITY"
    else -> type.name
}

private fun scheduleEventPlaybackContinuation(token: Int, delayMs: Long) {
    val runnable = object : Runnable {
        override fun run() {
            if (token != generation || isFinishing || isDestroyed) return
            val playback = eventPlaybackManager.completeIfElapsed()
            if (playback.activeEventId != null) {
                pendingEventPlaybackRunnable = this
                autoMoveHandler.postDelayed(this, minOf(250L, playback.remainingMs.coerceAtLeast(1L)))
                updateBudgetStatus()
                return
            }
            pendingEventId?.let { autoMove3Coordinator?.completeEvent(it) }
            val completedEventTitle = pendingEventTitle ?: "Thinking event"
            pendingEventId = null
            pendingEventTitle = null
            pendingEventFen = null
            pendingEventPlaybackRunnable = null
            postEventSearchOverrideMs = 1_500L
            status.text = "${completedEventTitle} selesai • analisis dilanjutkan; alokasi sebelumnya dipulihkan."
            updateBudgetStatus()
            reanalyzeLatestPosition()
        }
    }
    pendingEventPlaybackRunnable = runnable
    autoMoveHandler.postDelayed(runnable, minOf(250L, delayMs.coerceAtLeast(1L)))
}

private fun cancelPendingAutoMove() {
autoMoveScheduleGeneration++
pendingAutoMoveRunnable?.let { autoMoveHandler.removeCallbacks(it) }
pendingAutoMoveRunnable = null
pendingAutoMoveFen = null
updateBudgetStatus()
}
private fun updateBudgetStatus() {
if (!::budgetStatusView.isInitialized) return
val manager = searchBudgetManager
if (!autoMoveEnabled || manager == null) {
    budgetStatusView.text = "Search budget ${formatClock(timeBudgetSeconds * 1_000L)} • Auto Move OFF\n${intelligenceSummary()}"
    if (::budgetProgressBar.isInitialized) budgetProgressBar.progress = 0
    return
}
val total = manager.totalTimeMs()
val consumed = manager.consumedTimeMs()
if (::budgetProgressBar.isInitialized) {
    budgetProgressBar.progress = if (total > 0L) {
        ((consumed.toDouble() / total.toDouble()) * budgetProgressBar.max)
            .toInt().coerceIn(0, budgetProgressBar.max)
    } else 0
}
val decision = manager.lastDecision()
val allocation = decision?.let { " • Alokasi ${formatDelay(it.searchTimeMs)} (${it.complexity})" }.orEmpty()
val mode = if (manager.isFastMode()) "Fast mode" else "Adaptive search"
val playback = eventPlaybackManager.snapshot()
val playbackSummary = if (playback.activeEventId != null) "\nEvent playback • sisa ${formatClock(playback.remainingMs)}" else ""
budgetStatusView.text =
"Search ${formatClock(manager.totalTimeMs())} • Terpakai ${formatClock(manager.consumedTimeMs())} • Sisa ${formatClock(manager.remainingTimeMs())}\n" +
"$mode • ${manager.completedSearchCount()} analisis selesai$allocation$playbackSummary\n${intelligenceSummary()}"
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
override fun onPause() {
    generation++
    pendingEventPlaybackRunnable?.let(autoMoveHandler::removeCallbacks)
    pendingEventPlaybackRunnable = null
    if (eventPlaybackManager.snapshot().activeEventId != null) eventPlaybackManager.pause()
    updateBudgetStatus()
    autoMoveHandler.removeCallbacks(budgetUiRunnable)
    cancelPendingAutoMove()
    if (::engine.isInitialized) {
        engine.stop()
        val interruptedMs = engine.consumeInterruptedSearchTimeMs()
        if (interruptedMs > 0L) searchBudgetManager?.recordSearchTime(interruptedMs)
    }
    super.onPause()
}

override fun onResume() {
    super.onResume()
    if (eventPlaybackManager.snapshot().activeEventId != null) {
        val playback = eventPlaybackManager.resume()
        scheduleEventPlaybackContinuation(generation, playback.remainingMs)
    } else if (autoMoveEnabled && latestBoardPayload != null && !isFinishing && !isDestroyed) {
        reanalyzeLatestPosition()
    }
    if (autoMoveEnabled) autoMoveHandler.post(budgetUiRunnable)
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
cancelPendingAutoMove()
cancelEventPlayback()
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
private fun loadBoardMonitorScript(): String =
assets.open("board_monitor.js").bufferedReader().use { it.readText() }
.replace("__CP_TOKEN__", bridgeToken)
private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
private data class BudgetOption(val label: String, val seconds: Int)
private companion object {
private const val OPPONENT_PREVIEW_MS = 120L
private const val FAST_MODE_SEARCH_MS = 100L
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
}
}
