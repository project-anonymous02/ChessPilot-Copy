package com.chesspilot.automation.human

/** Behavioral presets. They approximate the requested move-quality distributions, not rated Elo. */
enum class HumanEloProfile(
    val label: String,
    val maxCentipawnLoss: Int,
    val rankWeights: List<Int>,
    val searchTimeMultiplier: Double,
    val multiPvCount: Int,
    val complexitySensitivity: Double
) {
    // Wide candidate pool and permissive loss window: frequent inaccuracies, mistakes and blunders.
    ELO_100("100 • pemula", 1_200, listOf(6, 14, 14, 12, 10, 8, 7, 6, 5, 4, 3, 3, 2, 2, 2, 2), 0.72, 16, 0.75),
    // Mostly good/excellent choices, with occasional inaccuracy and fewer serious errors.
    ELO_1000("1000 • dasar-menengah", 220, listOf(12, 18, 16, 13, 10, 8, 6, 5, 4, 3, 2, 1, 1, 1, 0, 0), 0.88, 12, 0.48),
    // Rare mistakes; choices concentrate around excellent and inaccuracy quality bands.
    ELO_2000("2000 • kuat", 120, listOf(16, 18, 16, 14, 10, 8, 6, 4, 3, 2, 1, 1, 1, 0, 0, 0), 1.02, 10, 0.28),
    // Blunders are strongly suppressed; favor best, excellent and good alternatives.
    ELO_3000("3000 • sangat kuat", 70, listOf(22, 20, 17, 13, 10, 7, 4, 3, 2, 1, 1, 0, 0, 0, 0, 0), 1.12, 10, 0.12),
    STOCKFISH("Stockfish • native", 0, listOf(100), 1.0, 1, 0.0);

    companion object {
        fun fromPreference(value: String?): HumanEloProfile =
            values().firstOrNull { it.name == value } ?: ELO_1000
    }
}
