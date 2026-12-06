package com.chesspilot.recording

import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Side
import com.github.bhlangonijr.chesslib.move.Move
import com.github.bhlangonijr.chesslib.move.MoveList
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Records only confirmed position transitions. A transition is accepted only
 * when exactly one legal move from the previous FEN produces the observed FEN.
 */
class GameRecorder(private val store: GameRecordingPersistence) {
    private fun newWorker(name: String): ExecutorService = ThreadPoolExecutor(
        1, 1, 30L, TimeUnit.SECONDS, LinkedBlockingQueue(), { task ->
            Thread(task, name).apply { isDaemon = true }
        }
    ).apply { allowCoreThreadTimeOut(true) }

    // State mutations and chesslib work are serialized separately from archive I/O.
    private val observationExecutor = newWorker("ChessPilot-GameRecorder")
    private val persistenceExecutor = newWorker("ChessPilot-GameRecordingIO")

    /** Runs chesslib validation off-main and calls back only after its queued archive writes finish. */
    fun observePositionAsync(
        fen: String,
        startIfMissing: Boolean,
        callback: (RecordedGame?) -> Unit
    ) {
        observationExecutor.execute {
            val result = runCatching { observePosition(fen, startIfMissing) }.getOrNull()
            persistenceExecutor.execute { callback(result) }
        }
    }

    /** Replays terminal-state checks away from the UI thread. */
    fun observeTerminalCandidateAsync(fen: String, callback: (RecordedGame?) -> Unit) {
        observationExecutor.execute {
            val result = runCatching { observeTerminalCandidate(fen) }.getOrNull()
            persistenceExecutor.execute { callback(result) }
        }
    }

    fun updateLastMoveAnalysisForMoveAsync(
        gameId: String?,
        moveUci: String,
        metadata: RecordedAnalysisMetadata
    ) {
        observationExecutor.execute { updateLastMoveAnalysisForMove(gameId, moveUci, metadata) }
    }

    fun updateLastMoveOpeningMetadataForMoveAsync(
        gameId: String,
        moveUci: String,
        metadata: RecordedOpeningMoveMetadata
    ) {
        observationExecutor.execute { updateLastMoveOpeningMetadataForMove(gameId, moveUci, metadata) }
    }

    fun updateGameMetadataAsync(
        gameId: String,
        humanModeElo: String?,
        opening: RecordedOpeningMetadata?
    ) {
        observationExecutor.execute { updateGameMetadata(gameId, humanModeElo, opening) }
    }
    private val initialLoad = runCatching { store.load() }
    @Volatile private var storageFailure: Throwable? = initialLoad.exceptionOrNull()
    @Volatile private var games: List<RecordedGame> =
        initialLoad.getOrDefault(emptyList()).sortedByDescending { it.createdAtMs }
    fun storageError(): String? = storageFailure?.message
    private var terminalFen = ""
    private var terminalSinceMs = 0L
    private var terminalSamples = 0

    // Immutable list snapshots are published through a volatile reference; UI reads never wait for chesslib or disk I/O.
    fun games(): List<RecordedGame> = games

    @Synchronized
    fun observePosition(fen: String, startIfMissing: Boolean): RecordedGame? {
        if (storageFailure != null) return null
        val normalized = normalizeFen(fen) ?: return null
        val active = games.firstOrNull {
            it.recordingStatus == RecordedGame.STATUS_RECORDING && it.source == RecordedGame.SOURCE_LIVE
        }
        if (active == null) {
            if (!startIfMissing || GameTerminationDetector.inspect(normalized) != null) return null
            val now = System.currentTimeMillis()
            val created = RecordedGame(
                id = UUID.randomUUID().toString(),
                createdAtMs = now,
                updatedAtMs = now,
                initialFen = normalized,
                moves = emptyList()
            )
            games = listOf(created) + games
            persist(created)
            return created
        }

        val previousFen = active.finalFen
        if (normalized == previousFen) return active

        val transition = RecordedMoveResolver.resolve(previousFen, normalized)
        if (transition == null) {
            // The monitor observed a non-adjacent or inconsistent position.
            // Keep the partial record intact and begin a separate recoverable
            // session rather than inventing missing moves.
            val now = System.currentTimeMillis()
            val interrupted = active.copy(
                updatedAtMs = now,
                durationMs = (now - active.createdAtMs).coerceAtLeast(0L),
                terminationReason = "Recording interrupted: position history gap",
                recordingStatus = RecordedGame.STATUS_INTERRUPTED
            )
            val next = RecordedGame(
                id = UUID.randomUUID().toString(),
                createdAtMs = now,
                updatedAtMs = now,
                initialFen = normalized,
                moves = emptyList()
            )
            games = listOf(next, interrupted) + games.filterNot { it.id == active.id }
            persist(next, interrupted)
            return next
        }

        val now = System.currentTimeMillis()
        val move = RecordedMove(
            ply = active.moves.size + 1,
            side = if (previousFen.split(' ').getOrNull(1) == "w") "White" else "Black",
            san = transition.second,
            uci = transition.first,
            fenAfter = normalized,
            timestampMs = now,
            fenBefore = previousFen
        )
        val updated = active.copy(
            updatedAtMs = now,
            moves = active.moves + move,
            durationMs = (now - active.createdAtMs).coerceAtLeast(0L)
        )
        games = games.map { if (it.id == active.id) updated else it }
        persist(updated)
        terminalFen = ""
        terminalSamples = 0
        terminalSinceMs = 0L
        return updated
    }

