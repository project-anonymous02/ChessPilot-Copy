package com.chesspilot.intelligence

import com.chesspilot.engine.EngineScore
import com.chesspilot.engine.ScorePerspective
import com.github.bhlangonijr.chesslib.Side
import org.junit.Assert.assertEquals
import org.junit.Test

class MoveQualityAnalyzerTest {
    private val whiteBefore = "8/8/8/8/8/8/4k3/4K3 w - - 0 1"
    private val blackAfter = "8/8/8/8/8/8/4k3/4K3 b - - 1 1"
    private val blackBefore = "8/8/8/8/8/8/4k3/4K3 b - - 0 1"
    private val whiteAfter = "8/8/8/8/8/8/4k3/4K3 w - - 1 2"

    @Test fun bestMoveIsClassifiedWithoutInventingCpLoss() {
        val result = MoveQualityAnalyzer().classify(
            "e2e4", "e2e4", EngineScore.Centipawn(30), EngineScore.Centipawn(-30),
            beforeFen = whiteBefore, afterFen = blackAfter, mover = Side.WHITE
        )
        assertEquals(MoveQuality.BEST, result.quality)
        assertEquals(0, result.centipawnLoss)
    }

    @Test fun lossUsesMoverPerspectiveAndSubtractsPostMoveScore() {
        val analyzer = MoveQualityAnalyzer(MoveQualityThresholds(5, 20, 60, 120))
        val result = analyzer.classify(
            "d2d4", "e2e4", EngineScore.Centipawn(40), EngineScore.Centipawn(40),
            beforeFen = whiteBefore, afterFen = blackAfter, mover = Side.WHITE
        )
        assertEquals(80, result.centipawnLoss)
        assertEquals(MoveQuality.MISTAKE, result.quality)
    }

    @Test fun blackMoveNormalizesSideToMoveScoresCorrectly() {
        val result = MoveQualityAnalyzer().classify(
            "e7e5", "c7c5", EngineScore.Centipawn(120), EngineScore.Centipawn(-80),
            beforeFen = blackBefore, afterFen = whiteAfter, mover = Side.BLACK
        )
        assertEquals(40, result.centipawnLoss)
        assertEquals(MoveQuality.INACCURACY, result.quality)
    }

    @Test fun whitePerspectiveScoresAreNormalizedForBlackMover() {
        val result = MoveQualityAnalyzer().classify(
            "e7e5", "c7c5", EngineScore.Centipawn(-100), EngineScore.Centipawn(-20),
            beforePerspective = ScorePerspective.WHITE,
            afterPerspective = ScorePerspective.WHITE,
            beforeFen = blackBefore, afterFen = whiteAfter, mover = Side.BLACK
        )
        assertEquals(80, result.centipawnLoss)
        assertEquals(MoveQuality.INACCURACY, result.quality)
    }

    @Test fun validatedBrilliantRequiresExplicitTacticalEvidence() {
        val analyzer = MoveQualityAnalyzer()
        val normal = analyzer.classify(
            "c2c4", "e2e4", EngineScore.Centipawn(20), EngineScore.Centipawn(-5),
            beforeFen = whiteBefore, afterFen = blackAfter
        )
        val brilliant = analyzer.classify(
            "c2c4", "e2e4", EngineScore.Centipawn(20), EngineScore.Centipawn(-5),
            tacticalBrillianceValidated = true
        )
        assertEquals(MoveQuality.GOOD, normal.quality)
        assertEquals(MoveQuality.BRILLIANT, brilliant.quality)
    }

    @Test fun losingAForcedMateIsClassifiedAsBlunderWithoutCpConversion() {
        val result = MoveQualityAnalyzer().classify(
            "e2e4", "d2d4", EngineScore.Mate(3), EngineScore.Centipawn(0),
            beforeFen = whiteBefore, afterFen = blackAfter, mover = Side.WHITE
        )
        assertEquals(MoveQuality.BLUNDER, result.quality)
        assertEquals(null, result.centipawnLoss)
    }

    @Test fun anAlreadyLostMateIsNotCountedAsANewBlunder() {
        val result = MoveQualityAnalyzer().classify(
            "e2e4", "d2d4", EngineScore.Mate(-5), EngineScore.Mate(-3),
            beforeFen = whiteBefore, afterFen = blackAfter, mover = Side.WHITE
        )
        assertEquals(MoveQuality.UNCLASSIFIED, result.quality)
        assertEquals(null, result.centipawnLoss)
    }

    @Test fun incompatibleMateAndCentipawnScoresAreNotConvertedToFakeCp() {
        val result = MoveQualityAnalyzer().classify(
            "e2e4", "d2d4", EngineScore.Centipawn(10), EngineScore.Mate(-4),
            beforeFen = whiteBefore, afterFen = blackAfter, mover = Side.WHITE
        )
        assertEquals(MoveQuality.UNCLASSIFIED, result.quality)
        assertEquals(null, result.centipawnLoss)
    }
}
