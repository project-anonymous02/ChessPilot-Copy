package com.chesspilot.automation

import com.chesspilot.automation.timebudget.GamePhase
import com.chesspilot.automation.timebudget.TimeBudgetConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class AutoMoveDelayBudgetManagerTest {
    private val openingFen =
        "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    private val endgameFen =
        "4k3/8/8/8/8/8/4P3/4K2R w - - 0 40"

    private fun manager(budgetMs: Long) = AutoMoveDelayBudgetManager(
        totalBudgetMs = budgetMs,
        config = TimeBudgetConfig(
            totalBudgetMs = budgetMs,
            randomizationFraction = 0.0
        ),
        random = Random(7)
    )

    @Test
    fun zeroBudgetMeansImmediateModeAndIsNotReportedAsExhausted() {
        val subject = manager(0L)
        assertEquals(0L, subject.nextDelayMs(openingFen, AutoMoveSide.WHITE))
        assertTrue(subject.isImmediateMode())
        assertTrue(!subject.isBudgetExhausted())
    }

    @Test
    fun endgameReceivesAHeavierPerMoveShareThanOpening() {
        val opening = manager(600_000L)
        val endgame = manager(600_000L)

        val openingDelay = opening.nextDelayMs(openingFen, AutoMoveSide.WHITE)
        val endgameDelay = endgame.nextDelayMs(endgameFen, AutoMoveSide.WHITE)

        assertTrue(openingDelay > 0L)
        assertTrue(endgameDelay > openingDelay)
        assertTrue(openingDelay <= 30_000L)
        assertTrue(endgameDelay <= 30_000L)
    }

    @Test
    fun ignoreSidePlansForTwiceAsManyEngineActions() {
        val oneSide = manager(600_000L)
        val bothSides = manager(600_000L)

        val oneSideDelay = oneSide.nextDelayMs(openingFen, AutoMoveSide.WHITE)
        val bothSidesDelay = bothSides.nextDelayMs(openingFen, AutoMoveSide.IGNORE)

        assertTrue(bothSidesDelay < oneSideDelay)
    }

    @Test
    fun aDetectedPhaseNeverMovesBackward() {
        val subject = manager(600_000L)
        subject.nextDelayMs(endgameFen, AutoMoveSide.WHITE)
        assertEquals(GamePhase.ENDGAME, subject.currentPhase())

        subject.nextDelayMs(openingFen, AutoMoveSide.WHITE)
        assertEquals(GamePhase.ENDGAME, subject.currentPhase())
    }

    @Test
    fun actualWaitIsCappedByTotalBudget() {
        val subject = manager(2_500L)
        subject.nextDelayMs(openingFen, AutoMoveSide.WHITE)
        subject.recordWaitedMs(10_000L)

        assertEquals(0L, subject.remainingBudgetMs())
        assertEquals(2_500L, subject.consumedBudgetMs())
        assertTrue(subject.isBudgetExhausted())
        assertEquals(0L, subject.nextDelayMs(endgameFen, AutoMoveSide.WHITE))
    }

    @Test
    fun attemptedMoveAdvancesThePhaseEstimator() {
        val subject = manager(600_000L)
        subject.nextDelayMs(openingFen, AutoMoveSide.WHITE)
        val before = subject.snapshot().estimatedRemainingMoves

        subject.recordMoveAttempted()
        subject.nextDelayMs(openingFen, AutoMoveSide.WHITE)

        assertTrue(subject.snapshot().estimatedRemainingMoves < before)
        assertEquals(1, subject.completedMoveCount())
    }

    @Test
    fun pendingWaitIsIncludedInSnapshotWithoutDoubleCounting() {
        val subject = manager(10_000L)
        subject.recordWaitedMs(1_000L)

        val preview = subject.snapshot(pendingWaitMs = 2_000L)

        assertEquals(3_000L, preview.consumedBudgetMs)
        assertEquals(7_000L, preview.remainingBudgetMs)
        assertEquals(9_000L, subject.remainingBudgetMs())
    }
}
