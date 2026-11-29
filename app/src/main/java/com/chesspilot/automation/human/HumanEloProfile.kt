package com.chesspilot.automation.human

/**
 * Training-strength presets, not calibrated tournament Elo ratings.
 * Candidate quality is bounded by Stockfish MultiPV and the current search budget.
 */
enum class HumanEloProfile(
    val label: String,
    val maxCentipawnLoss: Int,
    val rankWeights: List<Int>,
    val searchTimeMultiplier: Double,
    val multiPvCount: Int
) {
    // Frequently chooses inferior engine candidates when available. The wide
    // window deliberately permits substantial inaccuracies, but never invents
    // an illegal move or selects a candidate outside the searched MultiPV set.
    ELO_100("100 • banyak blunder", 900, listOf(3, 3, 4, 5, 6, 7, 7, 7, 7, 7, 7, 7, 7, 7, 7, 9), 0.78, 16),

    // Usually plays one of the top choices; occasional inaccuracies are allowed.
    ELO_1000("1000 • sedikit blunder", 250, listOf(75, 15, 5, 3, 1, 1, 0, 0), 0.90, 8),

    // No intentional blunders: only near-best moves within a narrow evaluation band.
    ELO_2000("2000 • akurat", 25, listOf(90, 10), 1.05, 2),

    // Very strong mode: always takes the top-ranked legal candidate.
    ELO_3000("3000 • sangat akurat", 0, listOf(100, 0, 0, 0, 0, 0, 0, 0), 1.18, 1),

    // The caller bypasses HumanMoveSelector and uses Stockfish's native bestmove.
    STOCKFISH("Stockfish • native", 0, listOf(100, 0, 0, 0, 0, 0, 0, 0), 1.0, 1);

    companion object {
        fun fromPreference(value: String?): HumanEloProfile =
            values().firstOrNull { it.name == value } ?: ELO_1000
    }
}
