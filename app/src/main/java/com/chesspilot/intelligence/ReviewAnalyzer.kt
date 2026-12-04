package com.chesspilot.intelligence

import com.chesspilot.engine.EngineScore
import com.chesspilot.engine.EngineAnalysis
import com.chesspilot.engine.ScorePerspective
import com.github.bhlangonijr.chesslib.Side
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.move.Move
import kotlin.math.exp
import kotlin.math.ln

enum class ReviewMoveLabel {
    BRILLIANT, BEST_MOVE, EXCELLENT, GOOD, BOOK, INACCURACY, MISTAKE, BLUNDER, UNCLASSIFIED
}

data class ReviewMoveInput(
    val ply: Int,
    val mover: Side,
    val playedMoveUci: String,
    val bestMoveUci: String?,
    val beforeScore: EngineScore?,
    val beforePerspective: ScorePerspective,
    val beforeFen: String,
    val afterScore: EngineScore?,
    val afterPerspective: ScorePerspective,
    val afterFen: String,
    val bookMove: Boolean = false,
    val brilliantValidated: Boolean = false
)

data class ReviewMoveResult(
    val ply: Int,
    val mover: Side,
    val label: ReviewMoveLabel,
    val centipawnLoss: Int?,
    val accuracy: Double?,
    val missedWin: Boolean,
    val missedMate: Boolean,
    val bestMoveUci: String?,
    val evidence: String
)

data class ReviewSideSummary(
    val accuracy: Double?,
    val moveCount: Int,
    val counts: Map<ReviewMoveLabel, Int>
)

data class ReviewSummary(
    val white: ReviewSideSummary,
    val black: ReviewSideSummary,
    val results: List<ReviewMoveResult>
)

/** Converts evaluations to expected score, then measures retained expected score per move. */
object AccuracyCalculator {
    fun moveAccuracy(
        mover: Side,
        before: EngineScore?, beforePerspective: ScorePerspective, beforeFen: String,
        after: EngineScore?, afterPerspective: ScorePerspective, afterFen: String
    ): Double? {
        val beforeExpected = expectedForSideToMove(before, beforePerspective, beforeFen, mover) ?: return null
        val afterExpected = expectedForSideToMove(after, afterPerspective, afterFen, mover) ?: return null
        val loss = (beforeExpected - afterExpected).coerceIn(0.0, 1.0)
        return (100.0 * exp(-1.8 * loss)).coerceIn(0.0, 100.0)
    }

    fun aggregate(moveAccuracies: List<Double?>): Double? {
        val valid = moveAccuracies.filterNotNull().filter { it.isFinite() && it in 0.0..100.0 }
        if (valid.isEmpty()) return null
        // Geometric mean penalizes repeated inaccuracies without averaging raw centipawn scores.
        return (exp(valid.map { ln((it / 100.0).coerceAtLeast(0.000001)) }.average()) * 100.0)
            .coerceIn(0.0, 100.0)
    }

    private fun expectedForSideToMove(
        score: EngineScore?, perspective: ScorePerspective, fen: String, mover: Side
    ): Double? {
        score ?: return null
        val sideToMove = fen.trim().split(Regex("\\s+")).getOrNull(1)?.let {
            if (it == "w") Side.WHITE else Side.BLACK
        } ?: return null
        val whiteExpected = when (score) {
            is EngineScore.Centipawn -> {
                val whiteCp = when (perspective) {
                    ScorePerspective.WHITE -> score.value
                    ScorePerspective.BLACK -> -score.value
                    ScorePerspective.SIDE_TO_MOVE -> if (sideToMove == Side.WHITE) score.value else -score.value
                }
                1.0 / (1.0 + exp((-whiteCp / 400.0).coerceIn(-20.0, 20.0)))
            }
            is EngineScore.Mate -> {
                val positiveForWhite = when (perspective) {
                    ScorePerspective.WHITE -> score.distance > 0
                    ScorePerspective.BLACK -> score.distance < 0
                    ScorePerspective.SIDE_TO_MOVE -> if (sideToMove == Side.WHITE) score.distance > 0 else score.distance < 0
                }
                if (positiveForWhite) 1.0 else 0.0
            }
        }
        return if (mover == Side.WHITE) whiteExpected else 1.0 - whiteExpected
    }
}

