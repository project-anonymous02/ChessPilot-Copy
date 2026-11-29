package com.chesspilot.automation.timebudget

data class TimeBudgetState(
    val totalBudgetMs: Long,
    val consumedBudgetMs: Long,
    val remainingBudgetMs: Long,
    val completedMoves: Int,
    val phase: GamePhase,
    val estimatedRemainingMoves: Int
)
