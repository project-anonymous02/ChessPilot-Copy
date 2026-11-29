package com.chesspilot.automation.human

import com.chesspilot.engine.EngineCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HumanMoveSelectorTest {
    private val openingFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    @Test
    fun strongestProfileKeepsBestCandidate() {
        val candidates = listOf(
            EngineCandidate(1, "e2e4", 30, 12),
            EngineCandidate(2, "d2d4", 10, 12),
            EngineCandidate(3, "c2c4", -40, 12),
            EngineCandidate(4, "b1c3", -100, 12)
        )
        assertEquals("e2e4", HumanMoveSelector.select(openingFen, candidates, HumanEloProfile.ELO_3000))
    }

    @Test
    fun lowDifficultyStillFiltersCandidatesOutsideSafetyWindow() {
        val candidates = listOf(
            EngineCandidate(1, "e2e4", 30, 12),
            EngineCandidate(2, "d2d4", 10, 12),
            EngineCandidate(3, "c2c4", -40, 12),
            EngineCandidate(4, "b1c3", -150, 12)
        )
        val selected = HumanMoveSelector.select(openingFen, candidates, HumanEloProfile.ELO_100)
        assertTrue(selected == "e2e4" || selected == "d2d4" || selected == "c2c4")
    }

    @Test
    fun illegalCandidateIsNeverSelected() {
        val candidates = listOf(
            EngineCandidate(1, "e2e5", 50, 12),
            EngineCandidate(2, "e2e4", 20, 12)
        )
        assertEquals("e2e4", HumanMoveSelector.select(openingFen, candidates, HumanEloProfile.ELO_1000))
    }
}
