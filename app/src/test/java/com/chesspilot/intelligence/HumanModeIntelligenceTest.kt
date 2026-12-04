package com.chesspilot.intelligence

import com.chesspilot.automation.human.HumanEloProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HumanModeIntelligenceTest {
    @Test fun recordsOutcomesFromFixedBenchmarkPositions() {
        val benchmark = HumanModeIntelligence(HumanEloProfile.ELO_2000)
        val position = HumanModeBenchmarkSuite.validated().first()
        assertEquals(true, benchmark.recordBenchmarkOutcome(position.id, "e2e4", "e2e4", 0, 1))
        assertEquals(1, benchmark.benchmark().phases.getValue(position.phase).samples)
    }

    @Test fun aggregatesPerPhaseWithoutClaimingCertifiedElo() {
        val benchmark = HumanModeIntelligence(HumanEloProfile.ELO_1000)
        benchmark.record(HumanModeObservation(GamePhase3.AWAL_GAME, true, true, 0, 1, "fen1", "e2e4"))
        benchmark.record(HumanModeObservation(GamePhase3.AWAL_GAME, false, false, 40, 2, "fen2", "d2d4"))
        val result = benchmark.benchmark()
        assertEquals(2, result.phases.getValue(GamePhase3.AWAL_GAME).samples)
        assertEquals(0.5, result.phases.getValue(GamePhase3.AWAL_GAME).bestMoveRate, 0.001)
        assertFalse(result.calibrated)
    }
}
