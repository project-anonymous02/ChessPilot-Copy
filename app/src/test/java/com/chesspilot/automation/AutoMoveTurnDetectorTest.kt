package com.chesspilot.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoMoveTurnDetectorTest {
    private val whiteToMove = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    private val blackToMove = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1"

    @Test fun detectsWhiteAndBlackFromFen() {
        assertEquals("w", AutoMoveTurnDetector.sideToMove(whiteToMove))
        assertEquals("b", AutoMoveTurnDetector.sideToMove(blackToMove))
    }

    @Test fun selectedSideOnlyAllowsMatchingTurn() {
        assertTrue(AutoMoveTurnDetector.shouldEngineMove(whiteToMove, AutoMoveSide.WHITE))
        assertFalse(AutoMoveTurnDetector.shouldEngineMove(whiteToMove, AutoMoveSide.BLACK))
        assertTrue(AutoMoveTurnDetector.shouldEngineMove(blackToMove, AutoMoveSide.BLACK))
        assertFalse(AutoMoveTurnDetector.shouldEngineMove(blackToMove, AutoMoveSide.WHITE))
    }

    @Test fun ignoreSideAllowsEitherTurnButStillRequiresValidFenTurn() {
        assertTrue(AutoMoveTurnDetector.shouldEngineMove(whiteToMove, AutoMoveSide.IGNORE))
        assertTrue(AutoMoveTurnDetector.shouldEngineMove(blackToMove, AutoMoveSide.IGNORE))
        assertFalse(AutoMoveTurnDetector.shouldEngineMove("not-a-fen", AutoMoveSide.IGNORE))
    }

    @Test fun invalidPreferenceFallsBackToWhite() {
        assertEquals(AutoMoveSide.WHITE, AutoMoveSide.fromPreference("unknown"))
    }
}