/** Main categories are mutually exclusive; missed-win/mate are independent opportunity flags. */
class MoveClassifier {
    fun classify(input: ReviewMoveInput): ReviewMoveResult {
        val accuracy = AccuracyCalculator.moveAccuracy(
            input.mover,
            input.beforeScore, input.beforePerspective, input.beforeFen,
            input.afterScore, input.afterPerspective, input.afterFen
        )
        val beforeMover = scoreForMover(input.beforeScore, input.beforePerspective, input.beforeFen, input.mover)
        val afterMover = scoreForMover(input.afterScore, input.afterPerspective, input.afterFen, input.mover)
        val missedMate = beforeMover is EngineScore.Mate && beforeMover.distance > 0 &&
            !(afterMover is EngineScore.Mate && afterMover.distance > 0)
        val beforeExpected = expectedForMover(beforeMover)
        val afterExpected = expectedForMover(afterMover)
        val missedWin = beforeExpected != null && afterExpected != null && beforeExpected >= 0.88 && afterExpected < 0.72
        val cpLoss = when {
            input.beforeScore is EngineScore.Centipawn && input.afterScore is EngineScore.Centipawn -> {
                val beforeCp = moverCentipawns(input.beforeScore, input.beforePerspective, input.beforeFen, input.mover)
                val afterCp = moverCentipawns(input.afterScore, input.afterPerspective, input.afterFen, input.mover)
                (beforeCp - afterCp).coerceAtLeast(0)
            }
            else -> null
        }
        val label = when {
            input.playedMoveUci.isBlank() || accuracy == null -> ReviewMoveLabel.UNCLASSIFIED
            input.bookMove -> ReviewMoveLabel.BOOK
            missedMate -> ReviewMoveLabel.BLUNDER
            missedWin && cpLoss == null -> ReviewMoveLabel.MISTAKE
            input.brilliantValidated -> ReviewMoveLabel.BRILLIANT
            input.playedMoveUci.equals(input.bestMoveUci, true) -> ReviewMoveLabel.BEST_MOVE
            cpLoss == null -> ReviewMoveLabel.UNCLASSIFIED
            cpLoss <= 10 -> ReviewMoveLabel.EXCELLENT
            cpLoss <= 30 -> ReviewMoveLabel.GOOD
            cpLoss <= 80 -> ReviewMoveLabel.INACCURACY
            cpLoss <= 150 -> ReviewMoveLabel.MISTAKE
            else -> ReviewMoveLabel.BLUNDER
        }
        val evidence = buildString {
            append("Expected-score retention: ${accuracy?.let { "%.1f".format(java.util.Locale.US, it) } ?: "unavailable"}%")
            cpLoss?.let { append(" • estimated loss ${it}cp") }
            if (missedWin) append(" • missed winning advantage")
            if (missedMate) append(" • missed forced mate")
        }
        return ReviewMoveResult(input.ply, input.mover, label, cpLoss, accuracy, missedWin, missedMate, input.bestMoveUci, evidence)
    }

    fun summarize(results: List<ReviewMoveResult>): ReviewSummary {
        fun sideSummary(side: Side): ReviewSideSummary {
            val moves = results.filter { it.mover == side }
            return ReviewSideSummary(
                accuracy = AccuracyCalculator.aggregate(moves.map { it.accuracy }),
                moveCount = moves.size,
                counts = ReviewMoveLabel.values().associateWith { label -> moves.count { it.label == label } }
            )
        }
        return ReviewSummary(sideSummary(Side.WHITE), sideSummary(Side.BLACK), results.sortedBy { it.ply })
    }

    private fun scoreForMover(score: EngineScore?, perspective: ScorePerspective, fen: String, mover: Side): EngineScore? {
        score ?: return null
        val sideToMove = fen.trim().split(Regex("\\s+")).getOrNull(1)?.let { if (it == "w") Side.WHITE else Side.BLACK } ?: return null
        val sign = when (perspective) {
            ScorePerspective.SIDE_TO_MOVE -> if (sideToMove == mover) 1 else -1
            ScorePerspective.WHITE -> if (mover == Side.WHITE) 1 else -1
            ScorePerspective.BLACK -> if (mover == Side.BLACK) 1 else -1
        }
        return when (score) {
            is EngineScore.Centipawn -> EngineScore.Centipawn(score.value * sign)
            is EngineScore.Mate -> EngineScore.Mate(score.distance * sign)
        }
    }

