package com.chesspilot.automation.human

import com.chesspilot.engine.EngineCandidate
import com.github.bhlangonijr.chesslib.Board
import kotlin.random.Random

/**
 * Selects a weaker-but-bounded candidate for training.
 * The centipawn window reduces obvious errors; it cannot mathematically guarantee
 * that a move is blunder-free because candidate analysis is finite-depth and MultiPV-limited.
 */
object HumanMoveSelector {
    fun select(
        fen: String,
        candidates: List<EngineCandidate>,
        profile: HumanEloProfile
    ): String? {
        if (profile == HumanEloProfile.STOCKFISH) {
            return candidates.minByOrNull { it.multipv }?.moveUci
        }

        val board = runCatching {
            Board().also { it.loadFromFen(fen) }
        }.getOrNull() ?: return null
        val legalMoves = runCatching {
            board.legalMoves().map { it.toString().lowercase() }.toSet()
        }.getOrNull() ?: return null

        val valid = candidates
            .filter { it.moveUci.lowercase() in legalMoves && it.scoreCentipawns > -100_000 }
            .distinctBy { it.moveUci.lowercase() }
            .sortedBy { it.multipv }
        if (valid.isEmpty()) return null

        val bestScore = valid.maxOf { it.scoreCentipawns }
        val safe = valid.filter { bestScore - it.scoreCentipawns <= profile.maxCentipawnLoss }
        if (safe.size <= 1) return safe.firstOrNull()?.moveUci

        val weights = safe.map { candidate ->
            profile.rankWeights.getOrElse(candidate.multipv - 1) { 0 }.coerceAtLeast(0)
        }
        val totalWeight = weights.sum()
        if (totalWeight <= 0) return safe.first().moveUci

        val random = Random(fen.hashCode() xor profile.ordinal * 0x45D9F3B)
        var pick = random.nextInt(totalWeight)
        safe.forEachIndexed { index, candidate ->
            pick -= weights[index]
            if (pick < 0) return candidate.moveUci
        }
        return safe.first().moveUci
    }
}
