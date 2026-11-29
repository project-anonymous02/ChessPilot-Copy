package com.chesspilot.automation.timebudget

/**
 * Final guard applied immediately before the Handler is scheduled.
 */
class BudgetEnforcer {
    fun enforce(
        requestedDelayMs: Long,
        remainingBudgetMs: Long,
        maxSingleDelayMs: Long
    ): Long {
        if (remainingBudgetMs <= 0L || maxSingleDelayMs <= 0L) return 0L
        return requestedDelayMs.coerceAtLeast(0L)
            .coerceAtMost(remainingBudgetMs)
            .coerceAtMost(maxSingleDelayMs)
    }
}
