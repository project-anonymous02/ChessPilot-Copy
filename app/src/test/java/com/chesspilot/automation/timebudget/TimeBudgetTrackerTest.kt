package com.chesspilot.automation.timebudget

import org.junit.Assert.assertEquals
import org.junit.Test

class TimeBudgetTrackerTest {
    @Test
    fun recordsOnlyActualWaitAndClampsAtTotalBudget() {
        val tracker = TimeBudgetTracker(10_000L)
        assertEquals(2_500L, tracker.recordWaitedMs(2_500L))
        assertEquals(7_500L, tracker.remainingMs())
        assertEquals(7_500L, tracker.recordWaitedMs(50_000L))
        assertEquals(10_000L, tracker.consumedMs())
        assertEquals(0L, tracker.remainingMs())
    }

    @Test
    fun previewDoesNotMutateConsumedTime() {
        val tracker = TimeBudgetTracker(10_000L)
        tracker.recordWaitedMs(1_000L)

        assertEquals(3_000L, tracker.previewConsumedMs(2_000L))
        assertEquals(9_000L, tracker.remainingMs())
    }

    @Test
    fun zeroBudgetNeverConsumesTime() {
        val tracker = TimeBudgetTracker(0L)
        assertEquals(0L, tracker.recordWaitedMs(1_000L))
        assertEquals(0L, tracker.consumedMs())
        assertEquals(0L, tracker.remainingMs())
    }
}
