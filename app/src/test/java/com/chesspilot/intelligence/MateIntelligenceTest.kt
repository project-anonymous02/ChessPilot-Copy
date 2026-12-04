package com.chesspilot.intelligence

import com.chesspilot.engine.EngineScore
import org.junit.Assert.assertEquals
import org.junit.Test

class MateIntelligenceTest {
    @Test fun recognizesAlreadyCompletedCheckmate() {
        val mateFen = "7k/6Q1/6K1/8/8/8/8/8 b - - 0 1"
        assertEquals(MateStatus.POSITION_CHECKMATE, MateIntelligence().assess(mateFen, null).status)
    }

    @Test fun recognizesStalemateSeparatelyFromMate() {
        val stalemateFen = "7k/5Q2/6K1/8/8/8/8/8 b - - 0 1"
        assertEquals(MateStatus.POSITION_STALEMATE, MateIntelligence().assess(stalemateFen, null).status)
    }

    @Test fun doesNotTreatMateForecastAsCompletedCheckmate() {
        val start = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        val result = MateIntelligence().assess(start, EngineScore.Mate(3), listOf("e2e4"))
        assertEquals(MateStatus.MATE_UNCONFIRMED, result.status)
    }

    @Test fun incompleteSearchIsNotReportedAsNoMate() {
        val start = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        assertEquals(MateStatus.SEARCH_INCOMPLETE,
            MateIntelligence().assess(start, EngineScore.Centipawn(20), searchComplete = false).status)
    }
}
