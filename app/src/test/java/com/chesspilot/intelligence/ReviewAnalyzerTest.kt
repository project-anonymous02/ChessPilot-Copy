package com.chesspilot.intelligence

import com.chesspilot.engine.EngineScore
import com.chesspilot.engine.ScorePerspective
import com.github.bhlangonijr.chesslib.Side
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewAnalyzerTest {
    private val whiteBefore = "8/8/8/8/8/8/4k3/4K3 w - - 0 1"
    private val blackAfter = "8/8/8/8/8/8/4k3/4K3 b - - 1 1"
    private val blackBefore = "8/8/8/8/8/8/4k3/4K3 b - - 0 1"
    private val whiteAfter = "8/8/8/8/8/8/4k3/4K3 w - - 1 2"

    @Test fun accuracyRewardsEvaluationPreservationRatherThanRawCpAverage() {
        val preserved = AccuracyCalculator.moveAccuracy(
            Side.WHITE, EngineScore.Centipawn(200), ScorePerspective.SIDE_TO_MOVE, whiteBefore,
            EngineScore.Centipawn(-200), ScorePerspective.SIDE_TO_MOVE, blackAfter
        )
        val lost = AccuracyCalculator.moveAccuracy(
            Side.WHITE, EngineScore.Centipawn(200), ScorePerspective.SIDE_TO_MOVE, whiteBefore,
            EngineScore.Centipawn(200), ScorePerspective.SIDE_TO_MOVE, blackAfter
        )
        assertNotNull(preserved)
        assertNotNull(lost)
        assertTrue(preserved!! > lost!!)
    }

    @Test fun blackAccuracyUsesBlackPerspectiveCorrectly() {
        val score = AccuracyCalculator.moveAccuracy(
            Side.BLACK, EngineScore.Centipawn(200), ScorePerspective.SIDE_TO_MOVE, blackBefore,
            EngineScore.Centipawn(-200), ScorePerspective.SIDE_TO_MOVE, whiteAfter
        )
        assertNotNull(score)
        assertTrue(score!! > 95.0)
    }

    @Test fun bookAndBestMoveLabelsAreMutuallyExclusive() {
        val result = MoveClassifier().classify(ReviewMoveInput(
            ply = 1, mover = Side.WHITE, playedMoveUci = "e2e4", bestMoveUci = "e2e4",
            beforeScore = EngineScore.Centipawn(10), beforePerspective = ScorePerspective.SIDE_TO_MOVE, beforeFen = whiteBefore,
            afterScore = EngineScore.Centipawn(-10), afterPerspective = ScorePerspective.SIDE_TO_MOVE, afterFen = blackAfter,
            bookMove = true
        ))
        assertEquals(ReviewMoveLabel.BOOK, result.label)
    }

    @Test fun missedMateIsTrackedSeparatelyFromPrimaryCategory() {
        val result = MoveClassifier().classify(ReviewMoveInput(
            ply = 1, mover = Side.WHITE, playedMoveUci = "e2e4", bestMoveUci = "d2d4",
            beforeScore = EngineScore.Mate(3), beforePerspective = ScorePerspective.SIDE_TO_MOVE, beforeFen = whiteBefore,
            afterScore = EngineScore.Centipawn(0), afterPerspective = ScorePerspective.SIDE_TO_MOVE, afterFen = blackAfter
        ))
        assertTrue(result.missedMate)
        assertEquals(ReviewMoveLabel.BLUNDER, result.label)
    }

    @Test fun summarySeparatesWhiteAndBlack() {
        val summary = ReviewAnalyzer().analyze(listOf(
            ReviewMoveInput(1, Side.WHITE, "e2e4", "e2e4", EngineScore.Centipawn(0), ScorePerspective.SIDE_TO_MOVE, whiteBefore,
                EngineScore.Centipawn(0), ScorePerspective.SIDE_TO_MOVE, blackAfter),
            ReviewMoveInput(2, Side.BLACK, "e7e5", "e7e5", EngineScore.Centipawn(0), ScorePerspective.SIDE_TO_MOVE, blackBefore,
                EngineScore.Centipawn(0), ScorePerspective.SIDE_TO_MOVE, whiteAfter)
        ))
        assertEquals(1, summary.white.moveCount)
        assertEquals(1, summary.black.moveCount)
        assertNotNull(summary.white.accuracy)
        assertNotNull(summary.black.accuracy)
    }
}
