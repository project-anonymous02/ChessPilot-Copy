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
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import com.chesspilot.automation.AutoMoveSide
import com.chesspilot.automation.AutoMoveTurnDetector
import com.chesspilot.automation.human.HumanEloProfile
import com.chesspilot.automation.human.HumanMoveSelector
import com.chesspilot.engine.EngineResult
import com.chesspilot.engine.StockfishEngine
import com.chesspilot.engine.AdaptiveSearchBudgetManager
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
private lateinit var budgetProgressBar: ProgressBar
private lateinit var overlayRoot: FrameLayout
private lateinit var controlPanel: LinearLayout
private lateinit var panelScroll: ScrollView
private lateinit var floatingLogo: TextView
private val autoMoveHandler = Handler(Looper.getMainLooper())
private var autoMoveEnabled = false
private var selectedSide = AutoMoveSide.WHITE
private var timeBudgetSeconds = 600
private var humanModeEnabled = false
private var humanEloProfile = HumanEloProfile.ELO_1000
private var searchBudgetManager: AdaptiveSearchBudgetManager? = null
private var pendingAutoMoveRunnable: Runnable? = null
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
searchBudgetManager = if (autoMoveEnabled) newSearchBudgetManager() else null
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
text = "−"
contentDescription = "Minimize ChessPilot"
setTextColor(Color.WHITE)
backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(55, 69, 83))
setOnClickListener { minimizeOverlay() }
})
content.addView(header)
addAutomationSettings(content, prefs)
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
content.addView(TextView(this).apply {
text = "PERINGATAN: Gunakan analisis dan automasi hanya pada latihan, bot, atau posisi yang memang diizinkan. Bantuan engine saat pertandingan melawan manusia dapat melanggar aturan Fair Play Chess.com dan berisiko menyebabkan sanksi akun."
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
searchBudgetManager = if (autoMoveEnabled) newSearchBudgetManager() else null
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
cancelPendingAutoMove()
}
latestBoardFen = fen
latestBoardPayload = payload
val fallbackKey = fen + if (metadataComplete) "|complete" else "|incomplete"
val positionKey = data.optString("key").ifBlank { fallbackKey }
if (positionKey == pendingPositionKey ||
(positionKey == lastPositionKey && pendingPositionKey.isBlank())
) return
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
val searchBudget = if (shouldEngineMoveNow) {
val profileMultiplier = if (useHumanProfile) humanEloProfile.searchTimeMultiplier else 1.0
(searchBudgetManager ?: newSearchBudgetManager().also { searchBudgetManager = it })
    .nextSearchBudgetMs(fen, profileMultiplier)
} else null
val onAnalysis: (EngineResult) -> Unit = { result ->
if (shouldEngineMoveNow && result is EngineResult.Success) {
searchBudgetManager?.recordSearchTime(result.analysis.searchTimeMs)
}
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
if (searchBudget != null) {
if (useHumanProfile) engine.analyzeCandidatesForTime(
fen, searchBudget, humanEloProfile.multiPvCount, onAnalysis
)
else engine.analyzeForTime(fen, searchBudget, onAnalysis)
} else if (autoMoveEnabled) {
// The opponent's turn is preview-only: avoid a full depth-12 search that
// could occupy the single Stockfish worker before our next move.
engine.analyzeForTime(fen, OPPONENT_PREVIEW_MS, onAnalysis)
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
panel.addView(humanModeButton)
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
timeBudgetSeconds = option.seconds
prefs.edit().putInt("auto_move_budget_seconds", timeBudgetSeconds).apply()
searchBudgetManager = if (autoMoveEnabled) newSearchBudgetManager() else null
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
autoMoveEnabled = enabled
searchBudgetManager = if (enabled) newSearchBudgetManager() else null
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
private fun newSearchBudgetManager() = AdaptiveSearchBudgetManager(
timeBudgetSeconds * 1_000L,
expectedPlies = if (selectedSide == AutoMoveSide.IGNORE) 70 else 35
)
private fun scheduleAutoMove(fen: String, move: String) {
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
    budgetStatusView.text = "Search budget ${formatClock(timeBudgetSeconds * 1_000L)} • Auto Move OFF"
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
budgetStatusView.text =
"Search ${formatClock(manager.totalTimeMs())} • Terpakai ${formatClock(manager.consumedTimeMs())} • Sisa ${formatClock(manager.remainingTimeMs())}\n" +
"$mode • ${manager.completedSearchCount()} analisis selesai$allocation"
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
cancelPendingAutoMove()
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
