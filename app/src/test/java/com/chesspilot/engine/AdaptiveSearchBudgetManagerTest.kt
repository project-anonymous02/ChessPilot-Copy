package com.chesspilot.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class AdaptiveSearchBudgetManagerTest {
    private val openingFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    private val simpleEndgameFen = "4k3/8/8/8/8/8/4P3/4K2R w - - 0 40"

    @Test
    fun complexPositionsReceiveMoreSearchTimeThanSimpleEndgames() {
        val complex = AdaptiveSearchBudgetManager(180_000L, expectedPlies = 35, random = Random(7))
        val simple = AdaptiveSearchBudgetManager(180_000L, expectedPlies = 35, random = Random(7))
        val complexMs = complex.nextSearchBudgetMs(openingFen)
        val simpleMs = simple.nextSearchBudgetMs(simpleEndgameFen)
        assertTrue("complex=$complexMs simple=$simpleMs", complexMs > simpleMs)
        assertTrue(complexMs <= 12_000L)
        assertTrue(simpleMs >= 80L)
    }


    @Test
    fun openingPositionIsNotMisclassifiedAsTacticalJustBecauseItHasQueens() {
        val manager = AdaptiveSearchBudgetManager(180_000L, expectedPlies = 35, random = Random(7))
        val allocation = manager.nextSearchBudgetMs(openingFen)
        assertEquals("Opening / posisi penuh", manager.lastDecision()?.complexity)
        assertTrue(allocation < 6_000L)
    }

    @Test
    fun zeroBudgetUsesFastSearchInsteadOfWaiting() {
        val manager = AdaptiveSearchBudgetManager(0L, random = Random(1))
        assertEquals(90L, manager.nextSearchBudgetMs(openingFen))
        assertTrue(manager.isFastMode())
        assertEquals(0L, manager.remainingTimeMs())
    }

    @Test
    fun onlyMeasuredEngineSearchTimeConsumesTheBudget() {
        val manager = AdaptiveSearchBudgetManager(10_000L, random = Random(1))
        manager.nextSearchBudgetMs(openingFen)
        manager.recordSearchTime(1_250L)
        assertEquals(8_750L, manager.remainingTimeMs())
        assertEquals(1_250L, manager.consumedTimeMs())
        assertEquals(1, manager.completedSearchCount())
    }

    @Test
    fun searchAllocationNeverExceedsRemainingBudget() {
        val manager = AdaptiveSearchBudgetManager(500L, expectedPlies = 1, random = Random(2))
        manager.recordSearchTime(450L)
        val allocation = manager.nextSearchBudgetMs(openingFen)
        assertTrue(allocation in 1L..50L)
    }

    @Test
    fun strongerHumanProfileCanUseMoreThinkingTime() {
        val lowElo = AdaptiveSearchBudgetManager(60_000L, random = Random(11))
        val highElo = AdaptiveSearchBudgetManager(60_000L, random = Random(11))
        val low = lowElo.nextSearchBudgetMs(openingFen, profileMultiplier = 0.78)
        val high = highElo.nextSearchBudgetMs(openingFen, profileMultiplier = 1.18)
        assertTrue(high > low)
    }


    @Test
    fun allocationPreservesTheConfiguredReserve() {
        val manager = AdaptiveSearchBudgetManager(12_000L, expectedPlies = 1, random = Random(2))
        val allocation = manager.nextSearchBudgetMs(openingFen, profileMultiplier = 1.5)
        val reserve = manager.remainingTimeMs() / 12L
        assertTrue(allocation <= manager.remainingTimeMs() - reserve)
    }

    @Test
    fun exhaustedBudgetFallsBackToFastSearch() {
        val manager = AdaptiveSearchBudgetManager(1_000L, random = Random(3))
        manager.recordSearchTime(1_000L)
        assertEquals(90L, manager.nextSearchBudgetMs(openingFen))
        assertTrue(manager.isFastMode())
    }
}
