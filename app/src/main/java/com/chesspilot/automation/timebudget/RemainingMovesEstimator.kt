package com.chesspilot.automation.timebudget

data class RemainingMovesEstimate(
    val openingMoves: Int,
    val middlegameMoves: Int,
    val endgameMoves: Int
) {
    val totalMoves: Int
        get() = openingMoves + middlegameMoves + endgameMoves

    fun weightedMoves(): Double =
        openingMoves * GamePhase.OPENING.weight +
            middlegameMoves * GamePhase.MIDDLEGAME.weight +
            endgameMoves * GamePhase.ENDGAME.weight
}

/**
 * Estimates remaining engine actions by phase. Defaults represent a planning
 * horizon, not a prediction that can know when the opponent will resign or
 * when a forced mate will occur. The estimate is rebalanced after every move.
 */
class RemainingMovesEstimator(
    private val config: TimeBudgetConfig
) {
    fun estimate(
        currentPhase: GamePhase,
        completedMovesInCurrentPhase: Int,
        engineActionsPerPly: Int = 1
    ): RemainingMovesEstimate {
        val scale = engineActionsPerPly.coerceIn(1, 2)
        val completed = completedMovesInCurrentPhase.coerceAtLeast(0)

        val opening = when (currentPhase) {
            GamePhase.OPENING ->
                (config.openingExpectedMoves - completed).coerceAtLeast(1) * scale
            else -> 0
        }

        val middle = when (currentPhase) {
            GamePhase.OPENING -> config.middlegameExpectedMoves * scale
            GamePhase.MIDDLEGAME ->
                (config.middlegameExpectedMoves - completed).coerceAtLeast(1) * scale
            GamePhase.ENDGAME -> 0
        }

        val endgame = when (currentPhase) {
            GamePhase.OPENING, GamePhase.MIDDLEGAME ->
                config.endgameExpectedMoves * scale
            GamePhase.ENDGAME ->
                (config.endgameExpectedMoves - completed).coerceAtLeast(1) * scale
        }

        return RemainingMovesEstimate(
            openingMoves = opening,
            middlegameMoves = middle,
            endgameMoves = endgame
        )
    }
}
