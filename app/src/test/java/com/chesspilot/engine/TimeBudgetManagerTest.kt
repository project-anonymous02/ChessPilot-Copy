package com.chesspilot.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeBudgetManagerTest {
    @Test
    fun initialSearchBudgetIsAReasonableShareOfTenMinutes() {
        var now = 0L
        val manager = TimeBudgetManager(600_000L, clock = { now })
        val budget = manager.nextSearchBudgetMs(20)
        assertTrue("budget=" + budget, budget in 5_000L..15_000L)
    }

    @Test
    fun searchBudgetNeverExceedsRemainingSessionTime() {
        var now = 0L
        val manager = TimeBudgetManager(10_000L, clock = { now })
        now = 9_950L
        assertTrue(manager.nextSearchBudgetMs(30) <= 50L)
        assertEquals(50L, manager.remainingTimeMs())
    }

    @Test
    fun pauseDoesNotConsumeSessionBudget() {
        var now = 0L
        val manager = TimeBudgetManager(60_000L, clock = { now })
        now = 1_000L
        manager.pause()
        now = 20_000L
        assertEquals(59_000L, manager.remainingTimeMs())
        manager.resume()
        now = 21_000L
        assertEquals(58_000L, manager.remainingTimeMs())
    }

    @Test
    fun completedPliesIncreaseTheNextAllocation() {
        var now = 0L
        val manager = TimeBudgetManager(100_000L, expectedPlies = 10, clock = { now })
        val first = manager.nextSearchBudgetMs(20)
        manager.recordCompletedPly()
        val second = manager.nextSearchBudgetMs(20)
        assertTrue(second > first)
    }

    @Test
    fun exhaustedBudgetReturnsZero() {
        var now = 0L
        val manager = TimeBudgetManager(1_000L, clock = { now })
        now = 1_000L
        assertEquals(0L, manager.nextSearchBudgetMs(10))
    }
}
