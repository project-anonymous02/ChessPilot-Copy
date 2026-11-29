package com.chesspilot.engine

import android.content.Context
import com.chesspilot.chess.ChessRulesResult
import com.chesspilot.chess.ChessRulesValidator
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.move.Move
import java.io.Closeable
import java.util.concurrent.atomic.AtomicLong

data class TimedSolverUpdate(
    val fen: String,
    val remainingTimeMs: Long,
    val completedPlies: Int,
    val lastMoveUci: String?,
    val detail: String,
    val finished: Boolean = false
)

/** Runs a Stockfish-vs-Stockfish line on ChessPilot's local training board only. */
class TimedChessSolver(
    context: Context,
    private val onUpdate: (TimedSolverUpdate) -> Unit
) : Closeable {
    private val engine = StockfishEngine(context)
    private val generation = AtomicLong(0L)

    @Volatile private var active = false
    @Volatile private var paused = false
    @Volatile private var board: Board? = null
    @Volatile private var budget: TimeBudgetManager? = null
    @Volatile private var lastMove: String? = null

    val isPaused: Boolean get() = paused
    fun remainingTimeMs(): Long = budget?.remainingTimeMs() ?: 0L

    fun start(fen: String, totalBudgetMs: Long) {
        stop()
        board = null
        budget = null
        lastMove = null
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
        budget = TimeBudgetManager(totalBudgetMs)
        lastMove = null
        paused = false
        active = true
        val token = generation.incrementAndGet()
        publish(nextBoard.fen, "Sesi dimulai. Stockfish menganalisis kedua sisi.", false)
        analyzeNext(token)
    }

    fun pause() {
        if (!active || paused) return
        paused = true
        budget?.pause()
        generation.incrementAndGet()
        engine.stop()
        publish(board?.fen.orEmpty(), "Dijeda. Waktu sesi dibekukan.", false)
    }

    fun resume() {
        if (!active || !paused) return
        budget?.resume()
        paused = false
        val token = generation.incrementAndGet()
        publish(board?.fen.orEmpty(), "Dilanjutkan.", false)
        analyzeNext(token)
    }

    fun stop() {
        generation.incrementAndGet()
        budget?.pause()
        engine.stop()
        active = false
        paused = false
    }

    private fun analyzeNext(token: Long) {
        if (!active || paused || token != generation.get()) return
        val currentBoard = board ?: return
        val currentBudget = budget ?: return
        val currentFen = currentBoard.fen
        val legalMoves = currentBoard.legalMoves()

        if (legalMoves.isEmpty()) {
            finish(currentFen, if (currentBoard.isMated) "CHECKMATE: posisi akhir skakmat."
                else "STALEMATE: tidak ada langkah legal.")
            return
        }
        if (currentBoard.isDraw) {
            finish(currentFen, "DRAW: posisi memenuhi kondisi remis.")
            return
        }

        val remaining = currentBudget.remainingTimeMs()
        if (remaining <= 0L) {
            finish(currentFen, "Waktu sesi habis. Baris dihentikan.")
            return
        }
        val searchMs = currentBudget.nextSearchBudgetMs(legalMoves.size).coerceAtMost(remaining)
        if (searchMs <= 0L) {
            finish(currentFen, "Waktu sesi habis. Baris dihentikan.")
            return
        }

        publish(
            currentFen,
            "Ply " + (currentBudget.completedPlyCount() + 1) +
                " • anggaran pencarian " + String.format(java.util.Locale.US, "%.1f", searchMs / 1000.0) + "s",
            false
        )

        engine.analyzeForTime(currentFen, searchMs) { result ->
            if (!active || paused || token != generation.get()) return@analyzeForTime
            when (result) {
                is EngineResult.Failure -> finish(currentFen, "Analisis berhenti: " + result.reason)
                is EngineResult.Success -> {
                    if (board !== currentBoard || currentBoard.fen != currentFen) return@analyzeForTime
                    if (currentBudget.remainingTimeMs() <= 0L) {
                        finish(currentFen, "Waktu sesi habis sebelum langkah berikutnya dapat diterapkan.")
                        return@analyzeForTime
                    }
                    val move = result.analysis.bestMoveUci.lowercase()
                    val legalNow = currentBoard.legalMoves().any { it.toString().lowercase() == move }
                    if (!legalNow || move == "(none)") {
                        finish(currentFen, "Engine mengembalikan langkah tidak legal: " + move)
                        return@analyzeForTime
                    }
                    val applied = runCatching {
                        currentBoard.doMove(Move(move, currentBoard.sideToMove), true)
                    }.getOrDefault(false)
                    if (!applied) {
                        finish(currentFen, "Langkah gagal diterapkan ke papan latihan: " + move)
                        return@analyzeForTime
                    }

                    currentBudget.recordCompletedPly()
                    lastMove = move
                    val nextFen = currentBoard.fen
                    when {
                        currentBoard.isMated -> finish(
                            nextFen,
                            "CHECKMATE setelah " + currentBudget.completedPlyCount() + " ply. Langkah: " + move
                        )
                        currentBoard.isDraw -> finish(nextFen, "DRAW terdeteksi setelah langkah " + move + ".")
                        currentBudget.remainingTimeMs() <= 0L -> finish(nextFen, "Waktu sesi habis setelah langkah " + move + ".")
                        else -> {
                            publish(
                                nextFen,
                                "Ply " + currentBudget.completedPlyCount() + ": " + move +
                                    " • depth " + (result.analysis.depth ?: "—") +
                                    " • " + (result.analysis.score ?: "evaluasi tidak tersedia"),
                                false
                            )
                            analyzeNext(token)
                        }
                    }
                }
            }
        }
    }

    private fun finish(fen: String, detail: String) {
        budget?.pause()
        active = false
        paused = false
        publish(fen, detail, true)
    }

    private fun publish(fen: String, detail: String, finished: Boolean) {
        onUpdate(
            TimedSolverUpdate(
                fen = fen,
                remainingTimeMs = budget?.remainingTimeMs() ?: 0L,
                completedPlies = budget?.completedPlyCount() ?: 0,
                lastMoveUci = lastMove,
                detail = detail,
                finished = finished
            )
        )
    }

    override fun close() {
        stop()
        engine.close()
    }
}
