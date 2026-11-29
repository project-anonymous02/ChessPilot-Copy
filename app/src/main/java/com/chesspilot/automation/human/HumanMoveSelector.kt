package com.chesspilot.automation.human

import com.chesspilot.engine.EngineCandidate
import com.github.bhlangonijr.chesslib.Board
import kotlin.random.Random

/**
 * Chooses only legal moves from the current Stockfish MultiPV set.
 * Lower Elo presets deliberately accept larger centipawn losses; stronger
 * presets progressively narrow the acceptable band and move distribution.
 */
object HumanMoveSelector {
    fun select(
        fen: String,
        candidates: List<EngineCandidate>,
        profile: HumanEloProfile,
        random: Random = Random.Default
    ): String? {
        if (profile == HumanEloProfile.STOCKFISH) {
            return candidates.minByOrNull { it.multipv }?.moveUci
        }

        val board = runCatching { Board().also { it.loadFromFen(fen) } }.getOrNull() ?: return null
        val legalMoves = runCatching {
            board.legalMoves().map { it.toString().lowercase() }.toSet()
        }.getOrNull() ?: return null

        val valid = candidates
            .filter { it.moveUci.lowercase() in legalMoves && it.scoreCentipawns > -100_000 }
            .distinctBy { it.moveUci.lowercase() }
            .sortedBy { it.multipv }
        if (valid.isEmpty()) return null

        // MultiPV rank is the engine's ordering. Use the top available rank as
        // the baseline instead of trusting a possibly noisy cp tie at shallow depth.
        val bestScore = valid.first().scoreCentipawns
        val eligible = valid.filter { bestScore - it.scoreCentipawns <= profile.maxCentipawnLoss }
        if (eligible.isEmpty()) return valid.first().moveUci
        if (profile == HumanEloProfile.ELO_3000 || eligible.size == 1) {
            return eligible.first().moveUci
        }

        val weights = eligible.map { candidate ->
            profile.rankWeights.getOrElse(candidate.multipv - 1) { 0 }.coerceAtLeast(0)
        }
        val totalWeight = weights.sum()
        if (totalWeight <= 0) return eligible.first().moveUci

        var pick = random.nextInt(totalWeight)
        eligible.forEachIndexed { index, candidate ->
            pick -= weights[index]
            if (pick < 0) return candidate.moveUci
        }
        return eligible.first().moveUci
    }
}
