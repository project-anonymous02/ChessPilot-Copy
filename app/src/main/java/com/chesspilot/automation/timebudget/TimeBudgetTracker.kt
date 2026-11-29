package com.chesspilot.automation.timebudget

/**
 * Accounts only real elapsed scheduler wait. Every update is clamped to the
 * remaining allowance, so accounting can never become negative or overflow
 * the configured budget.
 */
class TimeBudgetTracker(totalBudgetMs: Long) {
    private val totalMs = totalBudgetMs.coerceAtLeast(0L)
    private var consumedMs = 0L

    @Synchronized
    fun recordWaitedMs(milliseconds: Long): Long {
        if (milliseconds <= 0L || totalMs == 0L) return 0L
        val accepted = milliseconds.coerceAtMost(totalMs - consumedMs)
        consumedMs += accepted
        return accepted
    }

    @Synchronized
    fun consumedMs(): Long = consumedMs

    @Synchronized
    fun remainingMs(): Long = (totalMs - consumedMs).coerceAtLeast(0L)

    /**
     * Includes a currently-running wait for UI preview without committing it
     * twice to the durable consumed counter.
     */
    @Synchronized
    fun previewConsumedMs(pendingWaitMs: Long): Long {
        val pending = pendingWaitMs.coerceAtLeast(0L)
            .coerceAtMost(totalMs - consumedMs)
        return consumedMs + pending
    }

    @Synchronized
    fun totalMs(): Long = totalMs
}
