package com.chesspilot.automation.timebudget

/**
 * Recomputes the allocation from the latest remaining budget and phase
 * estimate on every engine turn. No allocation is reserved in advance.
 */
class BudgetRebalancer(
    private val allocator: TimeBudgetAllocator
) {
    fun rebalance(
        remainingBudgetMs: Long,
        currentPhase: GamePhase,
        estimate: RemainingMovesEstimate
    ): Long = allocator.allocate(
        remainingBudgetMs = remainingBudgetMs,
        phase = currentPhase,
        estimate = estimate
    )
}
