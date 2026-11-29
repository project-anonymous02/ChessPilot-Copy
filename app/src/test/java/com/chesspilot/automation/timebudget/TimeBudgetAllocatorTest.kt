package com.chesspilot.automation.timebudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TimeBudgetAllocatorTest {
    @Test
    fun allocationWeightsOpeningMiddleAndEndgame() {
        val config = TimeBudgetConfig(
            totalBudgetMs = 600_000L,
            randomizationFraction = 0.0
        )
        val allocator = TimeBudgetAllocator(config, Random(1))
        val estimate = RemainingMovesEstimate(10, 12, 8)

        val opening = allocator.allocate(600_000L, GamePhase.OPENING, estimate)
        val middle = allocator.allocate(600_000L, GamePhase.MIDDLEGAME, estimate)
        val endgame = allocator.allocate(600_000L, GamePhase.ENDGAME, estimate)

        assertTrue(opening < middle)
        assertTrue(middle < endgame)
        assertTrue(endgame <= 30_000L)
    }

    @Test
    fun allocationNeverExceedsRemainingBudgetOrSingleDelayCap() {
        val config = TimeBudgetConfig(
            totalBudgetMs = 600_000L,
            maxSingleDelayMs = 1_000L,
            randomizationFraction = 0.0
        )
        val allocator = TimeBudgetAllocator(config)
        val delay = allocator.allocate(
            remainingBudgetMs = 20_000L,
            phase = GamePhase.ENDGAME,
            estimate = RemainingMovesEstimate(0, 0, 1)
        )

        assertEquals(1_000L, delay)
    }

    @Test
    fun emptyBudgetProducesZeroDelay() {
        val allocator = TimeBudgetAllocator(TimeBudgetConfig(totalBudgetMs = 0L))
        assertEquals(
            0L,
            allocator.allocate(0L, GamePhase.OPENING, RemainingMovesEstimate(10, 12, 8))
        )
    }
}
