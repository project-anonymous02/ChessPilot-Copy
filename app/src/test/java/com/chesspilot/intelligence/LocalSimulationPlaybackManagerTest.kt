package com.chesspilot.intelligence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSimulationPlaybackManagerTest {
    @Test fun brilliantPlaybackIsThirtyToSixtySecondsAndPausesCleanly() {
        var now = 0L
        val manager = LocalSimulationPlaybackManager { now }
        val event = ThinkingEvent("e1", "g1", 1, "fen", ThinkingEventType.BRILLIANT_MOVE, 75,
            "validated tactic", emptyMap(), 0L)
        val started = manager.begin(event, 700L)!!
        assertTrue(started.remainingMs in 30_000L..60_000L)
        now += started.remainingMs / 3
        val remaining = manager.pause().remainingMs
        now += 300_000L
        assertEquals(remaining, manager.snapshot().remainingMs)
        manager.resume()
        now += remaining
        assertEquals(ThinkingEventStatus.COMPLETED, manager.completeIfElapsed().state)
    }

    @Test fun eventDurationIsCappedByRemainingBudget() {
        val manager = LocalSimulationPlaybackManager { 0L }
        val event = ThinkingEvent("budget-cap", "g1", 1, "fen", ThinkingEventType.BRILLIANT_MOVE, 75,
            "validated tactic", emptyMap(), 0L)
        val remainingBudget = 2_500L
        val started = manager.begin(event, currentDelayMs = 700L, remainingBudgetMs = remainingBudget)!!
        assertEquals(remainingBudget, started.remainingMs)
    }

    @Test fun exhaustedBudgetSuppressesEventPlayback() {
        val manager = LocalSimulationPlaybackManager { 0L }
        val event = ThinkingEvent("budget-empty", "g1", 1, "fen", ThinkingEventType.BRILLIANT_MOVE, 75,
            "validated tactic", emptyMap(), 0L)
        assertEquals(null, manager.begin(event, currentDelayMs = 700L, remainingBudgetMs = 0L))
        assertEquals(null, manager.snapshot().activeEventId)
    }

    @Test fun unexpectedMovePlaybackIsTwentyToFortySixSeconds() {
        val manager = LocalSimulationPlaybackManager { 0L }
        val event = ThinkingEvent("unexpected-1", "g1", 1, "fen", ThinkingEventType.UNEXPECTED_MOVE, 72,
            "complex position", emptyMap(), 0L)
        val started = manager.begin(event, 500L)!!
        assertTrue(started.remainingMs in 20_000L..46_000L)
    }
}
