package com.chesspilot.automation.human

/** Difficulty presets for local/bot training. These are not calibrated online Elo ratings. */
enum class HumanEloProfile(
    val label: String,
    val maxCentipawnLoss: Int,
    val rankWeights: List<Int>
) {
    ELO_100("100", 80, listOf(10, 25, 30, 35)),
    ELO_1000("1000", 55, listOf(35, 30, 20, 15)),
    ELO_2000("2000", 25, listOf(65, 25, 10, 0)),
    ELO_3000("3000", 8, listOf(85, 10, 5, 0)),
    STOCKFISH("Stockfish", 0, listOf(100, 0, 0, 0));

    companion object {
        fun fromPreference(value: String?): HumanEloProfile =
            values().firstOrNull { it.name == value } ?: ELO_1000
    }
}
