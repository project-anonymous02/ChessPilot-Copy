package com.chesspilot.intelligence

import com.chesspilot.automation.human.HumanEloProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveBudgetEngineTest {
    @Test fun keepsAllSixConfiguredPhaseRanges() {
        val config = AdaptiveBudgetConfig()
        assertEquals(6, config.ranges.size)
        assertEquals(2_000L, config.ranges.getValue(GamePhase3.AWAL_GAME).minimumMs)
        assertEquals(9_000L, config.ranges.getValue(GamePhase3.AWAL_GAME).maximumMs)
        assertEquals(4_000L, config.ranges.getValue(GamePhase3.MEDIUM_GAME).minimumMs)
        assertEquals(8_000L, config.ranges.getValue(GamePhase3.MEDIUM_GAME).maximumMs)
        assertEquals(120_000L, config.ranges.getValue(GamePhase3.PERTENGAHAN_GAME).maximumMs)
        assertEquals(1_000L, config.ranges.getValue(GamePhase3.WELL_GAME).minimumMs)
    }

    @Test fun criticalPositionGetsMoreThanLowComplexity() {
        val engine = AdaptiveBudgetEngine()
        val low = engine.allocate(BudgetRequest(GamePhase3.PERTENGAHAN_GAME, ComplexityCategory.LOW))
        val critical = engine.allocate(BudgetRequest(GamePhase3.PERTENGAHAN_GAME, ComplexityCategory.CRITICAL))
        assertTrue(critical.allocatedMs > low.allocatedMs)
    }

    @Test fun globalBudgetAndFutureReserveAreHardConstraints() {
        val engine = AdaptiveBudgetEngine(AdaptiveBudgetConfig(futureReserveFraction = 0.20))
        val allocation = engine.allocate(BudgetRequest(
            GamePhase3.END_GAME, ComplexityCategory.CRITICAL,
            remainingGlobalBudgetMs = 10_000L, estimatedRemainingPlies = 5
        ))
        assertEquals(2_000L, allocation.reservedForFutureMs)
        assertTrue(allocation.allocatedMs <= 8_000L)
    }

    @Test fun exhaustedGlobalBudgetReturnsZero() {
        val allocation = AdaptiveBudgetEngine().allocate(BudgetRequest(
            GamePhase3.AWAL_GAME, ComplexityCategory.HIGH,
            remainingGlobalBudgetMs = 0L
        ))
        assertEquals(0L, allocation.allocatedMs)
    }

    @Test fun humanProfileMultiplierIsBoundedByPhaseRange() {
        val engine = AdaptiveBudgetEngine()
        val allocation = engine.allocate(BudgetRequest(
            GamePhase3.AWAL_GAME, ComplexityCategory.CRITICAL, HumanEloProfile.ELO_3000
        ))
        assertTrue(allocation.allocatedMs in 2_000L..9_000L)
    }

    @Test fun ledgerChargesOnlyRecordedEngineTimeAndClamps() {
        val ledger = SearchBudgetLedger(1_000L)
        ledger.recordSearch(350L)
        ledger.recordSearch(900L)
        assertEquals(1_000L, ledger.consumedMs())
        assertEquals(0L, ledger.remainingMs())
        assertTrue(ledger.exhausted())
    }

    @Test fun interruptedSearchConsumesTimeWithoutCountingACompletedPly() {
        val ledger = SearchBudgetLedger(2_000L)
        ledger.recordInterruptedSearch(650L)
        assertEquals(650L, ledger.consumedMs())
        assertEquals(1, ledger.completedSearches())
        assertEquals(0, ledger.completedPlies())
    }

    @Test fun deadlineUsesMonotonicTime() {
        var now = 1_000_000L
        val deadline = SearchDeadline(500L) { now }
        now += 300_000_000L
        assertEquals(200L, deadline.remainingMs())
        now += 250_000_000L
        assertTrue(deadline.isExpired())
    }
}
