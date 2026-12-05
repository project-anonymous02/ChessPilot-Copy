package com.chesspilot.intelligence

import com.chesspilot.engine.EngineScore
import com.chesspilot.engine.ScorePerspective
import com.github.bhlangonijr.chesslib.Side

/** Converts engine scores to the player who made the move, without mixing score conventions. */
object MoveScoreNormalizer {
    fun toMoverPerspective(
        score: EngineScore?,
        perspective: ScorePerspective,
        fen: String,
        mover: Side
    ): EngineScore? {
        score ?: return null
        val sideToMove = sideToMove(fen) ?: return null
        val sign = when (perspective) {
            ScorePerspective.WHITE -> if (mover == Side.WHITE) 1 else -1
            ScorePerspective.BLACK -> if (mover == Side.BLACK) 1 else -1
            ScorePerspective.SIDE_TO_MOVE -> if (sideToMove == mover) 1 else -1
        }
        return when (score) {
            is EngineScore.Centipawn -> EngineScore.Centipawn(score.value * sign)
            is EngineScore.Mate -> EngineScore.Mate(score.distance * sign)
        }
    }

    fun centipawnLoss(before: EngineScore?, after: EngineScore?): Int? {
        val beforeCp = before as? EngineScore.Centipawn ?: return null
        val afterCp = after as? EngineScore.Centipawn ?: return null
        return (beforeCp.value - afterCp.value).coerceAtLeast(0)
    }

    /** A forced mate for the mover that disappears, or a forced mate against them, is a blunder. */
    fun mateLossQuality(before: EngineScore?, after: EngineScore?): MoveQuality? {
        val beforeMate = before as? EngineScore.Mate
        val afterMate = after as? EngineScore.Mate
        val wasAlreadyMated = beforeMate?.distance?.let { it < 0 } == true
        if (afterMate != null && afterMate.distance < 0 && !wasAlreadyMated) return MoveQuality.BLUNDER
        if (beforeMate != null && beforeMate.distance > 0 &&
            (afterMate == null || afterMate.distance <= 0)
        ) return MoveQuality.BLUNDER
        return null
    }

    fun sideToMove(fen: String): Side? = when (fen.trim().split(Regex("\\s+")).getOrNull(1)) {
        "w" -> Side.WHITE
        "b" -> Side.BLACK
        else -> null
    }
}
