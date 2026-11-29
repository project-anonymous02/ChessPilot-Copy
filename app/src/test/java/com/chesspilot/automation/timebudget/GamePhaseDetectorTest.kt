package com.chesspilot.automation.timebudget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GamePhaseDetectorTest {
    private val detector = GamePhaseDetector()

    @Test
    fun recognizesInitialPositionAsOpening() {
        val fen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        assertEquals(GamePhase.OPENING, detector.detect(fen))
    }

    @Test
    fun recognizesReducedMaterialAsEndgame() {
        val fen = "4k3/8/8/8/8/8/4P3/4K2R w - - 0 40"
        assertEquals(GamePhase.ENDGAME, detector.detect(fen))
    }

    @Test
    fun invalidFenDoesNotInventAPhase() {
        assertNull(detector.detect("not-a-fen"))
    }
}
