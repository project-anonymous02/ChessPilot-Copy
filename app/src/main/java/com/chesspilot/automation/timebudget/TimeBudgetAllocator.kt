package com.chesspilot.automation.timebudget

import kotlin.math.roundToLong
import kotlin.random.Random

/**
 * Divides the currently remaining budget over the weighted remaining-move
 * horizon. Small bounded jitter is optional; rebalancing recalculates from the
 * new remaining budget, preventing random delays from bypassing the hard cap.
 */
class TimeBudgetAllocator(
    private val config: TimeBudgetConfig,
    private val random: Random = Random.Default
) {
    fun allocate(
        remainingBudgetMs: Long,
        phase: GamePhase,
        estimate: RemainingMovesEstimate
    ): Long {
        if (remainingBudgetMs <= 0L) return 0L

        val weightedMoves = estimate.weightedMoves()
        if (weightedMoves <= 0.0 || !weightedMoves.isFinite()) return 0L

        val randomFactor = if (config.randomizationFraction == 0.0) {
            1.0
        } else {
            random.nextDouble(
                1.0 - config.randomizationFraction,
                1.0 + config.randomizationFraction
            )
        }

        val proposed = (
            remainingBudgetMs.toDouble() *
                phase.weight /
                weightedMoves *
                randomFactor
            ).roundToLong().coerceAtLeast(1L)

        return proposed.coerceAtMost(
            minOf(remainingBudgetMs, config.maxSingleDelayMs)
        )
    }
}
