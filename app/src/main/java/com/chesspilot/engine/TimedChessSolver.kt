package com.chesspilot.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.chesspilot.automation.human.HumanEloProfile
import com.chesspilot.automation.human.HumanMoveSelector
import com.chesspilot.chess.ChessRulesResult
import com.chesspilot.chess.ChessRulesValidator
import com.chesspilot.intelligence.AutoMove3Coordinator
import com.chesspilot.intelligence.AutoMove3State
import com.chesspilot.intelligence.LocalSimulationPlaybackManager
import com.chesspilot.intelligence.PlaybackState
import com.chesspilot.intelligence.SearchBudgetLedger
import com.chesspilot.intelligence.ThinkingEventType
import com.chesspilot.recording.GameRecordingStore
import com.chesspilot.recording.LocalSimulationRecorder
import com.chesspilot.recording.RecordedAnalysisMetadata
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.move.Move
import java.io.Closeable
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

data class TimedSolverUpdate(
    val fen: String,
    val remainingTimeMs: Long,
    val completedPlies: Int,
    val lastMoveUci: String?,
    val detail: String,
    val finished: Boolean = false,
    val intelligence: AutoMove3State? = null,
    val allocationMs: Long = 0L,
    val consumedSearchMs: Long = 0L,
    val totalSearchBudgetMs: Long = 0L,
    val profile: HumanEloProfile = HumanEloProfile.STOCKFISH,
    val playback: PlaybackState? = null
)

