package com.chesspilot.automation.timebudget

/**
 * Configuration for the Auto Move delay budget.
 *
 * The budget covers intentional scheduler waiting only. Stockfish search time
 * and the opponent's thinking time are not charged to this budget.
 */
data class TimeBudgetConfig(
    val totalBudgetMs: Long,
    val openingExpectedMoves: Int = 10,
    val middlegameExpectedMoves: Int = 12,
    val endgameExpectedMoves: Int = 8,
    val maxSingleDelayMs: Long = 30_000L,
    val randomizationFraction: Double = 0.05
) {
    init {
        require(totalBudgetMs >= 0L) { "totalBudgetMs must not be negative." }
        require(openingExpectedMoves > 0) { "openingExpectedMoves must be positive." }
        require(middlegameExpectedMoves > 0) { "middlegameExpectedMoves must be positive." }
        require(endgameExpectedMoves > 0) { "endgameExpectedMoves must be positive." }
        require(maxSingleDelayMs > 0L) { "maxSingleDelayMs must be positive." }
        require(randomizationFraction in 0.0..0.20) {
            "randomizationFraction must be between 0 and 0.20."
        }
    }
}