    /** Requires repeated, stable terminal observations before finalizing. */
    @Synchronized
    fun observeTerminalCandidate(fen: String): RecordedGame? {
        if (storageFailure != null) return null
        val active = games.firstOrNull {
            it.recordingStatus == RecordedGame.STATUS_RECORDING && it.source == RecordedGame.SOURCE_LIVE
        } ?: return null
        val normalized = normalizeFen(fen) ?: return null
        if (normalized != active.finalFen) return null
        val terminal = GameTerminationDetector.inspect(active) ?: run {
            terminalFen = ""
            terminalSamples = 0
            terminalSinceMs = 0L
            return null
        }
        val reason = terminal.reason
        if (reason.isBlank()) {
            terminalFen = ""
            terminalSamples = 0
            terminalSinceMs = 0L
            return null
        }

        val now = System.currentTimeMillis()
        if (terminalFen != normalized) {
            terminalFen = normalized
            terminalSamples = 1
            terminalSinceMs = now
            return null
        }
        terminalSamples++
        if (terminalSamples < 2 || now - terminalSinceMs < 900L) return null

        val completed = active.copy(
            updatedAtMs = now,
            durationMs = (now - active.createdAtMs).coerceAtLeast(0L),
            result = terminal.result,
            terminationReason = reason,
            recordingStatus = RecordedGame.STATUS_COMPLETED
        )
        games = games.map { if (it.id == active.id) completed else it }
        persist(completed)
        terminalFen = ""
        terminalSamples = 0
        terminalSinceMs = 0L
        return completed
    }

    /** Attach Auto Move 3.0 analysis to the latest confirmed live-board move. */
    @Synchronized
    fun updateLastMoveAnalysisForMove(gameId: String?, moveUci: String, metadata: RecordedAnalysisMetadata): Boolean {
        if (storageFailure != null || gameId.isNullOrBlank() || moveUci.isBlank()) return false
        // A terminal candidate may have completed the game before the engine
        // callback arrives. Match the latest live archive by its final UCI move
        // rather than requiring RECORDING status.
        val active = games.firstOrNull { game ->
            game.id == gameId && game.source == RecordedGame.SOURCE_LIVE &&
                game.moves.lastOrNull()?.uci?.equals(moveUci, ignoreCase = true) == true
        } ?: return false
        val lastMove = active.moves.lastOrNull() ?: return false
        val now = System.currentTimeMillis()
        val updated = active.copy(
            updatedAtMs = now,
            moves = active.moves.dropLast(1) + lastMove.copy(analysis = metadata)
        )
        games = games.map { if (it.id == active.id) updated else it }
        persist(updated)
        return storageFailure == null
    }

    /** Attach catalog identity and book/deviation status to the latest confirmed move. */
    @Synchronized
    fun updateLastMoveOpeningMetadataForMove(gameId: String, moveUci: String, metadata: RecordedOpeningMoveMetadata): Boolean {
        if (storageFailure != null || gameId.isBlank() || moveUci.isBlank()) return false
        val target = games.firstOrNull { game ->
            game.id == gameId && game.source == RecordedGame.SOURCE_LIVE &&
                game.moves.lastOrNull()?.uci?.equals(moveUci, ignoreCase = true) == true
        } ?: return false
        val lastMove = target.moves.lastOrNull() ?: return false
        if (lastMove.opening == metadata) return true
        val updated = target.copy(
            updatedAtMs = System.currentTimeMillis(),
            moves = target.moves.dropLast(1) + lastMove.copy(opening = metadata)
        )
        games = games.map { if (it.id == target.id) updated else it }
        persist(updated)
        return storageFailure == null
    }