/** Stockfish-vs-profile local simulation. No moves are submitted to third-party websites. */
class TimedChessSolver(
    context: Context,
    private val onUpdate: (TimedSolverUpdate) -> Unit
) : Closeable {
    private val engine = StockfishEngine(context)
    private val generation = AtomicLong(0L)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val playbackManager = LocalSimulationPlaybackManager()
    private val localRecorder = LocalSimulationRecorder(GameRecordingStore(context))

    @Volatile private var active = false
    @Volatile private var paused = false
    @Volatile private var board: Board? = null
    @Volatile private var ledger: SearchBudgetLedger? = null
    @Volatile private var coordinator: AutoMove3Coordinator? = null
    @Volatile private var profile: HumanEloProfile = HumanEloProfile.STOCKFISH
    @Volatile private var recordingEnabled = false
    @Volatile private var lastMove: String? = null
    @Volatile private var lastFenBeforeMove: String? = null
    @Volatile private var lastAllocationMs = 0L
    @Volatile private var pendingPlaybackRunnable: Runnable? = null
    @Volatile private var pendingPlaybackEventId: String? = null
    @Volatile private var postEventSearchOverrideMs: Long? = null
    @Volatile private var restoredAllocationMs: Long? = null

    val isPaused: Boolean get() = paused
    fun remainingTimeMs(): Long = ledger?.remainingMs() ?: 0L
    fun playbackState(): PlaybackState = playbackManager.snapshot()

    @Synchronized
    fun start(fen: String, totalBudgetMs: Long, humanProfile: HumanEloProfile = HumanEloProfile.STOCKFISH) {
        stop()
        board = null
        ledger = null
        lastMove = null
        lastFenBeforeMove = null
        postEventSearchOverrideMs = null
        restoredAllocationMs = null
        profile = humanProfile
        val validation = ChessRulesValidator.inspect(fen)
        if (validation is ChessRulesResult.Invalid) {
            publish(fen, "FEN tidak valid: " + validation.reason, true)
            return
        }
        val nextBoard = Board()
        try {
            nextBoard.loadFromFen((validation as ChessRulesResult.Valid).snapshot.normalizedFen)
        } catch (error: Exception) {
            publish(fen, "Gagal memuat posisi: " + (error.message ?: "FEN tidak dapat dibaca"), true)
            return
        }
        board = nextBoard
        ledger = SearchBudgetLedger(totalBudgetMs)
        coordinator = AutoMove3Coordinator(UUID.randomUUID().toString(), humanProfile)
        recordingEnabled = localRecorder.start(nextBoard.fen, "Local simulation • ${humanProfile.label}") != null
        lastMove = null
        paused = false
        active = true
        val token = generation.incrementAndGet()
        publish(
            nextBoard.fen,
            "Sesi lokal dimulai • profil ${humanProfile.name} • budget komputasi ${totalBudgetMs / 1000}s" +
                if (recordingEnabled) " • recording aktif" else " • recording tidak tersedia",
            false
        )
        analyzeNext(token)
    }

    @Synchronized
    fun pause() {
        if (!active || paused) return
        paused = true
        generation.incrementAndGet()
        engine.stop()
        currentLedgerChargeInterruptedSearch()
        playbackManager.pause()
        if (pendingPlaybackRunnable != null) {
            pendingPlaybackRunnable?.let(mainHandler::removeCallbacks)
            pendingPlaybackRunnable = null
        }
        publish(board?.fen.orEmpty(), "Dijeda. Budget Stockfish tidak berkurang saat jeda.", false)
    }

    @Synchronized
    fun resume() {
        if (!active || !paused) return
        paused = false
        val token = generation.incrementAndGet()
        val playback = playbackManager.resume()
        if (pendingPlaybackEventId != null && playback.remainingMs > 0L) {
            schedulePlaybackContinuation(token, playback.remainingMs)
        } else {
            pendingPlaybackEventId?.let { coordinator?.completeEvent(it) }
            pendingPlaybackEventId = null
            analyzeNext(token)
        }
        publish(board?.fen.orEmpty(), "Dilanjutkan.", false)
    }

    @Synchronized
    fun stop() {
        if (recordingEnabled) localRecorder.interrupt("Local simulation stopped or activity closed")
        recordingEnabled = false
        generation.incrementAndGet()
        pendingPlaybackRunnable?.let(mainHandler::removeCallbacks)
        pendingPlaybackRunnable = null
        pendingPlaybackEventId = null
        postEventSearchOverrideMs = null
        restoredAllocationMs = null
        playbackManager.cancel()
        engine.stop()
        currentLedgerChargeInterruptedSearch()
        active = false
        paused = false
    }

    @Synchronized
    private fun analyzeNext(token: Long) {
        if (!active || paused || token != generation.get()) return
        val currentBoard = board ?: return
        val currentLedger = ledger ?: return
        val intelligence = coordinator ?: return
        val currentFen = currentBoard.fen
        val legalMoves = currentBoard.legalMoves()
        if (legalMoves.isEmpty()) {
            finish(currentFen, if (currentBoard.isMated) "CHECKMATE: posisi akhir skakmat." else "STALEMATE: tidak ada langkah legal.")
            return
        }
        if (currentBoard.isDraw) {
            finish(currentFen, "DRAW: posisi memenuhi kondisi remis.")
            return
        }
        val remaining = currentLedger.remainingMs()
        if (remaining <= 0L) {
            finish(currentFen, "Budget komputasi Stockfish habis. Baris dihentikan.")
            return
        }
        val shortPostEvent = postEventSearchOverrideMs
        val restored = restoredAllocationMs
        val allocation = if (shortPostEvent == null && restored == null) {
            intelligence.allocate(currentFen, remaining, estimatedRemainingPlies = 60 - currentLedger.completedPlies())
        } else null
        val searchMs = when {
            shortPostEvent != null -> shortPostEvent.coerceAtMost(remaining)
            restored != null -> restored.coerceAtMost(remaining)
            else -> allocation?.allocatedMs?.coerceAtMost(remaining) ?: 0L
        }
        if (searchMs <= 0L) {
            finish(currentFen, "Tidak ada budget analisis yang tersisa.")
            return
        }
        lastAllocationMs = searchMs
        publish(
            currentFen,
            "Ply ${currentLedger.completedPlies() + 1} • ${allocation?.reason ?: "Adaptive search"} • ${searchMs / 1000.0}s",
            false,
            intelligence.currentState(), searchMs
        )
        val searchRequestId = intelligence.beginSearch(currentFen, searchMs)
        val callback: (EngineResult) -> Unit = callback@{ result ->
            synchronized(this@TimedChessSolver) {
                if (!active || paused || token != generation.get()) return@callback

                val analysis = when (result) {
                    is EngineResult.Success -> {
                        currentLedger.recordSearch(result.analysis.searchTimeMs)
                        result.analysis
                    }
                    is EngineResult.Failure -> {
                        if (result.searchTimeMs > 0L) currentLedger.recordInterruptedSearch(result.searchTimeMs)
                        intelligence.latestValidAnalysis(currentFen) ?: run {
                            finish(currentFen, "Analisis gagal dan tidak ada hasil valid sebelumnya: ${result.reason}")
                            return@callback
                        }
                    }
                }
                val usedFallback = result is EngineResult.Failure
                // Consume one-shot overrides only after a result is accepted.
                // If pause/cancellation interrupts the search, resume retries
                // the same short/restored allocation instead of skipping it.
                if (shortPostEvent != null) postEventSearchOverrideMs = null
                else if (restored != null) restoredAllocationMs = null
                if (usedFallback) currentLedger.recordFallbackPly()
                val current = board
                if (current !== currentBoard || currentBoard.fen != currentFen) return@callback

                if (lastMove != null && lastFenBeforeMove != null) {
                    val moveQuality = intelligence.evaluatePlayedMove(
                        beforeFen = lastFenBeforeMove!!,
                        playedMoveUci = lastMove!!,
                        afterAnalysis = analysis,
                        moveIndex = currentLedger.completedPlies()
                    )
                    val moveEventIds = intelligence.events()
                        .filter { it.positionFen == lastFenBeforeMove }
                        .map { it.id }
                    localRecorder.updateLastMoveQuality(moveQuality.quality.name, moveEventIds)
                }
                var state = intelligence.onSearchCompleted(
                    currentFen,
                    analysis,
                    searchComplete = analysis.searchComplete,
                    moveIndex = currentLedger.completedPlies(),
                    requestId = searchRequestId
                )
                if (usedFallback) {
                    intelligence.recordSearchRecovery(currentFen, currentLedger.completedPlies())
                    state = intelligence.currentState()
                }
                // Pause immediately after the move/event has been evaluated,
                // before selecting the next move from this position.
                val specialEvent = state.events.firstOrNull {
                    it.status == com.chesspilot.intelligence.ThinkingEventStatus.DETECTED && (
                        (it.type in setOf(ThinkingEventType.CRITICAL_POSITION, ThinkingEventType.UNEXPECTED_MOVE,
                            ThinkingEventType.FORCED_MATE, ThinkingEventType.TACTICAL_OPPORTUNITY) && it.positionFen == currentFen) ||
                            (it.type == ThinkingEventType.BRILLIANT_MOVE && lastFenBeforeMove != null && it.positionFen == lastFenBeforeMove)
                    )
                }
                if (specialEvent != null) {
                    val pending = intelligence.confirmEventForPlayback(specialEvent.id)
                    if (pending != null) {
                        val playback = playbackManager.begin(
                            pending,
                            currentDelayMs = searchMs,
                            remainingBudgetMs = currentLedger.remainingMs()
                        )
                        if (playback != null) {
                            intelligence.markEventPlaying(pending.id)
                            pendingPlaybackEventId = pending.id
                            if (restoredAllocationMs == null) restoredAllocationMs = searchMs
                            publish(
                                currentFen,
                                "${if (pending.type == ThinkingEventType.BRILLIANT_MOVE) "FOUND_BRILLIANT" else pending.type.name}: event playback ${playback.remainingMs / 1000}s • alokasi ${searchMs}ms disimpan",
                                false,
                                intelligence.currentState(),
                                searchMs,
                                playback
                            )
                            schedulePlaybackContinuation(token, playback.remainingMs)
                            return@callback
                        } else {
                            intelligence.cancelEvent(pending.id)
                        }
                    }
                }
                val selectedMove = if (profile == HumanEloProfile.STOCKFISH) {
                    analysis.bestMoveUci
                } else {
                    HumanMoveSelector.select(currentFen, analysis.candidates, profile) ?: analysis.bestMoveUci
                }
                val move = selectedMove.lowercase()
                val legalNow = currentBoard.legalMoves().any { it.toString().equals(move, true) }
                if (!legalNow || move == "(none)") {
                    finish(currentFen, "Engine mengembalikan langkah tidak legal: $move")
                    return@callback
                }
                val applied = runCatching {
                    currentBoard.doMove(Move(move, currentBoard.sideToMove), true)
                }.getOrDefault(false)
                if (!applied) {
                    finish(currentFen, "Langkah gagal diterapkan ke papan latihan: $move")
                    return@callback
                }

                lastFenBeforeMove = currentFen
                lastMove = move
                val nextFen = currentBoard.fen
                if (recordingEnabled) {
                    recordingEnabled = localRecorder.recordPosition(
                        nextFen,
                        RecordedAnalysisMetadata(
                        phase = state.phase?.phase?.label,
                        complexity = state.complexity?.category?.name,
                        budgetAllocatedMs = searchMs,
                        budgetConsumedMs = if (usedFallback) 0L else analysis.searchTimeMs,
                        engineScore = analysis.score,
                        mateDistance = state.mate?.distance,
                        searchDepth = analysis.depth,
                        humanMode = profile.label,
                        eventIds = state.events.filter { it.positionFen == currentFen }.map { it.id }
                        )
                    )
                }
                val updateDetail = "Ply ${currentLedger.completedPlies()} • $move • depth ${analysis.depth ?: "—"} • ${analysis.score ?: "evaluasi tidak tersedia"}" +
                    (if (usedFallback) " • last valid result" else "") +
                (if (!recordingEnabled) " • recording unavailable" else "")
                when {
                    currentBoard.isMated -> finish(nextFen, "CHECKMATE setelah ${currentLedger.completedPlies()} ply. Langkah: $move")
                    currentBoard.isDraw -> finish(nextFen, "DRAW terdeteksi setelah langkah $move.")
                    currentLedger.remainingMs() <= 0L -> finish(nextFen, "Budget komputasi habis setelah langkah $move.")
                    else -> {
                        publish(nextFen, updateDetail, false, state, searchMs)
                        analyzeNext(token)
                    }
                }
            }
        }
        // MultiPV feeds tactical spread, candidate quality and event detection
        // in every profile, including pure Stockfish-vs-Stockfish sessions.
        engine.analyzeCandidatesForTime(currentFen, searchMs, if (profile == HumanEloProfile.STOCKFISH) 4 else profile.multiPvCount, callback)
    }

    @Synchronized
    private fun schedulePlaybackContinuation(token: Long, delayMs: Long) {
        pendingPlaybackRunnable?.let(mainHandler::removeCallbacks)
        val task = Runnable {
            synchronized(this@TimedChessSolver) {
                pendingPlaybackRunnable = null
                if (!active || paused || token != generation.get()) return@Runnable
                playbackManager.completeIfElapsed()
                pendingPlaybackEventId?.let { coordinator?.completeEvent(it) }
                pendingPlaybackEventId = null
                // The first post-event search is deliberately short; the next
                // search restores the allocation that was active before playback.
                postEventSearchOverrideMs = 1_500L
                publish(board?.fen.orEmpty(), "Event selesai • search singkat 1,5s, lalu alokasi sebelumnya dipulihkan.", false)
                analyzeNext(token)
            }
        }
        pendingPlaybackRunnable = task
        mainHandler.postDelayed(task, delayMs.coerceAtLeast(0L))
    }

    @Synchronized
    private fun finish(fen: String, detail: String) {
        if (recordingEnabled && !localRecorder.completeIfTerminal(fen)) localRecorder.interrupt(detail)
        recordingEnabled = false
        active = false
        paused = false
        pendingPlaybackRunnable?.let(mainHandler::removeCallbacks)
        pendingPlaybackRunnable = null
        pendingPlaybackEventId?.let { coordinator?.completeEvent(it) }
        pendingPlaybackEventId = null
        playbackManager.cancel()
        publish(fen, detail, true)
    }

    private fun currentLedgerChargeInterruptedSearch() {
        val interrupted = engine.consumeInterruptedSearchTimeMs()
        if (interrupted > 0L) ledger?.recordInterruptedSearch(interrupted)
    }

    private fun publish(
        fen: String,
        detail: String,
        finished: Boolean,
        state: AutoMove3State? = coordinator?.currentState(),
        allocationMs: Long = lastAllocationMs,
        playback: PlaybackState? = playbackManager.snapshot()
    ) {
        val currentLedger = ledger
        onUpdate(
            TimedSolverUpdate(
                fen = fen,
                remainingTimeMs = currentLedger?.remainingMs() ?: 0L,
                completedPlies = currentLedger?.completedPlies() ?: 0,
                lastMoveUci = lastMove,
                detail = detail,
                finished = finished,
                intelligence = state,
                allocationMs = allocationMs,
                consumedSearchMs = currentLedger?.consumedMs() ?: 0L,
                totalSearchBudgetMs = currentLedger?.totalMs() ?: 0L,
                profile = profile,
                playback = playback
            )
        )
    }

    override fun close() {
        stop()
        engine.close()
    }
}
