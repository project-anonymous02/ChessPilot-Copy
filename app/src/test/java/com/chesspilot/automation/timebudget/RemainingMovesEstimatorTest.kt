package com.chesspilot.automation.timebudget

import org.junit.Assert.assertEquals
import org.junit.Test

class RemainingMovesEstimatorTest {
    private val config = TimeBudgetConfig(totalBudgetMs = 600_000L)
    private val estimator = RemainingMovesEstimator(config)

    @Test
    fun openingEstimateIncludesLaterPhases() {
        val estimate = estimator.estimate(GamePhase.OPENING, completedMovesInCurrentPhase = 3)
        assertEquals(7, estimate.openingMoves)
        assertEquals(12, estimate.middlegameMoves)
        assertEquals(8, estimate.endgameMoves)
        assertEquals(27, estimate.totalMoves)
    }

    @Test
    fun middleGameEstimateExcludesOpening() {
        val estimate = estimator.estimate(GamePhase.MIDDLEGAME, completedMovesInCurrentPhase = 5)
        assertEquals(0, estimate.openingMoves)
        assertEquals(7, estimate.middlegameMoves)
        assertEquals(8, estimate.endgameMoves)
    }

    @Test
    fun endgameEstimateNeverFallsBelowOneUntilAResultIsObserved() {
        val estimate = estimator.estimate(GamePhase.ENDGAME, completedMovesInCurrentPhase = 100)
        assertEquals(1, estimate.endgameMoves)
        assertEquals(1, estimate.totalMoves)
    }

    @Test
    fun ignoreSideDoublesEstimatedEngineActions() {
        val oneSide = estimator.estimate(GamePhase.OPENING, 0, engineActionsPerPly = 1)
        val bothSides = estimator.estimate(GamePhase.OPENING, 0, engineActionsPerPly = 2)
        assertEquals(oneSide.totalMoves * 2, bothSides.totalMoves)
    }
}
