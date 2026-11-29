package com.chesspilot.automation.timebudget

data class DelayDecision(
    val delayMs: Long,
    val phase: GamePhase,
    val estimate: RemainingMovesEstimate,
    val remainingBudgetBeforeDelayMs: Long
) {
    val estimatedRemainingMoves: Int
        get() = estimate.totalMoves
}
