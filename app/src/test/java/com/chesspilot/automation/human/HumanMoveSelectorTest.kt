package com.chesspilot.automation.human

import com.chesspilot.engine.EngineCandidate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HumanMoveSelectorTest {
    private val openingFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    private val legalOpeningMoves = listOf(
        "e2e4", "d2d4", "c2c4", "g1f3", "b1c3", "b1c3", "f2f4", "b2b3", "a2a3",
        "a2a4", "b2b4", "c2c3", "d2d3", "e2e3", "f2f3", "g2g3", "g2g4"
    )

    private fun candidates(scores: List<Int> = listOf(50, 35, -80, -140, -200, -260, -320, -400)) =
        legalOpeningMoves.take(scores.size)
            .zip(scores)
            .mapIndexed { index, (move, score) -> EngineCandidate(index + 1, move, score, 12) }

    @Test
    fun elo3000OnlyUsesNearBestCandidates() {
        repeat(250) { seed ->
            assertTrue(
                HumanMoveSelector.select(openingFen, candidates(), HumanEloProfile.ELO_3000, Random(seed)) in setOf("e2e4", "d2d4")
            )
        }
    }

    @Test
    fun positionDifficultyIncreasesWithBranchingAndScoreVolatility() {
        val simple = HumanMoveSelector.analyzeDifficulty(10, listOf(20, 15, 10))
        val complex = HumanMoveSelector.analyzeDifficulty(35, listOf(100, -150, -400))
        assertTrue(complex.complexity > simple.complexity)
    }

    @Test
    fun elo2000OnlySelectsNearBestMovesAndNeverLargeBlunders() {
        val options = candidates(listOf(50, 35, 10, -140, -200, -260, -320, -400))
        repeat(100) { seed ->
            val selected = HumanMoveSelector.select(openingFen, options, HumanEloProfile.ELO_2000, Random(seed))
            assertTrue(selected in setOf("e2e4", "d2d4", "c2c4"))
        }
    }

    @Test
    fun elo100ChoosesInferiorMovesFrequentlyWhenTheyAreAvailable() {
        val options = candidates()
        var nonBest = 0
        var best = 0
        repeat(500) { seed ->
            val selected = HumanMoveSelector.select(openingFen, options, HumanEloProfile.ELO_100, Random(seed))
            if (selected != "e2e4") nonBest++ else best++
        }
        assertTrue("Expected frequent weaker moves, got $nonBest/500", nonBest >= 480)
        assertTrue("Elo 100 best moves must remain very rare, got $best/500", best <= 20)
    }

    @Test
    fun elo1000UsuallyPrefersTopMovesButCanChooseModeratelyInferiorMoves() {
        val options = candidates(listOf(50, 35, -80, -140, -200, -260, -320, -400))
        var nonBest = 0
        var best = 0
        repeat(500) { seed ->
            val selected = HumanMoveSelector.select(openingFen, options, HumanEloProfile.ELO_1000, Random(seed))
            if (selected != "e2e4") nonBest++ else best++
            assertTrue(selected in setOf("e2e4", "d2d4", "c2c4", "g1f3", "b1c3"))
        }
        assertTrue("Elo 1000 should usually choose a non-best candidate, got $nonBest/500", nonBest >= 470)
        assertTrue("Elo 1000 best moves must remain rare, got $best/500", best in 10..40)
    }

    @Test
    fun bestMovesAreSuppressedAfterThePerGameTargetIsReached() {
        val tracker = HumanModeSessionTracker("game-best-cap", HumanEloProfile.ELO_1000)
        repeat(3) { index ->
            tracker.recordConfirmedMove("fen-$index|e2e4", com.chesspilot.intelligence.MoveQuality.BEST)
        }
        val options = candidates(listOf(50, 35, -80, -140, -200, -260, -320, -400))
        repeat(100) { seed ->
            val selected = HumanMoveSelector.select(
                openingFen, options, HumanEloProfile.ELO_1000, Random(seed), tracker.snapshot()
            )
            assertTrue("Best move should be suppressed after reaching the target", selected != "e2e4")
        }
    }

    @Test
    fun illegalCandidateIsNeverSelected() {
        val options = listOf(
            EngineCandidate(1, "e2e5", 50, 12),
            EngineCandidate(2, "e2e4", 20, 12)
        )
        assertEquals("e2e4", HumanMoveSelector.select(openingFen, options, HumanEloProfile.ELO_1000, Random(1)))
    }

    @Test
    fun missingCandidateFallsBackToBestAvailableLegalMove() {
        val options = listOf(EngineCandidate(3, "c2c4", -20, 12))
        assertEquals("c2c4", HumanMoveSelector.select(openingFen, options, HumanEloProfile.ELO_100, Random(4)))
    }

    @Test
    fun stockfishProfileReturnsBestRankedCandidate() {
        val options = candidates()
        assertEquals("e2e4", HumanMoveSelector.select(openingFen, options, HumanEloProfile.STOCKFISH, Random(1)))
    }
}
