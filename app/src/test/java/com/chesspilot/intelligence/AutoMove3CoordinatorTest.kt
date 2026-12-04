package com.chesspilot.intelligence

import com.chesspilot.automation.human.HumanEloProfile
import com.chesspilot.engine.EngineAnalysis
import com.chesspilot.engine.EngineScore
import com.chesspilot.engine.EngineCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoMove3CoordinatorTest {
    private val start = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    @Test fun coordinatesPhaseComplexityBudgetAndStructuredScore() {
        val coordinator = AutoMove3Coordinator("local-game", HumanEloProfile.STOCKFISH)
        val allocation = coordinator.allocate(start, 30_000L, 30)
        assertNotNull(allocation)
        assertTrue(allocation!!.allocatedMs in 1L..30_000L)
        val request = coordinator.beginSearch(start)
        val analysis = EngineAnalysis(
            bestMoveUci = "e2e4",
            ponderMoveUci = null,
            depth = 14,
            score = "cp 25",
            principalVariationUci = listOf("e2e4", "e7e5"),
            searchTimeMs = 420L,
            scoreDetail = EngineScore.Centipawn(25)
        )
        val state = coordinator.onSearchCompleted(start, analysis, requestId = request, moveIndex = 0)
        assertEquals(GamePhase3.AWAL_GAME, state.phase?.phase)
        assertNotNull(state.complexity)
        assertEquals(EngineScore.Centipawn(25), state.latestAnalysis?.scoreDetail)
        assertEquals(allocation.allocatedMs, state.lastSearchAllocationMs)
        assertEquals(420L, state.lastSearchTimeMs)
        assertEquals(GamePhase3.AWAL_GAME, state.lastSearchPhase?.phase)
    }

    @Test fun previousSearchSignalsFeedTheNextAdaptiveAllocation() {
        val coordinator = AutoMove3Coordinator("signal-flow")
        val request = coordinator.beginSearch(start)
        val analysis = EngineAnalysis(
            bestMoveUci = "e2e4", ponderMoveUci = null, depth = 5,
            score = "cp 30", principalVariationUci = listOf("e2e4", "e7e5"),
            candidates = listOf(
                EngineCandidate(1, "e2e4", 500, 5, EngineScore.Centipawn(500)),
                EngineCandidate(2, "d2d4", -500, 5, EngineScore.Centipawn(-500))
            ),
            scoreDetail = EngineScore.Centipawn(30)
        )
        coordinator.onSearchCompleted(start, analysis, requestId = request)
        val afterE4 = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1"
        val next = coordinator.allocate(afterE4, 30_000L, 30)
        val baseline = AutoMove3Coordinator("baseline").allocate(afterE4, 30_000L, 30)
        assertNotNull(next)
        assertNotNull(baseline)
        assertTrue(next!!.allocatedMs > baseline!!.allocatedMs)
    }

    @Test fun retainsPhaseTransitionHistoryForAudit() {
        val coordinator = AutoMove3Coordinator("phase-history")
        val openingRequest = coordinator.beginSearch(start)
        coordinator.onSearchCompleted(start, EngineAnalysis("e2e4", null, 12, "cp 10", listOf("e2e4")), requestId = openingRequest)
        val endgame = "4k3/8/8/8/8/8/4P3/4K2R w - - 0 40"
        val endgameRequest = coordinator.beginSearch(endgame)
        coordinator.onSearchCompleted(endgame, EngineAnalysis("e2e4", null, 12, "cp 10", listOf("e2e4")), requestId = endgameRequest)
        assertTrue(coordinator.phaseHistory().any { it.phase == GamePhase3.END_GAME && it.transitioned })
    }

    @Test fun rejectsOldSearchGeneration() {
        val coordinator = AutoMove3Coordinator("local-game")
        val old = coordinator.beginSearch(start)
        coordinator.beginSearch(start.replace(" w ", " b "))
        val state = coordinator.onSearchCompleted(
            start,
            EngineAnalysis("e2e4", null, 10, "cp 20", listOf("e2e4")),
            requestId = old
        )
        assertEquals(null, state.latestAnalysis)
    }
}