    @Synchronized
    fun updateGameMetadata(gameId: String, humanModeElo: String?, opening: RecordedOpeningMetadata?): Boolean {
        if (storageFailure != null) return false
        val target = games.firstOrNull { it.id == gameId && it.source == RecordedGame.SOURCE_LIVE } ?: return false
        val updated = target.copy(
            updatedAtMs = System.currentTimeMillis(),
            humanModeElo = humanModeElo,
            opening = opening
        )
        games = games.map { if (it.id == target.id) updated else it }
        persist(updated)
        return storageFailure == null
    }

    fun delete(gameId: String) {
        observationExecutor.execute {
            if (storageFailure != null) return@execute
            val finished = java.util.concurrent.CountDownLatch(1)
            var deleted = false
            persistenceExecutor.execute {
                try {
                    if (storageFailure == null) {
                        store.delete(gameId)
                        deleted = true
                    }
                } catch (error: Throwable) {
                    storageFailure = error
                } finally {
                    finished.countDown()
                }
            }
            try {
                finished.await()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return@execute
            }
            if (deleted) synchronized(this) {
                games = games.filterNot { it.id == gameId }
            }
        }
    }

    private fun normalizeFen(fen: String): String? = runCatching {
        Board().apply { loadFromFen(fen) }.getFen()
    }.getOrNull()

    private fun persist(vararg changedGames: RecordedGame) {
        // Snapshot immutable records while holding the state lock, then release it before any disk operation.
        if (storageFailure != null) return
        val immutableSnapshot = changedGames.toList()
        persistenceExecutor.execute { persistOnWorker(immutableSnapshot) }
    }

    private fun persistOnWorker(changedGames: List<RecordedGame>) {
        // Never write after an unreadable archive was detected at startup.
        if (storageFailure != null) return
        try {
            changedGames.forEach(store::upsert)
        } catch (error: Throwable) {
            storageFailure = error
        }
    }
}


/** Chesslib-backed resolver used to prove that a FEN change is exactly one legal ply. */
object RecordedMoveResolver {
    fun resolve(beforeFen: String, afterFen: String): Pair<String, String>? = runCatching {
        val normalizedAfter = normalize(afterFen) ?: return@runCatching null
        val board = Board().apply { loadFromFen(beforeFen) }
        val matches = board.legalMoves().mapNotNull { move: Move ->
            val candidate = Board().apply { loadFromFen(beforeFen) }
            if (!candidate.doMove(move)) return@mapNotNull null
            if (normalize(candidate.getFen()) != normalizedAfter) return@mapNotNull null
            val san = MoveList(beforeFen).apply { add(move) }.toSanArray().firstOrNull()
                ?: return@mapNotNull null
            move.toString().lowercase() to san
        }
        matches.singleOrNull()
    }.getOrNull()

    private fun normalize(fen: String): String? = runCatching {
        Board().apply { loadFromFen(fen) }.getFen()
    }.getOrNull()
}


data class GameTermination(val reason: String, val result: String)

object GameTerminationDetector {
    fun inspect(fen: String): GameTermination? = runCatching {
        inspectBoard(Board().apply { loadFromFen(fen) })
    }.getOrNull()

    /** Replays the complete move history so repetition can be checked, not guessed from a final FEN. */
    fun inspect(game: RecordedGame): GameTermination? = runCatching {
        val board = Board().apply { loadFromFen(game.initialFen) }
        val positionCounts = mutableMapOf(positionKey(board.getFen()) to 1)
        for (recorded in game.moves) {
            val move = com.github.bhlangonijr.chesslib.move.Move(recorded.uci, board.sideToMove)
            if (!board.doMove(move, true)) return@runCatching null
            val key = positionKey(board.getFen())
            positionCounts[key] = (positionCounts[key] ?: 0) + 1
        }
        val terminal = inspectBoard(board)
        if (positionCounts.values.any { it >= 3 } && (terminal == null || terminal.reason == "Draw")) {
            GameTermination("Draw by threefold repetition", "1/2-1/2")
        } else terminal
    }.getOrNull()

    private fun inspectBoard(board: Board): GameTermination? {
        val legalMoves = board.legalMoves()
        return when {
            board.isMated -> GameTermination(
                "Checkmate",
                if (board.getSideToMove() == Side.BLACK) "1-0" else "0-1"
            )
            board.isStaleMate -> GameTermination("Stalemate", "1/2-1/2")
            legalMoves.isEmpty() -> GameTermination("No legal moves", "1/2-1/2")
            board.isDraw -> GameTermination("Draw", "1/2-1/2")
            else -> null
        }
    }

    private fun positionKey(fen: String): String = fen.trim().split(Regex("\\s+")).take(4).joinToString(" ")
}
