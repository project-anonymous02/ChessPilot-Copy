package com.chesspilot.opening

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningCatalogTest {
    private val startFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq -"
    private val afterE4 = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3"
    private val italian = OpeningEntry(
        id = "C50-1", eco = "C50", name = "Italian Game", family = "Italian Game", side = "either",
        uciMoves = listOf("e2e4", "e7e5", "g1f3"),
        positions = listOf(
            OpeningPosition(startFen, "e2e4"),
            OpeningPosition(afterE4, "e7e5"),
            OpeningPosition("position-after-e5", "g1f3"),
            OpeningPosition("position-after-nf3", "")
        ),
        description = "Fast development", strengths = listOf("Development"), weaknesses = listOf("Theory"),
        strategicGoals = listOf("Control center"), typicalPositions = "Open", playingStyle = "Active",
        complexity = 3, recommendedFor = "Flexible players"
    )

    @Test fun pathBuilderReplaysLegalUciAndCapturesEveryPosition() {
        val path = OpeningPathBuilder.build(listOf("e2e4", "e7e5", "g1f3"))
        assertEquals(4, path?.size)
        assertEquals("e2e4", path?.get(0)?.nextMoveUci)
        assertEquals("e7e5", path?.get(1)?.nextMoveUci)
        assertEquals("g1f3", path?.get(2)?.nextMoveUci)
        assertEquals("", path?.lastOrNull()?.nextMoveUci)
        assertNull(OpeningPathBuilder.build(listOf("e2e5")))
    }

    @Test fun exactPositionMatchReturnsRepertoireMove() {
        val matcher = OpeningMatcher(listOf(italian))
        val match = matcher.matchPosition(afterE4, gamePly = 1, selection = italian)
        assertEquals("e7e5", match?.nextMoveUci)
        assertFalse(match?.transposition ?: true)
    }

    @Test fun samePositionAtDifferentPlyIsRecognizedAsTransposition() {
        val matcher = OpeningMatcher(listOf(italian))
        val match = matcher.matchPosition(afterE4, gamePly = 3, selection = italian)
        assertTrue(match?.transposition == true)
    }

    @Test fun unrelatedPositionDoesNotForceRepertoireMove() {
        val matcher = OpeningMatcher(listOf(italian))
        assertNull(matcher.matchPosition("unrelated position b - -", 8, italian))
        assertTrue(matcher.repertoireMoves("unrelated position b - -", italian).isEmpty())
    }

    @Test fun unfilteredBookMoveLookupChecksTheWholeCatalog() {
        val matcher = OpeningMatcher(listOf(italian))
        assertTrue("e2e4" in matcher.repertoireMoves(startFen, null))
    }

    @Test fun manualCancellationHasPriorityUntilNewSelection() {
        val manager = OpeningStateManager()
        val matcher = OpeningMatcher(listOf(italian))
        manager.select(italian)
        assertEquals(OpeningState.SELECTED, manager.update(startFen, 0, matcher).state)
        assertEquals(OpeningState.ACTIVE, manager.update(afterE4, 1, matcher).state)
        manager.cancel()
        assertEquals(OpeningState.CANCELLED, manager.update(afterE4, 1, matcher).state)
        manager.select(italian)
        assertEquals(OpeningState.ACTIVE, manager.update(afterE4, 1, matcher).state)
    }

    @Test fun deviationFallsBackToNormalEngineState() {
        val manager = OpeningStateManager()
        manager.select(italian)
        val progress = manager.update("unrelated position b - -", 6, OpeningMatcher(listOf(italian)))
        assertEquals(OpeningState.DEVIATED, progress.state)
        assertNull(progress.actualMatch)
    }
}

class StrictOpeningMoveResolverTest {
    private val startFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    @Test fun acceptsLegalExpectedBookMoveEvenWhenNotInMultiPv() {
        assertEquals("e2e4", StrictOpeningMoveResolver.resolve(startFen, "e2e4", emptyList()))
    }

    @Test fun rejectsIllegalExpectedMoveAndUsesOnlyLegalRepertoireFallback() {
        assertEquals("d2d4", StrictOpeningMoveResolver.resolve(startFen, "e2e5", listOf("d2d4", "e2e5")))
    }

    @Test fun refusesToInventAnUnrestrictedEngineMove() {
        assertNull(StrictOpeningMoveResolver.resolve(startFen, "e2e5", listOf("e2e5")))
    }
}
