package com.chesspilot

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.chesspilot.engine.EngineResult
import com.chesspilot.engine.StockfishEngine
import com.chesspilot.recording.GameRecordingStore
import com.chesspilot.recording.RecordedGame
import com.chesspilot.recording.RecordedMove
import com.chesspilot.automation.human.HumanEloProfile
import com.chesspilot.recording.RecordedAnalysisMetadata
import com.chesspilot.engine.EngineScore
import com.chesspilot.engine.EngineAnalysis
import com.chesspilot.engine.ScorePerspective
import com.chesspilot.opening.OpeningMatcher
import com.chesspilot.opening.OpeningRepository
import com.chesspilot.intelligence.ReviewAnalyzer
import com.chesspilot.intelligence.ReviewMoveInput
import com.chesspilot.intelligence.MaterialSacrificeValidator
import com.github.bhlangonijr.chesslib.Side
import com.chesspilot.intelligence.ComplexitySignals
import com.chesspilot.intelligence.GamePhaseIntelligence
import com.chesspilot.intelligence.PositionComplexityAnalyzer
import com.chesspilot.intelligence.MateIntelligence
import com.chesspilot.intelligence.AccuracyCalculator
import com.chesspilot.intelligence.ReviewMoveLabel
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Local archive and move-by-move replay for automatically recorded games. */
class ReviewGameActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val storageExecutor = Executors.newSingleThreadExecutor()
    private lateinit var store: GameRecordingStore
    private lateinit var engine: StockfishEngine
    private lateinit var openingRepository: OpeningRepository
    private var openingCatalogReady = false
    private var fullAnalysisRunning = false
    private lateinit var fullAnalysisButton: Button
    private var selectedGame: RecordedGame? = null
    private var positionIndex = 0
    private var autoplay = false
    private var playbackDelayMs = 900L
    private var autoplayTask: Runnable? = null
    private var analysisGeneration = 0
    private lateinit var analysisText: TextView
    private lateinit var boardView: ChessBoardView
    private lateinit var moveIndicator: TextView
    private lateinit var fenText: TextView
    private lateinit var moveLabel: TextView
    private lateinit var autoplayButton: Button
    private val moveHistoryButtons = mutableListOf<Button>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = GameRecordingStore(this)
        engine = StockfishEngine(this)
        openingRepository = OpeningRepository(this)
        storageExecutor.execute {
            runCatching { openingRepository.all() }
            runOnUiThread { openingCatalogReady = runCatching { openingRepository.all().isNotEmpty() }.getOrDefault(false) }
        }
        positionIndex = savedInstanceState?.getInt(STATE_POSITION, 0) ?: 0
        val gameId = savedInstanceState?.getString(STATE_GAME_ID)
        val loadedGames = runCatching { store.load() }
        selectedGame = if (loadedGames.isSuccess) gameId?.let { id -> loadedGames.getOrNull()?.firstOrNull { it.id == id } } else null
        if (selectedGame == null) showGameList() else showReview(selectedGame!!)
    }

    private fun showGameList() {
        stopAutoplay()
        val root = pageRoot()
        root.addView(header("Review Game", "Riwayat permainan yang direkam ChessPilot"))
        val loaded = runCatching { store.load() }
        val games = loaded.getOrDefault(emptyList()).sortedByDescending { it.createdAtMs }
        if (loaded.isFailure) {
            root.addView(infoCard("Arsip tidak dapat dibaca", "Data lama tidak dihapus dan penulisan baru diblokir untuk mencegah kehilangan riwayat. Tutup aplikasi dan pulihkan file arsip dari cadangan sebelum mencoba lagi. Detail: ${loaded.exceptionOrNull()?.message ?: "kesalahan baca"}"))
        } else if (games.isEmpty()) {
            root.addView(infoCard("Belum ada game tersimpan", "Aktifkan Auto Move pada sebuah permainan. ChessPilot akan menyimpan setiap perubahan posisi legal yang terkonfirmasi sampai game berakhir."))
        } else {
            root.addView(label("${games.size} GAME TERSIMPAN", 11f, MUTED, true).apply {
                setPadding(dp(3), dp(18), 0, dp(8))
            })
            games.forEach { game ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    background = rounded(CARD, dp(14))
                }
                val title = when {
                    game.whitePlayer.isNotBlank() || game.blackPlayer.isNotBlank() ->
                        "${game.whitePlayer.ifBlank { "White" }}  vs  ${game.blackPlayer.ifBlank { "Black" }}"
                    else -> "Game ${game.id.take(8)}"
                }
                card.addView(label(title, 16f, WHITE, true))
                card.addView(label(
                    if (game.source == RecordedGame.SOURCE_LOCAL_SIMULATION) "Local simulation" else "Board recording",
                    10f, ACCENT
                ).apply { setPadding(0, dp(3), 0, 0) })
                card.addView(label(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(game.createdAtMs)), 11f, MUTED).apply {
                    setPadding(0, dp(4), 0, dp(7))
                })
                val status = when (game.recordingStatus) {
                    RecordedGame.STATUS_COMPLETED -> "${game.result} • ${game.terminationReason}"
                    RecordedGame.STATUS_RECORDING -> "Recording belum selesai"
                    else -> "Rekaman terputus • ${game.terminationReason.ifBlank { "belum difinalisasi" }}"
                }
                card.addView(label("${(game.moveCount + 1) / 2} moves (${game.moveCount} ply)  •  ${formatDuration(game.durationMs)}  •  $status", 12f, if (game.recordingStatus == RecordedGame.STATUS_COMPLETED) ACCENT else MUTED))
                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(10), 0, 0)
                }
                actions.addView(actionButton("Open Review", ACCENT) {
                    selectedGame = game
                    positionIndex = 0
                    showReview(game)
                }, LinearLayout.LayoutParams(0, dp(42), 1f))
                actions.addView(actionButton("Delete", Color.rgb(154, 69, 73)) {
                    confirmDelete(game)
                }, LinearLayout.LayoutParams(dp(92), dp(42)).apply { leftMargin = dp(8) })
                card.addView(actions)
                root.addView(card, verticalParams(10))
            }
        }
        root.addView(actionButton("Kembali ke ChessPilot", Color.rgb(55, 69, 83)) { finish() }, verticalParams(16))
        setContentView(wrap(root))
    }

    private fun showReview(game: RecordedGame) {
        stopAutoplay()
        selectedGame = game
        positionIndex = positionIndex.coerceIn(0, game.moves.size)
        analysisGeneration++
        val root = pageRoot()
        root.addView(header("Game Review", "${if (game.source == RecordedGame.SOURCE_LOCAL_SIMULATION) "Local simulation" else "Board recording"}  •  ${game.result}  •  ${game.moveCount} ply  •  ${game.terminationReason.ifBlank { "Recording" }}"))
        root.addView(gameHeaderCard(game), verticalParams(10))
        root.addView(gameSummaryCard(game), verticalParams(8))
        root.addView(actionButton("← Semua game", Color.rgb(55, 69, 83)) { selectedGame = null; showGameList() }, verticalParams(10))

        boardView = ChessBoardView(this).apply {
            setPosition(positionAt(game, positionIndex))
            contentDescription = "Papan replay game"
        }
        root.addView(boardView, LinearLayout.LayoutParams(-1, dp(330)).apply {
            topMargin = dp(12)
            bottomMargin = dp(10)
        })
        moveIndicator = label("", 13f, ACCENT, true)
        moveIndicator.gravity = Gravity.CENTER
        root.addView(moveIndicator)
        moveLabel = label("", 15f, WHITE, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, dp(10))
        }
        root.addView(moveLabel)

        val navigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        navigation.addView(actionButton("|◀", Color.rgb(45, 59, 73)) { setPosition(0) }, weightParams())
        navigation.addView(actionButton("◀", Color.rgb(45, 59, 73)) { setPosition(positionIndex - 1) }, weightParams())
        autoplayButton = actionButton("▶ Play", ACCENT) { toggleAutoplay() }
        navigation.addView(autoplayButton, weightParams(1.2f))
        navigation.addView(actionButton("▶", Color.rgb(45, 59, 73)) { setPosition(positionIndex + 1) }, weightParams())
        navigation.addView(actionButton("▶|", Color.rgb(45, 59, 73)) { setPosition(game.moves.size) }, weightParams())
        root.addView(navigation, verticalParams(8))

        val speedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        speedRow.addView(label("Playback speed", 12f, MUTED), LinearLayout.LayoutParams(0, dp(42), 1f))
        val speed = Spinner(this).apply {
            adapter = ArrayAdapter(this@ReviewGameActivity, android.R.layout.simple_spinner_dropdown_item, listOf("0.5×", "1×", "1.5×", "2×"))
            setSelection(1, false)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    playbackDelayMs = listOf(1800L, 900L, 600L, 350L).getOrElse(position) { 900L }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
        speedRow.addView(speed, LinearLayout.LayoutParams(dp(110), dp(44)))
        root.addView(speedRow)

        root.addView(infoCard("Position information", ""), verticalParams(8))
        fenText = label("", 10f, MUTED).apply {
            setTextIsSelectable(true)
            setPadding(dp(11), dp(9), dp(11), dp(9))
            background = rounded(CARD, dp(10))
        }
        root.addView(fenText)
        val positionActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        positionActions.addView(actionButton("Analyze position", Color.rgb(39, 105, 132)) { analyzeCurrentPosition() }, weightParams())
        positionActions.addView(actionButton("Analyze move", Color.rgb(39, 105, 132)) { analyzeCurrentMove() }, weightParams())
        root.addView(positionActions, verticalParams(8))
        analysisText = label("Stockfish analysis belum dijalankan.", 12f, MUTED).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = rounded(CARD, dp(12))
        }
        root.addView(analysisText, verticalParams(6))
        fullAnalysisButton = actionButton("Analyze Full Game", ACCENT) { toggleFullGameAnalysis() }
        root.addView(fullAnalysisButton, verticalParams(8))

        root.addView(label("GAME MOVES", 11f, MUTED, true).apply { setPadding(dp(3), dp(18), 0, dp(8)) })
        val history = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = rounded(CARD, dp(14))
        }
        moveHistoryButtons.clear()
        if (game.moves.isEmpty()) history.addView(label("Belum ada langkah yang tercatat.", 12f, MUTED))
        game.moves.chunked(2).forEachIndexed { turnIndex, turnMoves ->
            val turnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            turnRow.addView(label("${turnIndex + 1}.", 11f, MUTED, true).apply {
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(32), dp(44)))
            turnMoves.forEachIndexed { sideIndex, move ->
                val moveIndex = turnIndex * 2 + sideIndex
                val quality = qualityOf(move)
                val qualityText = quality?.name?.replace('_', ' ') ?: "PENDING"
                val openingTag = when {
                    move.opening?.wasDeviation == true -> "DEVIATION"
                    move.opening?.isBookMove == true -> "BOOK"
                    else -> ""
                }
                val buttonText = "${move.san}\n$qualityText${if (openingTag.isBlank()) "" else " • $openingTag"}"
                val button = actionButton(buttonText, moveQualityColor(quality)) {
                    setPosition(moveIndex + 1)
                }.apply {
                    textSize = 11f
                    isAllCaps = false
                    setPadding(dp(4), dp(3), dp(4), dp(3))
                    minHeight = dp(46)
                    maxLines = 2
                    gravity = Gravity.CENTER
                }
                moveHistoryButtons += button
                turnRow.addView(button, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                    marginStart = dp(3)
                    marginEnd = dp(3)
                })
            }
            if (turnMoves.size == 1) turnRow.addView(View(this), LinearLayout.LayoutParams(0, dp(46), 1f))
            history.addView(turnRow)
        }
        root.addView(history)
        root.addView(label("WHITE REVIEW", 11f, MUTED, true).apply { setPadding(dp(3), dp(18), 0, dp(8)) })
        root.addView(reviewSideCard(game, "White"))
        root.addView(label("BLACK REVIEW", 11f, MUTED, true).apply { setPadding(dp(3), dp(18), 0, dp(8)) })
        root.addView(reviewSideCard(game, "Black"))
        root.addView(actionButton("Export PGN", Color.rgb(55, 69, 83)) { exportPgn(game) }, verticalParams(10))
        updatePositionUi()
        updateFullAnalysisButton(game)
        setContentView(wrap(root))
    }

    private fun gameHeaderCard(game: RecordedGame): View {
        val opening = game.opening
        val actualOpening = opening?.actualOpeningName?.takeIf(String::isNotBlank) ?: "Unknown Opening"
        val profile = game.humanModeElo
            ?: game.moves.firstNotNullOfOrNull { it.analysis?.humanMode }
            ?: "Not recorded"
        val bookMoves = game.moves.count { it.opening?.isBookMove == true }
        val firstDeviation = game.moves.firstOrNull { it.opening?.wasDeviation == true }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(CARD, dp(14))
        }
        card.addView(label("${game.whitePlayer.ifBlank { "White" }}  vs  ${game.blackPlayer.ifBlank { "Black" }}", 16f, WHITE, true))
        card.addView(label("Result ${game.result}  •  ${game.moveCount} ply  •  ${formatDuration(game.durationMs)}", 11f, MUTED).apply { setPadding(0, dp(4), 0, dp(8)) })
        val selectedOpening = opening?.selectedOpeningName?.takeIf(String::isNotBlank)
            ?: opening?.selectedOpeningId?.let { "Opening ID $it" }
            ?: "No manual opening selected"
        card.addView(label("Selected opening: $selectedOpening", 12f, MUTED, true))
        card.addView(label("Actual opening played: $actualOpening", 13f, WHITE, true).apply { setPadding(0, dp(3), 0, 0) })
        card.addView(label("ECO: ${opening?.eco ?: "—"}  •  Variation: ${opening?.variation ?: "—"}", 11f, MUTED).apply { setPadding(0, dp(3), 0, 0) })
        card.addView(label("Human Mode: $profile", 11f, ACCENT).apply { setPadding(0, dp(7), 0, 0) })
        card.addView(label("Book moves: $bookMoves  •  First deviation: ${firstDeviation?.let { "${it.ply}. ${it.san}" } ?: "None"}", 10f, MUTED).apply { setPadding(0, dp(5), 0, 0) })
        opening?.openingPolicy?.let { policy ->
            card.addView(label("Opening policy: $policy  •  Selection: ${opening.selectionMode ?: "—"}", 10f, MUTED).apply { setPadding(0, dp(4), 0, 0) })
        }
        if (opening?.manuallyCancelled == true) {
            card.addView(label("Repertoire dibatalkan manual • identifikasi historis opening tetap dipertahankan", 10f, Color.rgb(225, 176, 104)).apply { setPadding(0, dp(5), 0, 0) })
        } else if (opening != null) {
            card.addView(label("Opening state: ${opening.state}", 10f, MUTED).apply { setPadding(0, dp(3), 0, 0) })
        }
        return card
    }

    private fun gameSummaryCard(game: RecordedGame): View {
        val white = game.moves.filter { it.side == "White" }
        val black = game.moves.filter { it.side == "Black" }
        val whiteAccuracy = AccuracyCalculator.aggregate(white.map { it.analysis?.accuracyContribution })
        val blackAccuracy = AccuracyCalculator.aggregate(black.map { it.analysis?.accuracyContribution })
        val brilliant = game.moves.count { qualityOf(it) == ReviewMoveLabel.BRILLIANT }
        val mistakes = game.moves.count { qualityOf(it) == ReviewMoveLabel.MISTAKE }
        val blunders = game.moves.count { qualityOf(it) == ReviewMoveLabel.BLUNDER }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(CARD, dp(14))
        }
        card.addView(label("GAME SUMMARY", 11f, MUTED, true))
        card.addView(label("White Accuracy  ${formatAccuracy(whiteAccuracy)}${accuracyCoverage(white)}     Black Accuracy  ${formatAccuracy(blackAccuracy)}${accuracyCoverage(black)}", 13f, WHITE, true).apply { setPadding(0, dp(8), 0, dp(5)) })
        card.addView(label("Total moves: ${game.moveCount}  •  Brilliant: $brilliant  •  Mistakes: $mistakes  •  Blunders: $blunders", 11f, MUTED))
        return card
    }

    private fun reviewSideCard(game: RecordedGame, side: String): View {
        val moves = game.moves.filter { it.side == side }
        val accuracy = AccuracyCalculator.aggregate(moves.map { it.analysis?.accuracyContribution })
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(CARD, dp(14))
        }
        card.addView(label("$side Accuracy  ${formatAccuracy(accuracy)}${accuracyCoverage(moves)}  •  ${moves.size} moves", 14f, WHITE, true))
        val labels = listOf(
            ReviewMoveLabel.BRILLIANT, ReviewMoveLabel.BEST_MOVE, ReviewMoveLabel.EXCELLENT,
            ReviewMoveLabel.GOOD, ReviewMoveLabel.BOOK, ReviewMoveLabel.INACCURACY,
            ReviewMoveLabel.MISTAKE, ReviewMoveLabel.BLUNDER
        )
        labels.forEach { quality ->
            val count = moves.count { qualityOf(it) == quality }
            card.addView(label("${quality.name.replace('_', ' ')}  •  $count", 11f, if (quality in setOf(ReviewMoveLabel.BLUNDER, ReviewMoveLabel.MISTAKE)) Color.rgb(226, 140, 132) else MUTED).apply {
                setPadding(0, dp(4), 0, 0)
            })
        }
        val missedWin = moves.count { it.analysis?.missedWin == true }
        val missedMate = moves.count { it.analysis?.missedMate == true }
        card.addView(label("Missed Win: $missedWin  •  Missed Mate: $missedMate", 11f, MUTED).apply { setPadding(0, dp(7), 0, 0) })
        val problemMoves = moves.filter { qualityOf(it) in setOf(ReviewMoveLabel.INACCURACY, ReviewMoveLabel.MISTAKE, ReviewMoveLabel.BLUNDER) || it.analysis?.missedWin == true || it.analysis?.missedMate == true }
        if (problemMoves.isNotEmpty()) {
            card.addView(label("Moves to review: ${problemMoves.joinToString { "${it.ply}. ${it.san}" }}", 10f, Color.rgb(226, 164, 130)).apply { setPadding(0, dp(7), 0, 0) })
        }
        val bestMoves = moves.filter { qualityOf(it) in setOf(ReviewMoveLabel.BRILLIANT, ReviewMoveLabel.BEST_MOVE) }
        if (bestMoves.isNotEmpty()) {
            card.addView(label("Highlights: ${bestMoves.joinToString { "${it.ply}. ${it.san}" }}", 10f, ACCENT).apply { setPadding(0, dp(5), 0, 0) })
        }
        if (moves.none { it.analysis?.accuracyContribution != null || it.analysis?.reviewLabel != null || it.analysis?.moveQuality != null }) {
            card.addView(label("Analisis langkah belum tersedia. Jalankan analisis per langkah untuk mengisi statistik.", 10f, MUTED).apply { setPadding(0, dp(8), 0, 0) })
        }
        return card
    }

    private fun qualityOf(move: RecordedMove): ReviewMoveLabel? {
        val raw = move.analysis?.reviewLabel ?: move.analysis?.moveQuality ?: return null
        return when (raw.uppercase()) {
            "BEST" -> ReviewMoveLabel.BEST_MOVE
            "BEST_MOVE" -> ReviewMoveLabel.BEST_MOVE
            "EXCELLENT" -> ReviewMoveLabel.EXCELLENT
            "GOOD" -> ReviewMoveLabel.GOOD
            "BOOK" -> ReviewMoveLabel.BOOK
            "INACCURACY" -> ReviewMoveLabel.INACCURACY
            "MISTAKE" -> ReviewMoveLabel.MISTAKE
            "BLUNDER" -> ReviewMoveLabel.BLUNDER
            "BRILLIANT" -> ReviewMoveLabel.BRILLIANT
            else -> null
        }
    }

    private fun formatAccuracy(value: Double?): String = value?.let { "%.1f%%".format(Locale.US, it) } ?: "Pending"

    private fun accuracyCoverage(moves: List<RecordedMove>): String {
        val analyzed = moves.count { it.analysis?.accuracyContribution != null }
        return if (analyzed in 1 until moves.size) " • partial $analyzed/${moves.size}" else ""
    }

    private fun moveQualityColor(quality: ReviewMoveLabel?): Int = when (quality) {
        ReviewMoveLabel.BRILLIANT -> Color.rgb(35, 105, 91)
        ReviewMoveLabel.BEST_MOVE, ReviewMoveLabel.EXCELLENT -> Color.rgb(43, 91, 111)
        ReviewMoveLabel.GOOD, ReviewMoveLabel.BOOK -> Color.rgb(49, 75, 91)
        ReviewMoveLabel.INACCURACY -> Color.rgb(112, 91, 48)
        ReviewMoveLabel.MISTAKE -> Color.rgb(125, 75, 43)
        ReviewMoveLabel.BLUNDER -> Color.rgb(125, 55, 59)
        else -> Color.rgb(45, 59, 73)
    }

    private fun updateMoveHistorySelection() {
        moveHistoryButtons.forEachIndexed { index, button ->
            val move = selectedGame?.moves?.getOrNull(index) ?: return@forEachIndexed
            val selected = positionIndex == index + 1
            val base = moveQualityColor(qualityOf(move))
            button.background = rounded(
                if (selected) Color.rgb(65, 112, 132) else base,
                dp(9)
            ).also { drawable ->
                drawable.setStroke(dp(if (selected) 2 else 0), if (selected) Color.rgb(151, 204, 215) else base)
            }
            button.alpha = if (selected) 1f else 0.88f
            if (button.isSelected != selected) {
                button.isSelected = selected
                button.animate().scaleX(if (selected) 1.015f else 1f)
                    .scaleY(if (selected) 1.015f else 1f).setDuration(140L).start()
            }
        }
    }

    private fun updatePositionUi() {
        val game = selectedGame ?: return
        val fen = positionAt(game, positionIndex)
        boardView.setPosition(fen)
        moveIndicator.text = "${positionIndex} / ${game.moves.size} ply"
        val move = game.moves.getOrNull(positionIndex - 1)
        val openingMove = move?.opening
        val openingTag = when {
            openingMove?.wasDeviation == true -> " • OPENING DEVIATION"
            openingMove?.isBookMove == true -> " • BOOK MOVE"
            else -> ""
        }
        moveLabel.text = if (move == null) "Initial position" else "${(positionIndex + 1) / 2}${if (move.side == "White") "." else "..."} ${move.san}  •  ${move.side}$openingTag"
        val turn = fen.split(' ').getOrNull(1)?.let { if (it == "w") "White" else "Black" } ?: "Unknown"
        val moveMetadata = game.moves.getOrNull(positionIndex - 1)?.analysis
        fenText.text = buildString {
            append("Side to move: $turn\nFEN: $fen\nResult: ${game.result}  •  ${game.recordingStatus}")
            openingMove?.let {
                append("\nOpening: ${it.openingName ?: "—"}  •  Variation: ${it.variationName ?: "—"}")
                append("\nBook move: ${it.isBookMove}  •  Deviation: ${it.wasDeviation}")
            }
            moveMetadata?.let {
                append("\nPhase: ${it.phase ?: "—"}  •  Complexity: ${it.complexity ?: "—"}")
                append("\nEngine: ${it.engineScore ?: "—"}  •  Depth: ${it.searchDepth ?: "—"}")
                append("\nSearch: ${it.budgetConsumedMs ?: 0}ms / ${it.budgetAllocatedMs ?: 0}ms  •  Profile: ${it.humanMode ?: "—"}")
            }
        }
        autoplayButton.text = if (autoplay) "Ⅱ Pause" else "▶ Play"
        updateMoveHistorySelection()
        updateFullAnalysisButton(game)
    }

    private fun setPosition(index: Int) {
        val game = selectedGame ?: return
        positionIndex = index.coerceIn(0, game.moves.size)
        if (fullAnalysisRunning) {
            fullAnalysisRunning = false
            if (::fullAnalysisButton.isInitialized) fullAnalysisButton.text = "Resume Full Analysis"
            if (::analysisText.isInitialized) analysisText.text = "Full-game analysis paused. Completed move results have been saved."
        }
        analysisGeneration++
        engine.stop()
        updatePositionUi()
    }

    private fun toggleAutoplay() {
        if (autoplay) stopAutoplay() else {
            autoplay = true
            updatePositionUi()
            scheduleNextMove()
        }
    }

    private fun scheduleNextMove() {
        autoplayTask?.let(handler::removeCallbacks)
        val task = Runnable {
            val game = selectedGame ?: return@Runnable
            if (!autoplay) return@Runnable
            if (positionIndex >= game.moves.size) {
                stopAutoplay()
                return@Runnable
            }
            setPosition(positionIndex + 1)
            scheduleNextMove()
        }
        autoplayTask = task
        handler.postDelayed(task, playbackDelayMs)
    }

    private fun stopAutoplay() {
        autoplay = false
        autoplayTask?.let(handler::removeCallbacks)
        autoplayTask = null
        if (::autoplayButton.isInitialized) autoplayButton.text = "▶ Play"
    }

    private fun updateFullAnalysisButton(game: RecordedGame) {
        if (!::fullAnalysisButton.isInitialized) return
        val remaining = game.moves.count { it.analysis?.accuracyContribution == null || it.analysis?.reviewLabel == null }
        fullAnalysisButton.text = when {
            fullAnalysisRunning -> "Cancel Full Analysis"
            remaining == 0 && game.moves.isNotEmpty() -> "Re-analyze Full Game"
            remaining > 0 && remaining < game.moves.size -> "Resume Full Analysis • $remaining moves left"
            else -> "Analyze Full Game"
        }
    }

    private fun toggleFullGameAnalysis() {
        if (fullAnalysisRunning) {
            fullAnalysisRunning = false
            analysisGeneration++
            engine.stop()
            fullAnalysisButton.text = "Resume Full Analysis"
            analysisText.text = "Analysis cancelled. Completed move results are already saved."
            return
        }
        val game = selectedGame ?: return
        if (game.moves.isEmpty()) {
            analysisText.text = "Tidak ada langkah untuk dianalisis."
            return
        }
        if (!openingCatalogReady) {
            analysisText.text = "Opening catalog masih disiapkan. Coba lagi sebentar."
            return
        }
        startFullGameAnalysis(game)
    }

    /** Sequential, single-engine analysis. Each completed move is persisted before the next position. */
    private fun startFullGameAnalysis(game: RecordedGame) {
        val allAnalyzed = game.moves.all { it.analysis?.accuracyContribution != null && it.analysis?.reviewLabel != null }
        val firstMissing = if (allAnalyzed) 0 else game.moves.indexOfFirst {
            it.analysis?.accuracyContribution == null || it.analysis?.reviewLabel == null
        }
        if (firstMissing < 0) {
            analysisText.text = "Tidak ada langkah yang dapat dianalisis."
            return
        }
        val request = ++analysisGeneration
        fullAnalysisRunning = true
        updateFullAnalysisButton(game)
        var positionIndexToAnalyze = firstMissing
        var previousAnalysis: EngineAnalysis? = null
        val totalPositions = game.moves.size + 1

        fun analyzeNextPosition() {
            if (!fullAnalysisRunning || request != analysisGeneration || isFinishing || isDestroyed) return
            if (positionIndexToAnalyze > game.moves.size) {
                fullAnalysisRunning = false
                storageExecutor.execute {
                    val refreshed = runCatching { store.load().firstOrNull { it.id == game.id } }.getOrNull()
                    runOnUiThread {
                        if (request != analysisGeneration || isFinishing || isDestroyed) return@runOnUiThread
                        if (refreshed != null) {
                            selectedGame = refreshed
                            showReview(refreshed)
                            analysisText.text = "Full-game analysis complete. White and Black results have been updated."
                        } else {
                            analysisText.text = "Analisis selesai, tetapi arsip terbaru gagal dimuat. Hasil tersimpan secara incremental."
                        }
                    }
                }
                return
            }
            val currentIndex = positionIndexToAnalyze
            val fen = positionAt(game, currentIndex)
            analysisText.text = "Analyzing position ${currentIndex + 1}/$totalPositions • move-by-move review…"
            engine.analyzeCandidatesForTime(fen, 1_100L, multiPv = 4) { result ->
                runOnUiThread {
                    if (!fullAnalysisRunning || request != analysisGeneration || isFinishing || isDestroyed) return@runOnUiThread
                    when (result) {
                        is EngineResult.Failure -> {
                            fullAnalysisRunning = false
                            updateFullAnalysisButton(game)
                            analysisText.text = "Full analysis paused at position ${currentIndex + 1}: ${result.reason}. Completed moves are saved."
                        }
                        is EngineResult.Success -> {
                            val currentAnalysis = result.analysis
                            val beforeAnalysis = previousAnalysis
                            if (currentIndex > firstMissing && beforeAnalysis != null) {
                                val move = game.moves[currentIndex - 1]
                                val beforeFen = positionAt(game, currentIndex - 1)
                                val afterFen = fen
                                val mover = if (move.side == "White") Side.WHITE else Side.BLACK
                                val beforeScore = scoreOf(beforeAnalysis)
                                val afterScore = scoreOf(currentAnalysis)
                                val bookMove = runCatching {
                                    move.uci in OpeningMatcher(openingRepository).repertoireMoves(beforeFen, null, cachedOnly = true)
                                }.getOrDefault(false)
                                val review = ReviewAnalyzer().analyze(listOf(ReviewMoveInput(
                                    ply = move.ply,
                                    mover = mover,
                                    playedMoveUci = move.uci,
                                    bestMoveUci = beforeAnalysis.bestMoveUci,
                                    beforeScore = beforeScore,
                                    beforePerspective = beforeAnalysis.scorePerspective,
                                    beforeFen = beforeFen,
                                    afterScore = afterScore,
                                    afterPerspective = currentAnalysis.scorePerspective,
                                    afterFen = afterFen,
                                    bookMove = bookMove,
                                    brilliantValidated = !isElo100Game(game) &&
                                        MaterialSacrificeValidator.isValidated(beforeFen, move.uci, beforeAnalysis, currentAnalysis)
                                ))).results.firstOrNull()
                                if (review != null) {
                                    val metadata = RecordedAnalysisMetadata(
                                        budgetAllocatedMs = 1_100L,
                                        budgetConsumedMs = beforeAnalysis.searchTimeMs,
                                        engineScore = beforeAnalysis.score,
                                        mateDistance = (beforeScore as? EngineScore.Mate)?.distance,
                                        searchDepth = beforeAnalysis.depth,
                                        humanMode = game.humanModeElo ?: "REVIEW_ANALYSIS",
                                        moveQuality = review.label.name,
                                        bestMoveUci = beforeAnalysis.bestMoveUci,
                                        centipawnLoss = review.centipawnLoss,
                                        accuracyContribution = review.accuracy,
                                        missedWin = review.missedWin,
                                        missedMate = review.missedMate,
                                        reviewLabel = review.label.name
                                    )
                                    storageExecutor.execute { store.updateMoveAnalysis(game.id, move.ply, metadata) }
                                }
                            }
                            previousAnalysis = currentAnalysis
                            positionIndexToAnalyze++
                            analyzeNextPosition()
                        }
                    }
                }
            }
        }
        analyzeNextPosition()
    }

    private fun scoreOf(analysis: EngineAnalysis): EngineScore? {
        analysis.scoreDetail?.let { return it }
        val parts = analysis.score?.trim()?.split(Regex("\\s+")) ?: return null
        val value = parts.getOrNull(1)?.toIntOrNull() ?: return null
        return when (parts.firstOrNull()) {
            "cp" -> EngineScore.Centipawn(value)
            "mate" -> EngineScore.Mate(value)
            else -> null
        }
    }

    private fun analyzeCurrentPosition() {
        val fen = selectedGame?.let { positionAt(it, positionIndex) } ?: return
        runAnalysis(fen, null)
    }

    private fun analyzeCurrentMove() {
        val game = selectedGame ?: return
        val move = game.moves.getOrNull(positionIndex - 1)
        if (move == null) {
            analysisText.text = "Pilih posisi setelah satu langkah untuk membandingkan langkah tersebut."
            return
        }
        val beforeFen = if (positionIndex == 1) game.initialFen else game.moves[positionIndex - 2].fenAfter
        runAnalysis(beforeFen, move)
    }

    private fun runAnalysis(fen: String, playedMove: RecordedMove?) {
        val request = ++analysisGeneration
        analysisText.text = "Stockfish sedang menganalisis posisi..."
        engine.analyzeCandidatesForTime(fen, 1800L, multiPv = 3) { result ->
            runOnUiThread {
                if (request != analysisGeneration || isFinishing || isDestroyed) return@runOnUiThread
                analysisText.text = when (result) {
                    is EngineResult.Failure -> "Analysis failed: ${result.reason}"
                    is EngineResult.Success -> {
                        val a = result.analysis
                        val phase = GamePhaseIntelligence().detect(fen)
                        val complexity = PositionComplexityAnalyzer().analyze(
                            fen,
                            ComplexitySignals(
                                multiPvScoresCp = a.candidates.mapNotNull { (it.score as? EngineScore.Centipawn)?.value },
                                multiPvScores = a.candidates.mapNotNull { it.score },
                                searchStable = a.depth != null
                            )
                        )
                        val score = a.scoreDetail ?: a.score?.let { value ->
                            val parts = value.split(' ')
                            val number = parts.getOrNull(1)?.toIntOrNull()
                            when (parts.firstOrNull()) {
                                "cp" -> number?.let { EngineScore.Centipawn(it) }
                                "mate" -> number?.let { EngineScore.Mate(it) }
                                else -> null
                            }
                        }
                        val mate = MateIntelligence().assess(fen, score, a.principalVariationUci, a.searchComplete)
                        if (playedMove != null) {
                            val gameId = selectedGame?.id
                            if (gameId != null) {
                                val metadata = RecordedAnalysisMetadata(
                                    phase = phase?.phase?.label,
                                    complexity = complexity?.category?.name,
                                    budgetAllocatedMs = 1_800L,
                                    budgetConsumedMs = a.searchTimeMs,
                                    engineScore = a.score,
                                    mateDistance = (score as? EngineScore.Mate)?.distance,
                                    searchDepth = a.depth,
                                    humanMode = selectedGame?.humanModeElo ?: "REVIEW_ANALYSIS"
                                )
                                storageExecutor.execute {
                                    store.updateMoveAnalysis(gameId, playedMove.ply, metadata)
                                    val refreshed = store.load().firstOrNull { it.id == gameId }
                                    runOnUiThread {
                                        if (!isFinishing && !isDestroyed && request == analysisGeneration && selectedGame?.id == gameId && refreshed != null) {
                                            selectedGame = refreshed
                                            updatePositionUi()
                                        }
                                    }
                                }
                            }
                        }
                        buildString {
                            append("Evaluation: ${a.score ?: "—"}\n")
                            append("Phase: ${phase?.phase?.label ?: "—"}  •  Complexity: ${complexity?.category ?: "—"}\n")
                            append("Mate: ${mate.status}  •  ${mate.distance?.let { "mate $it" } ?: "—"}\n")
                            append("Best move: ${a.bestMoveUci}\n")
                            if (playedMove != null) {
                                append("Played: ${playedMove.san} (${playedMove.uci})\n")
                                append(if (playedMove.uci.equals(a.bestMoveUci, true)) "Comparison: matches engine's top move" else "Comparison: different from engine's top move")
                            }
                            if (a.principalVariationUci.isNotEmpty()) append("\nPrincipal variation: ${a.principalVariationUci.joinToString(" ")}")
                            if (a.candidates.isNotEmpty()) {
                                append("\nCandidate moves:")
                                a.candidates.sortedBy { it.multipv }.forEach { candidate ->
                                    val candidateScore = when (val typed = candidate.score) {
                                        is EngineScore.Centipawn -> "${typed.value / 100.0}"
                                        is EngineScore.Mate -> "M${typed.distance}"
                                        null -> "${candidate.scoreCentipawns / 100.0}"
                                    }
                                    append("\n${candidate.multipv}. ${candidate.moveUci}  ($candidateScore)")
                                }
                            }
                            append("\nDepth: ${a.depth ?: "—"}")
                        }
                    }
                }
            }
        }
    }

    private fun exportPgn(game: RecordedGame) {
        val date = java.text.SimpleDateFormat("yyyy.MM.dd", Locale.US).format(Date(game.createdAtMs))
        val standardStartFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        val initialFields = game.initialFen.split(' ')
        var fullMoveNumber = initialFields.getOrNull(5)?.toIntOrNull() ?: 1
        val startsWithBlack = initialFields.getOrNull(1) == "b"
        val pgn = buildString {
            append("[Event \"ChessPilot Recorded Game\"]\n")
            append("[Date \"$date\"]\n")
            append("[White \"${escapePgnTag(game.whitePlayer.ifBlank { "White" })}\"]\n")
            append("[Black \"${escapePgnTag(game.blackPlayer.ifBlank { "Black" })}\"]\n")
            append("[Result \"${game.result}\"]\n")
            if (game.initialFen != standardStartFen) {
                append("[SetUp \"1\"]\n")
                append("[FEN \"${game.initialFen}\"]\n")
            }
            append('\n')
            game.moves.forEachIndexed { index, move ->
                if (move.side == "White") append("$fullMoveNumber. ")
                else if (index == 0 && startsWithBlack) append("$fullMoveNumber... ")
                append(move.san).append(' ')
                if (move.side == "Black") fullMoveNumber++
            }
            append(game.result)
        }
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "ChessPilot game ${game.id.take(8)}.pgn")
            putExtra(Intent.EXTRA_TEXT, pgn)
        }, "Export PGN"))
    }


    private fun escapePgnTag(value: String): String = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", " ")
        .replace("\r", " ")

    private fun confirmDelete(game: RecordedGame) {
        AlertDialog.Builder(this)
            .setTitle("Delete recorded game?")
            .setMessage("Game ini akan dihapus permanen dari penyimpanan lokal ChessPilot.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                store.delete(game.id)
                if (selectedGame?.id == game.id) selectedGame = null
                showGameList()
            }
            .show()
    }

    private fun isElo100Game(game: RecordedGame): Boolean {
        val profile = game.humanModeElo ?: game.moves.firstNotNullOfOrNull { it.analysis?.humanMode }
        return profile == HumanEloProfile.ELO_100.label || profile == HumanEloProfile.ELO_100.name
    }

    private fun positionAt(game: RecordedGame, index: Int): String =
        if (index <= 0) game.initialFen else game.moves.getOrNull(index - 1)?.fenAfter ?: game.finalFen

    private fun pageRoot() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(28))
        setBackgroundColor(BACKGROUND)
    }

    private fun wrap(root: View): ScrollView = ScrollView(this).apply {
        setFillViewport(true)
        setBackgroundColor(BACKGROUND)
        addView(root)
    }

    private fun header(title: String, subtitle: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(title, 24f, WHITE, true))
        addView(label(subtitle, 12f, MUTED).apply { setPadding(0, dp(4), 0, 0) })
    }

    private fun infoCard(title: String, description: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(14), dp(14), dp(14))
        background = rounded(CARD, dp(14))
        addView(label(title, 15f, WHITE, true))
        if (description.isNotBlank()) addView(label(description, 12f, MUTED).apply { setPadding(0, dp(6), 0, 0) })
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun actionButton(text: String, color: Int, action: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = 11f
        isAllCaps = false
        setTextColor(WHITE)
        backgroundTintList = android.content.res.ColorStateList.valueOf(color)
        setOnClickListener { action() }
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    private fun verticalParams(top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    private fun weightParams(weight: Float = 1f) = LinearLayout.LayoutParams(0, dp(44), weight).apply { marginEnd = dp(3) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun formatDuration(milliseconds: Long): String {
        val seconds = milliseconds.coerceAtLeast(0L) / 1000L
        return if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_GAME_ID, selectedGame?.id)
        outState.putInt(STATE_POSITION, positionIndex)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        stopAutoplay()
        fullAnalysisRunning = false
        analysisGeneration++
        if (::engine.isInitialized) engine.close()
        storageExecutor.shutdown()
        super.onDestroy()
    }

    private companion object {
        const val STATE_GAME_ID = "review_game_id"
        const val STATE_POSITION = "review_position"
        const val BACKGROUND = 0xFF10151D.toInt()
        const val CARD = 0xFF202A36.toInt()
        const val WHITE = 0xFFF3F6FA.toInt()
        const val MUTED = 0xFF9CA9B8.toInt()
        const val ACCENT = 0xFF168C83.toInt()
    }
}
