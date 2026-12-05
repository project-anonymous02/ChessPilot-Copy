package com.chesspilot.automation.human

import com.chesspilot.intelligence.MoveQuality
import com.chesspilot.recording.RecordedAnalysisMetadata
import com.chesspilot.recording.RecordedGame
import com.chesspilot.recording.RecordedMove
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

    @Test fun elo100NeverCountsBrilliantMoves() {
        val tracker = HumanModeSessionTracker("beginner", HumanEloProfile.ELO_100)
        assertFalse(tracker.recordConfirmedMove("fen|e2e4", MoveQuality.BRILLIANT))
        assertEquals(0, tracker.snapshot().count(MoveQuality.BRILLIANT))
        assertEquals(0, tracker.snapshot().confirmedMoveCount)
    }

    @Test fun profileTargetsMatchTheRequestedDistributionBands() {
        val beginner = HumanQualityTarget.forProfile(HumanEloProfile.ELO_100)
        assertFalse(beginner.ranges.containsKey(MoveQuality.BRILLIANT))
        assertEquals(1..2, beginner.ranges[MoveQuality.BEST])
        assertEquals(2..3, beginner.ranges[MoveQuality.EXCELLENT])
        assertEquals(2..3, beginner.ranges[MoveQuality.GOOD])

        val intermediate = HumanQualityTarget.forProfile(HumanEloProfile.ELO_1000)
        assertEquals(2..3, intermediate.ranges[MoveQuality.BEST])
        assertEquals(2..4, intermediate.ranges[MoveQuality.EXCELLENT])
        assertEquals(2..5, intermediate.ranges[MoveQuality.GOOD])
        assertEquals(2..3, intermediate.ranges[MoveQuality.BLUNDER])

        val advanced = HumanQualityTarget.forProfile(HumanEloProfile.ELO_2000)
        assertEquals(2..3, advanced.ranges[MoveQuality.BRILLIANT])
        assertEquals(3..5, advanced.ranges[MoveQuality.EXCELLENT])
        assertEquals(5..8, advanced.ranges[MoveQuality.GOOD])
        assertEquals(0..1, advanced.ranges[MoveQuality.BLUNDER])
    }

    @Test fun restoresConfirmedMovesAndKeepsDuplicateProtection() {
        val original = HumanModeSessionTracker("archive-1", HumanEloProfile.ELO_1000)
        original.recordConfirmedMove("fen-a|e2e4", MoveQuality.BEST)
        original.recordConfirmedMove("fen-b|d2d4", MoveQuality.MISTAKE)

        val resumed = HumanModeSessionTracker("temporary-coordinator", HumanEloProfile.ELO_1000)
        assertTrue(resumed.restore(original.snapshot(), allowGameIdRebind = true))
        assertEquals("archive-1", resumed.snapshot().gameId)
        assertEquals(1, resumed.snapshot().count(MoveQuality.BEST))
        assertEquals(1, resumed.snapshot().count(MoveQuality.MISTAKE))
        assertFalse(resumed.recordConfirmedMove("fen-a|e2e4", MoveQuality.BEST))
        assertTrue(resumed.recordConfirmedMove("fen-c|g1f3", MoveQuality.GOOD))
        assertEquals(3, resumed.snapshot().confirmedMoveCount)
    }

    @Test fun reconstructsOnlyMatchingHumanModeOutcomesFromRecordedGame() {
        val game = RecordedGame(
            id = "recorded-game",
            createdAtMs = 1L,
            updatedAtMs = 2L,
            initialFen = "initial",
            humanModeElo = HumanEloProfile.ELO_1000.label,
            moves = listOf(
                RecordedMove(1, "White", "e4", "e2e4", "after-1", 1L,
                    analysis = RecordedAnalysisMetadata(humanMode = HumanEloProfile.ELO_1000.label, humanModeControlled = true, moveQuality = "BEST_MOVE"),
                    fenBefore = "before-1"),
                RecordedMove(2, "Black", "e5", "e7e5", "after-2", 2L,
                    analysis = RecordedAnalysisMetadata(humanMode = HumanEloProfile.ELO_1000.label, humanModeControlled = false, moveQuality = "BLUNDER"),
                    fenBefore = "before-2"),
                RecordedMove(3, "White", "Nf3", "g1f3", "after-3", 3L,
                    analysis = RecordedAnalysisMetadata(humanMode = HumanEloProfile.ELO_1000.label, humanModeControlled = true, moveQuality = "MISTAKE"),
                    fenBefore = "before-3"),
                RecordedMove(4, "Black", "Nc6", "b8c6", "after-4", 4L,
                    analysis = RecordedAnalysisMetadata(humanMode = HumanEloProfile.ELO_1000.label, moveQuality = "BLUNDER"),
                    fenBefore = "before-4")
            )
        )

        val restored = HumanModeSessionTracker.fromRecordedGame(game, HumanEloProfile.ELO_1000)
        assertEquals(2, restored?.confirmedMoveCount)
        assertEquals(1, restored?.count(MoveQuality.BEST))
        assertEquals(1, restored?.count(MoveQuality.MISTAKE))
        assertEquals(2, restored?.recordedMoveKeys?.size)
    }

    @Test fun refusesRestoreWithoutIdempotencyKeys() {
        val tracker = HumanModeSessionTracker("game-1", HumanEloProfile.ELO_1000)
        val legacy = HumanModeSessionSnapshot(
            gameId = "game-1", profile = HumanEloProfile.ELO_1000,
            counts = mapOf(MoveQuality.BEST to 2),
            targets = HumanQualityTarget.forProfile(HumanEloProfile.ELO_1000).ranges,
            confirmedMoveCount = 2
        )
        assertFalse(tracker.restore(legacy))
        assertEquals(0, tracker.snapshot().confirmedMoveCount)
    }

    @Test fun stockfishSessionNeverRecordsArtificialQualityTargets() {
        val tracker = HumanModeSessionTracker("engine-game", HumanEloProfile.STOCKFISH)
        assertFalse(tracker.recordConfirmedMove("fen|e2e4", MoveQuality.BEST))
        assertTrue(tracker.snapshot().targets.isEmpty())
        assertEquals(0, tracker.snapshot().confirmedMoveCount)
    }
}
