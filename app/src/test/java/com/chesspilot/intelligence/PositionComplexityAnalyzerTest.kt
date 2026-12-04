package com.chesspilot.intelligence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import com.chesspilot.engine.EngineScore

class PositionComplexityAnalyzerTest {
    private val opening = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    @Test fun quietOpeningIsNotAutomaticallyCritical() {
        val result = PositionComplexityAnalyzer().analyze(opening)
        assertNotNull(result)
        assertEquals(ComplexityCategory.LOW, result?.category)
    }

    @Test fun multipleIndependentSignalsCanProduceCriticalComplexity() {
        val result = PositionComplexityAnalyzer().analyze(
            opening,
            ComplexitySignals(
                evaluationHistoryCp = listOf(0, 300, -200, 300),
                multiPvScoresCp = listOf(-300, 300),
                tacticalThreatCount = 4,
                kingSafetyRisk = 1.0,
                forcedVariation = true,
                searchStable = false
            )
        )
        assertEquals(ComplexityCategory.CRITICAL, result?.category)
    }

    @Test fun mateScoresAreNotTreatedAsCentipawnSpread() {
        val result = PositionComplexityAnalyzer().analyze(
            opening,
            ComplexitySignals(multiPvScores = listOf(EngineScore.Mate(3), EngineScore.Mate(-5)))
        )
        assertNotNull(result)
        assertEquals(0, result?.multiPvSpreadCp)
    }

    @Test fun invalidFenReturnsNull() {
        assertEquals(null, PositionComplexityAnalyzer().analyze("bad"))
    }
}
