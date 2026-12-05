package com.chesspilot.opening

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningSessionControllerTest {
    private val fenA = "position-a"
    private val fenB = "position-b"

    @Test fun liveSelectionRequiresSameSessionFenAndGeneration() {
        val controller = OpeningSessionController()
        val waiting = controller.waitForSelection("game-1", fenA, listOf("opening-a", "opening-b"))

        assertTrue(controller.select("game-1", fenA, waiting.generation, "opening-a"))
        assertEquals(OpeningSessionState.LOCKED, controller.snapshot().state)
        assertEquals("opening-a", controller.snapshot().selectedOpeningId)
    }

    @Test fun changedFenInvalidatesAnOlderPickerGeneration() {
        val controller = OpeningSessionController()
        val waiting = controller.waitForSelection("game-1", fenA, listOf("opening-a"))
        controller.observe("game-1", fenB)

        assertFalse(controller.select("game-1", fenA, waiting.generation, "opening-a"))
        assertEquals(OpeningSessionState.WAITING_FOR_SELECTION, controller.snapshot().state)
        assertEquals(fenB, controller.snapshot().fen)
    }

    @Test fun pickerWaitsForSelectedColorTurnBeforeRefreshingSuggestions() {
        val controller = OpeningSessionController()
        controller.waitForSelection("game-1", fenA, listOf("opening-a"))
        controller.observe("game-1", fenB)
        controller.waitForTurn("game-1", fenB)
        assertEquals(OpeningSessionState.WAITING_FOR_TURN, controller.snapshot().state)
        val refreshed = controller.waitForSelection("game-1", "position-c", listOf("opening-b"))
        assertEquals(OpeningSessionState.WAITING_FOR_SELECTION, refreshed.state)
        assertTrue(controller.select("game-1", "position-c", refreshed.generation, "opening-b"))
    }

    @Test fun selectionCannotBeCommittedWhileWaitingForSelectedColorTurn() {
        val controller = OpeningSessionController()
        controller.waitForTurn("game-1", fenA)
        val generation = controller.snapshot().generation
        assertFalse(controller.select("game-1", fenA, generation, "opening-a"))
        assertEquals(OpeningSessionState.WAITING_FOR_TURN, controller.snapshot().state)
    }

    @Test fun changedGameInvalidatesAnOlderPickerGeneration() {
        val controller = OpeningSessionController()
        val waiting = controller.waitForSelection("game-1", fenA, listOf("opening-a"))
        controller.observe("game-2", fenA)

        assertFalse(controller.select("game-1", fenA, waiting.generation, "opening-a"))
        assertEquals("game-2", controller.snapshot().sessionId)
        assertEquals(OpeningSessionState.IDLE, controller.snapshot().state)
    }

    @Test fun manualSelectionAndCancellationAreExplicitTransitions() {
        val controller = OpeningSessionController()
        controller.selectManual("game-1", fenA, "manual-opening")
        assertEquals(OpeningSessionState.LOCKED, controller.snapshot().state)
        controller.cancel("game-1", fenA)
        assertEquals(OpeningSessionState.CANCELLED, controller.snapshot().state)
    }

    @Test fun matchingTransitionsBackToIdleWhenNoSuggestionsExist() {
        val controller = OpeningSessionController()
        controller.markMatching("game-1", fenA)
        assertEquals(OpeningSessionState.MATCHING, controller.snapshot().state)
        controller.finishMatchingWithoutSuggestions("game-1", fenA)
        assertEquals(OpeningSessionState.IDLE, controller.snapshot().state)
    }

    @Test fun waitingCanBeCancelledWithoutASelection() {
        val controller = OpeningSessionController()
        controller.waitForSelection("game-1", fenA, listOf("opening-a"))
        controller.cancelWaiting("game-1", fenA)
        assertEquals(OpeningSessionState.CANCELLED, controller.snapshot().state)
        assertTrue(controller.snapshot().suggestedOpeningIds.isEmpty())
    }

    @Test fun pickerCanBeDisabledAndReenabledWithoutAcceptingStaleSelection() {
        val controller = OpeningSessionController()
        val firstWait = controller.waitForSelection("game-1", fenA, listOf("opening-a"))
        controller.cancelWaiting("game-1", fenA)
        val secondWait = controller.waitForSelection("game-1", fenA, listOf("opening-b"))

        assertFalse(controller.select("game-1", fenA, firstWait.generation, "opening-a"))
        assertTrue(controller.select("game-1", fenA, secondWait.generation, "opening-b"))
        assertEquals("opening-b", controller.snapshot().selectedOpeningId)
        assertEquals(OpeningSessionState.LOCKED, controller.snapshot().state)
    }
}
