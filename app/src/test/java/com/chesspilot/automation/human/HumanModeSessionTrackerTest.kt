package com.chesspilot.automation.human

import com.chesspilot.intelligence.MoveQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HumanModeSessionTrackerTest {
    @Test fun countsOnlyConfirmedUniqueMoves() {
        val tracker = HumanModeSessionTracker("game-1", HumanEloProfile.ELO_100)
        assertTrue(tracker.recordConfirmedMove("fen-a|e2e4", MoveQuality.BEST))
        assertFalse(tracker.recordConfirmedMove("fen-a|e2e4", MoveQuality.BEST))
        assertFalse(tracker.recordConfirmedMove("fen-b|d2d4", MoveQuality.UNCLASSIFIED))
        assertEquals(1, tracker.snapshot().count(MoveQuality.BEST))
        assertEquals(1, tracker.snapshot().confirmedMoveCount)
    }

    @Test fun profileTargetsMatchTheRequestedDistributionBands() {
        val beginner = HumanQualityTarget.forProfile(HumanEloProfile.ELO_100)
        assertFalse(beginner.ranges.containsKey(MoveQuality.BRILLIANT))
        assertEquals(1..2, beginner.ranges[MoveQuality.BEST])
        assertEquals(2..3, beginner.ranges[MoveQuality.EXCELLENT])
        assertEquals(2..3, beginner.ranges[MoveQuality.GOOD])

        val advanced = HumanQualityTarget.forProfile(HumanEloProfile.ELO_2000)
        assertEquals(2..3, advanced.ranges[MoveQuality.BRILLIANT])
        assertEquals(3..5, advanced.ranges[MoveQuality.EXCELLENT])
        assertEquals(5..8, advanced.ranges[MoveQuality.GOOD])
        assertEquals(0..1, advanced.ranges[MoveQuality.BLUNDER])
    }

    @Test fun stockfishSessionNeverRecordsArtificialQualityTargets() {
        val tracker = HumanModeSessionTracker("engine-game", HumanEloProfile.STOCKFISH)
        assertFalse(tracker.recordConfirmedMove("fen|e2e4", MoveQuality.BEST))
        assertTrue(tracker.snapshot().targets.isEmpty())
        assertEquals(0, tracker.snapshot().confirmedMoveCount)
    }
}
