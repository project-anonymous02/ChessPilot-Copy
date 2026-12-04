package com.chesspilot.intelligence

import com.chesspilot.engine.EngineScore
import org.junit.Assert.assertEquals
import org.junit.Test

class MoveQualityAnalyzerTest {
    @Test fun bestMoveIsClassifiedWithoutInventingCpLoss() {
        val result = MoveQualityAnalyzer().classify("e2e4", "e2e4", EngineScore.Centipawn(30), EngineScore.Centipawn(-30))
        assertEquals(MoveQuality.BEST, result.quality)
        assertEquals(0, result.centipawnLoss)
    }

    @Test fun lossThresholdsAreConfigurable() {
        val analyzer = MoveQualityAnalyzer(MoveQualityThresholds(5, 20, 60, 120))
        val result = analyzer.classify("d2d4", "e2e4", EngineScore.Centipawn(40), EngineScore.Centipawn(40))
        assertEquals(MoveQuality.MISTAKE, result.quality)
        assertEquals(80, result.centipawnLoss)
    }

    @Test fun validatedForcedMateAfterNonBestMoveIsBrilliant() {
        val result = MoveQualityAnalyzer().classify(
            "e2e4", "d2d4", EngineScore.Centipawn(25), EngineScore.Mate(-3), true
        )
        assertEquals(MoveQuality.BRILLIANT, result.quality)
        assertEquals(null, result.centipawnLoss)
    }

    @Test fun brilliantRequiresExplicitValidatedTacticalEvidence() {
        val analyzer = MoveQualityAnalyzer()
        val normal = analyzer.classify("c2c4", "e2e4", EngineScore.Centipawn(20), EngineScore.Centipawn(-5))
        val brilliant = analyzer.classify("c2c4", "e2e4", EngineScore.Centipawn(20), EngineScore.Centipawn(-5), true)
        assertEquals(MoveQuality.GOOD, normal.quality)
        assertEquals(MoveQuality.BRILLIANT, brilliant.quality)
    }
}
