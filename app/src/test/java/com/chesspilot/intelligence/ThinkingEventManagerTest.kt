package com.chesspilot.intelligence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkingEventManagerTest {
    private val fen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    @Test fun deduplicatesByGamePlyFenAndType() {
        val manager = ThinkingEventManager { 100L }
        val input = EventObservation("g1", 3, fen, complexity = ComplexitySnapshot(
            ComplexityCategory.CRITICAL, 90, .9, 40, 200, 300, .2, listOf("test"), fen
        ))
        val detected = manager.observe(input)
        assertEquals(setOf(ThinkingEventType.CRITICAL_POSITION, ThinkingEventType.UNEXPECTED_MOVE), detected.map { it.type }.toSet())
        assertEquals(0, manager.observe(input).size)
    }

    @Test fun lifecycleRejectsInvalidTransitions() {
        val manager = ThinkingEventManager { 100L }
        val event = manager.observe(EventObservation("g1", 3, fen, terminalResult = "1-0")).single()
        assertNull(manager.transition(event.id, ThinkingEventStatus.PLAYING))
        assertNotNull(manager.transition(event.id, ThinkingEventStatus.VALIDATING))
        assertNotNull(manager.transition(event.id, ThinkingEventStatus.CONFIRMED))
        assertNotNull(manager.transition(event.id, ThinkingEventStatus.COMPLETED))
    }

    @Test fun playbackCanBeCancelledWhenTheBoardPositionChanges() {
        val manager = ThinkingEventManager { 150L }
        val event = manager.observe(EventObservation("g1", 5, fen, complexity = ComplexitySnapshot(
            ComplexityCategory.CRITICAL, 90, .95, 4, 30, 260, .1, listOf("critical"), fen
        ))).single()
        assertNotNull(manager.transition(event.id, ThinkingEventStatus.VALIDATING))
        assertNotNull(manager.transition(event.id, ThinkingEventStatus.CONFIRMED))
        assertNotNull(manager.transition(event.id, ThinkingEventStatus.PLAYBACK_PENDING))
        assertNotNull(manager.transition(event.id, ThinkingEventStatus.PLAYING))
        assertEquals(ThinkingEventStatus.CANCELLED, manager.transition(event.id, ThinkingEventStatus.CANCELLED)?.status)
    }

    @Test fun tacticalDefensiveAndRecoveryEventsHaveAutomaticSignalPaths() {
        val manager = ThinkingEventManager { 200L }
        val events = manager.observe(EventObservation(
            gameId = "g1", moveIndex = 8, fen = fen,
            complexity = ComplexitySnapshot(ComplexityCategory.HIGH, 55, .9, 6, 20, 180, .2, listOf("test"), fen),
            tacticalOpportunity = true,
            defensivePosition = true,
            searchRecovered = true
        ))
        assertEquals(
            setOf(ThinkingEventType.TACTICAL_OPPORTUNITY, ThinkingEventType.DEFENSIVE_POSITION, ThinkingEventType.SEARCH_RECOVERY),
            events.map { it.type }.toSet()
        )
    }

    @Test fun terminationHasHighestPriority() {
        val manager = ThinkingEventManager { 100L }
        val result = manager.observe(EventObservation(
            "g1", 4, fen,
            complexity = ComplexitySnapshot(ComplexityCategory.CRITICAL, 95, .9, 40, 200, 300, .2, listOf("critical"), fen),
            terminalResult = "1-0"
        ))
        assertEquals(ThinkingEventType.GAME_TERMINATION, result.first().type)
        assertEquals(100, result.first().priority)
    }

    @Test fun highEloSuppressesOrdinaryMistakeRecoveryEvent() {
        val manager = ThinkingEventManager { 300L }
        val assessment = MoveQualityAssessment(MoveQuality.MISTAKE, 110, "a2a4", "e2e4", "loss", .8)
        val events = manager.observe(EventObservation(
            gameId = "g-high", moveIndex = 12, fen = fen, moveQuality = assessment,
            humanProfile = com.chesspilot.automation.human.HumanEloProfile.ELO_3000
        ))
        assertTrue(events.none { it.type == ThinkingEventType.MISTAKE_RECOVERY })
    }

    @Test fun unexpectedMoveEventIsMoreSelectiveAtHighElo() {
        val manager = ThinkingEventManager { 400L }
        val snapshot = ComplexitySnapshot(ComplexityCategory.VERY_HIGH, 88, .95, 40, 250, 300, .1, listOf("complex"), fen)
        val events = manager.observe(EventObservation(
            gameId = "g-2000", moveIndex = 20, fen = fen, complexity = snapshot,
            humanProfile = com.chesspilot.automation.human.HumanEloProfile.ELO_2000
        ))
        assertTrue(events.none { it.type == ThinkingEventType.UNEXPECTED_MOVE })
    }
}