    private fun moverCentipawns(score: EngineScore.Centipawn, perspective: ScorePerspective, fen: String, mover: Side): Int =
        (scoreForMover(score, perspective, fen, mover) as EngineScore.Centipawn).value

    private fun expectedForMover(score: EngineScore?): Double? = when (score) {
        is EngineScore.Centipawn -> 1.0 / (1.0 + exp((-score.value / 400.0).coerceIn(-20.0, 20.0)))
        is EngineScore.Mate -> if (score.distance > 0) 1.0 else 0.0
        null -> null
    }
}

/**
 * Conservative Brilliant validator: the best opponent reply must capture a
 * sacrificed minor/major piece, both searches must be deep and complete, and
 * expected-score retention must remain high. A mate score alone is insufficient.
 */
object MaterialSacrificeValidator {
    fun isValidated(
        beforeFen: String,
        playedMoveUci: String,
        beforeAnalysis: EngineAnalysis?,
        afterAnalysis: EngineAnalysis?
    ): Boolean {
        beforeAnalysis ?: return false
        afterAnalysis ?: return false
        if (!beforeAnalysis.searchComplete || !afterAnalysis.searchComplete) return false
        if ((beforeAnalysis.depth ?: 0) < 12 || (afterAnalysis.depth ?: 0) < 12) return false
        if (beforeAnalysis.candidates.none { it.moveUci.equals(playedMoveUci, true) && it.multipv <= 4 }) return false
        if (playedMoveUci.length < 4) return false
        val board = runCatching { Board().apply { loadFromFen(beforeFen) } }.getOrNull() ?: return false
        val mover = board.sideToMove
        if (!runCatching { board.doMove(Move(playedMoveUci, mover), true) }.getOrDefault(false)) return false
        val afterFen = board.getFen()
        val opponentReply = afterAnalysis.principalVariationUci.firstOrNull()?.lowercase() ?: return false
        if (opponentReply.length < 4) return false
        if (opponentReply.substring(2, 4) != playedMoveUci.substring(2, 4)) return false
        val captured = pieceAt(afterFen, opponentReply.substring(2, 4)) ?: return false
        val replyBoard = runCatching { Board().apply { loadFromFen(afterFen) } }.getOrNull() ?: return false
        if (!runCatching { replyBoard.doMove(Move(opponentReply, replyBoard.sideToMove), true) }.getOrDefault(false)) return false
        val belongsToMover = if (mover == Side.WHITE) captured.isUpperCase() else captured.isLowerCase()
        if (!belongsToMover || materialValue(captured) < 3) return false
        val accuracy = AccuracyCalculator.moveAccuracy(
            mover,
            scoreOf(beforeAnalysis), beforeAnalysis.scorePerspective, beforeFen,
            scoreOf(afterAnalysis), afterAnalysis.scorePerspective, afterFen
        ) ?: return false
        return accuracy >= 94.0
    }

    private fun scoreOf(analysis: EngineAnalysis): EngineScore? {
        analysis.scoreDetail?.let { return it }
        val fields = analysis.score?.trim()?.split(Regex("\\s+")) ?: return null
        val value = fields.getOrNull(1)?.toIntOrNull() ?: return null
        return when (fields.firstOrNull()) {
            "cp" -> EngineScore.Centipawn(value)
            "mate" -> EngineScore.Mate(value)
            else -> null
        }
    }

    private fun pieceAt(fen: String, square: String): Char? {
        if (square.length != 2 || square[0] !in 'a'..'h' || square[1] !in '1'..'8') return null
        val rows = fen.substringBefore(' ').split('/')
        val rowIndex = 8 - (square[1] - '0')
        val targetFile = square[0] - 'a'
        val row = rows.getOrNull(rowIndex) ?: return null
        var file = 0
        for (piece in row) {
            if (piece.isDigit()) file += piece.digitToInt()
            else {
                if (file == targetFile) return piece
                file++
            }
        }
        return null
    }

    private fun materialValue(piece: Char): Int = when (piece.lowercaseChar()) {
        'n', 'b' -> 3
        'r' -> 5
        'q' -> 9
        else -> 0
    }
}

/** Independent analysis-domain entry point used by Review UI and tests. */
class ReviewAnalyzer(private val classifier: MoveClassifier = MoveClassifier()) {
    fun analyze(inputs: List<ReviewMoveInput>): ReviewSummary =
        classifier.summarize(inputs.sortedBy { it.ply }.map(classifier::classify))
}
