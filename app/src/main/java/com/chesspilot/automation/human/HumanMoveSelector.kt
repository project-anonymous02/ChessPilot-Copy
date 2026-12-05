package com.chesspilot.automation.human

import com.chesspilot.engine.EngineCandidate
import com.chesspilot.engine.EngineScore
import com.chesspilot.engine.ScorePerspective
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Side
import kotlin.random.Random

/** Explains the measurable difficulty signals used by the behavioral selector. */
data class PositionDifficulty(
    val legalMoveCount: Int,
    val candidateScoreSpreadCp: Int,
    val complexity: Double
)

/**
 * Chooses only legal moves from Stockfish's MultiPV candidates. Profile behavior
 * is position-aware: the acceptable loss window and suboptimal-choice weights
 * expand with branching and candidate-score volatility, most strongly at low Elo.
 */
object HumanMoveSelector {
    private const val MATE_CP = 100_000

    fun select(
        fen: String,
        candidates: List<EngineCandidate>,
        profile: HumanEloProfile,
        random: Random = Random.Default,
        session: HumanModeSessionSnapshot? = null
    ): String? {
        if (candidates.isEmpty()) return null
        if (profile == HumanEloProfile.STOCKFISH) {
            return candidates.minByOrNull { it.multipv }?.moveUci
        }

        val board = runCatching { Board().also { it.loadFromFen(fen) } }.getOrNull() ?: return null
        val legalMoves = runCatching { board.legalMoves().map { it.toString().lowercase() }.toSet() }.getOrNull() ?: return null
        val valid = candidates
            .filter { it.moveUci.lowercase() in legalMoves }
            .distinctBy { it.moveUci.lowercase() }
            .sortedBy { it.multipv }
        if (valid.isEmpty()) return null

        val scored = valid.map { candidate -> candidate to scoreFromSideToMove(candidate, board.sideToMove) }
        val bestScore = scored.maxOf { it.second }
        val difficulty = analyzeDifficulty(legalMoves.size, scored.map { it.second })
        val acceptableLoss = (profile.maxCentipawnLoss * (1.0 - profile.complexitySensitivity + profile.complexitySensitivity * difficulty.complexity))
            .toInt().coerceAtLeast(0)
        val eligible = scored.filter { (candidate, score) ->
            candidate.score !is EngineScore.Mate || score >= bestScore - acceptableLoss || score >= MATE_CP - 1_000
        }.filter { (_, score) -> bestScore - score <= acceptableLoss }
        if (eligible.isEmpty()) return valid.first().moveUci
        if (profile == HumanEloProfile.ELO_3000 && eligible.size == 1) return eligible.first().first.moveUci

        val weights = eligible.map { (candidate, score) ->
            val base = profile.rankWeights.getOrElse(candidate.multipv - 1) { 0 }.coerceAtLeast(0)
            val complexityAdjusted = if (candidate.multipv <= 1) base else {
                (base * (1.0 + profile.complexitySensitivity * (difficulty.complexity - 0.5) * 1.8)
                    .coerceAtLeast(0.2)).toInt().coerceAtLeast(if (base > 0) 1 else 0)
            }
            val loss = (bestScore - score).coerceAtLeast(0)
            // The engine's principal candidate is the only candidate that can be
            // predicted as BEST. A tied MultiPV alternative is still not the engine's
            // selected best move and must not consume the rare BEST budget.
            val predictedQuality = if (candidate.multipv == 1 && loss == 0) {
                com.chesspilot.intelligence.MoveQuality.BEST
            } else {
                qualityForLoss(loss.coerceAtLeast(1))
            }
            val target = session?.takeIf { it.profile == profile }?.targets?.get(predictedQuality)
            val observed = session?.takeIf { it.profile == profile }?.count(predictedQuality) ?: 0
            when {
                target == null -> complexityAdjusted
                // Best moves are deliberately scarce at beginner profiles. A target
                // shortfall must never force the engine's top move; the target is a
                // statistical guide, not a quota. Once the upper band is reached,
                // suppress additional best-move selections where alternatives exist.
                predictedQuality == com.chesspilot.intelligence.MoveQuality.BEST && observed >= target.last ->
                    (complexityAdjusted * 0.15).toInt()
                predictedQuality == com.chesspilot.intelligence.MoveQuality.BEST -> complexityAdjusted
                observed < target.first -> maxOf(complexityAdjusted, 1) * 2
                observed > target.last -> (complexityAdjusted * 0.2).toInt()
                else -> complexityAdjusted
            }
        }
        val total = weights.sum()
        if (total <= 0) return eligible.first().first.moveUci
        var pick = random.nextInt(total)
        eligible.forEachIndexed { index, (candidate, _) ->
            pick -= weights[index]
            if (pick < 0) return candidate.moveUci
        }
        return eligible.first().first.moveUci
    }

    fun analyzeDifficulty(legalMoveCount: Int, candidateScores: List<Int>): PositionDifficulty {
        val spread = if (candidateScores.size < 2) 0 else (candidateScores.maxOrNull()!! - candidateScores.minOrNull()!!).coerceAtLeast(0)
        val branching = ((legalMoveCount - 8).coerceAtLeast(0) / 32.0).coerceIn(0.0, 1.0)
        val volatility = (spread / 700.0).coerceIn(0.0, 1.0)
        return PositionDifficulty(legalMoveCount, spread, (branching * 0.55 + volatility * 0.45).coerceIn(0.0, 1.0))
    }

    private fun qualityForLoss(lossCp: Int): com.chesspilot.intelligence.MoveQuality = when {
        lossCp == 0 -> com.chesspilot.intelligence.MoveQuality.BEST
        lossCp <= 10 -> com.chesspilot.intelligence.MoveQuality.EXCELLENT
        lossCp <= 30 -> com.chesspilot.intelligence.MoveQuality.GOOD
        lossCp <= 80 -> com.chesspilot.intelligence.MoveQuality.INACCURACY
        lossCp <= 150 -> com.chesspilot.intelligence.MoveQuality.MISTAKE
        else -> com.chesspilot.intelligence.MoveQuality.BLUNDER
    }

    private fun scoreFromSideToMove(candidate: EngineCandidate, sideToMove: Side): Int {
        val raw = when (val score = candidate.score) {
            is EngineScore.Centipawn -> score.value
            is EngineScore.Mate -> (MATE_CP - score.distance.coerceAtLeast(0)).let { if (score.distance < 0) -it else it }
            null -> candidate.scoreCentipawns
        }
        val perspectiveSign = when (candidate.scorePerspective) {
            ScorePerspective.SIDE_TO_MOVE -> 1
            ScorePerspective.WHITE -> if (sideToMove == Side.WHITE) 1 else -1
            ScorePerspective.BLACK -> if (sideToMove == Side.BLACK) 1 else -1
        }
        return raw * perspectiveSign
    }
}
