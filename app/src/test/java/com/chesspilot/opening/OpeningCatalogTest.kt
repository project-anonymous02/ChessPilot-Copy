package com.chesspilot.opening

import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.move.Move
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

class OpeningCompatibilityResolverTest {
    private val afterE4E5 = "rnbqkbnr/pppp1ppp/8/4p3/4P3/8/PPPP1PPP/RNBQKBNR w KQkq - 0 2"

    @Test fun compatibilityUsesActualTurnAndLegalMoveRatherThanOpeningNameOrSideMetadata() {
        val result = OpeningCompatibilityResolver.resolve(
            afterE4E5,
            OpeningPlayerColor.WHITE,
            OpeningIndexMatch("catalog-entry-black-labeled", 2, "g1f3")
        )
        assertTrue(result.compatible)
        assertEquals("g1f3", result.nextMoveUci)
    }

    @Test fun acceptsBlackRepertoireOnlyWhenBlackIsActuallyToMove() {
        val afterE4 = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1"
        val result = OpeningCompatibilityResolver.resolve(
            afterE4,
            OpeningPlayerColor.BLACK,
            OpeningIndexMatch("black-defense", 1, "c7c5")
        )
        assertTrue(result.compatible)
        assertEquals("c7c5", result.nextMoveUci)
    }

    @Test fun rejectsWrongTurnAndIllegalContinuation() {
        val wrongTurn = OpeningCompatibilityResolver.resolve(
            "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1",
            OpeningPlayerColor.WHITE,
            OpeningIndexMatch("any-opening", 1, "c7c5")
        )
        assertEquals(OpeningCompatibilityStatus.WRONG_TURN, wrongTurn.status)

        val illegal = OpeningCompatibilityResolver.resolve(
            afterE4E5,
            OpeningPlayerColor.WHITE,
            OpeningIndexMatch("another-opening", 2, "e2e5")
        )
        assertEquals(OpeningCompatibilityStatus.ILLEGAL_MOVE, illegal.status)
    }

    @Test fun discoversMultipleGenericOpeningCandidatesAtOnePosition() {
        val first = OpeningEntry(
            "generic-a", "C00", "Catalog Opening A", "Family A", "black", emptyList(), emptyList(),
            "", emptyList(), emptyList(), emptyList(), "", "", 2, ""
        )
        val second = first.copy(id = "generic-b", eco = "C01", name = "Catalog Opening B", family = "Family B", side = "either")
        val engine = OpeningSuggestionEngine(
            { listOf(first, second) },
            { listOf(
                OpeningIndexMatch(first.id, 2, "g1f3"),
                OpeningIndexMatch(second.id, 2, "d2d4"),
                OpeningIndexMatch("missing-entry", 2, "b1c3")
            ) }
        )

        val suggestions = engine.findCompatibleOpenings(afterE4E5, 2, OpeningPlayerColor.WHITE)
        assertEquals(listOf("generic-a", "generic-b"), suggestions.map { it.entry.id })
        assertEquals(setOf("g1f3", "d2d4"), suggestions.map { it.nextMoveUci }.toSet())
    }
}

class GenericOpeningAlternativeTest {
    private fun entry(
        id: String,
        name: String,
        family: String,
        moves: List<String>
    ) = OpeningEntry(
        id, "C00", name, family, "either", moves, emptyList(),
        "", emptyList(), emptyList(), emptyList(), "", "", 2, ""
    )

    private fun fenAfter(vararg moves: String): String {
        val board = Board()
        moves.forEach { uci ->
            check(board.doMove(Move(uci, board.sideToMove), true)) { "Illegal test move: $uci" }
        }
        return board.getFen()
    }

    @Test fun caroKannAlienGambitIsFoundFromVerifiedFamilyAndLegalContinuation() {
        val selected = entry(
            "B10-1085", "Caro-Kann Defense", "Caro-Kann Defense",
            listOf("e2e4", "c7c6")
        )
        val alien = entry(
            "B15-1166", "Caro-Kann Defense: Alien Gambit", "Caro-Kann Defense",
            listOf("e2e4", "c7c6", "d2d4", "d7d5", "b1c3", "d5e4", "c3e4", "g8f6", "e4g5", "h7h6", "g5f7")
        )
        val alienPosition = fenAfter(
            "e2e4", "c7c6", "d2d4", "d7d5", "b1c3", "d5e4", "c3e4", "g8f6", "e4g5", "h7h6"
        )
        val engine = OpeningSuggestionEngine(
            { listOf(selected, alien) },
            { listOf(OpeningIndexMatch(alien.id, 10, "g5f7")) }
        )

        val alternatives = engine.findCompatibleAlternatives(
            selected, alienPosition, 10, OpeningPlayerColor.WHITE
        )
        assertEquals(listOf(alien.id), alternatives.map { it.entry.id })
        assertEquals("g5f7", alternatives.single().nextMoveUci)
        assertEquals(OpeningAlternativeRelation.SAME_FAMILY, alternatives.single().alternativeRelation)
    }

    @Test fun sharedMovePrefixFindsAlternativesAcrossDifferentOpeningFamilies() {
        val selected = entry("B00-root", "King's Pawn Game", "King's Pawn Game", listOf("e2e4"))
        val ruy = entry(
            "C60-line", "Ruy Lopez", "Ruy Lopez",
            listOf("e2e4", "e7e5", "g1f3", "b8c6", "f1b5")
        )
        val unrelated = entry("D00-line", "Queen's Pawn", "Queen's Pawn", listOf("d2d4", "d7d5"))
        val position = fenAfter("e2e4", "e7e5", "g1f3", "b8c6")
        val engine = OpeningSuggestionEngine(
            { listOf(selected, ruy, unrelated) },
            { listOf(
                OpeningIndexMatch(ruy.id, 4, "f1b5"),
                OpeningIndexMatch(unrelated.id, 2, "d2d4")
            ) }
        )

        val alternatives = engine.findCompatibleAlternatives(
            selected, position, 4, OpeningPlayerColor.WHITE
        )
        assertEquals(listOf(ruy.id), alternatives.map { it.entry.id })
        assertEquals(OpeningAlternativeRelation.SHARED_MOVE_PREFIX, alternatives.single().alternativeRelation)
    }

    @Test fun samePositionDifferentMoveOrderIsRecognizedAsTransposition() {
        val firstLine = listOf("g1f3", "d7d5", "g2g3", "g8f6", "f1g2", "e7e6", "e1g1", "f8e7")
        val secondLine = listOf("g2g3", "d7d5", "f1g2", "g8f6", "g1f3", "e7e6", "e1g1", "f8e7", "d2d4")
        val selected = entry("line-a", "Réti move order", "Réti Opening", firstLine)
        val transposed = entry("line-b", "King's Indian move order", "King's Indian Defense", secondLine)
        val position = fenAfter(*firstLine.toTypedArray())
        val alternateBoard = Board().apply {
            secondLine.dropLast(1).forEach { uci ->
                check(doMove(Move(uci, sideToMove), true)) { "Illegal transposition test move: $uci" }
            }
        }
        assertEquals(
            OpeningMatcher.positionKey(position),
            OpeningMatcher.positionKey(alternateBoard.getFen())
        )
        val engine = OpeningSuggestionEngine(
            { listOf(selected, transposed) },
            { listOf(
                OpeningIndexMatch(selected.id, firstLine.size, ""),
                OpeningIndexMatch(transposed.id, secondLine.size - 1, "d2d4")
            ) }
        )

        val alternatives = engine.findCompatibleAlternatives(
            selected, position, firstLine.size, OpeningPlayerColor.WHITE
        )
        assertEquals(listOf(transposed.id), alternatives.map { it.entry.id })
        assertEquals(OpeningAlternativeRelation.TRANSPOSITION, alternatives.single().alternativeRelation)
        assertTrue(alternatives.single().transposition)
    }

    @Test fun rejectsAlternativeWithIllegalNextMoveEvenWhenCatalogRelationshipMatches() {
        val selected = entry("selected", "Any Opening", "Family", listOf("e2e4"))
        val related = entry("related", "Any Variation", "Family", listOf("e2e4", "e7e5"))
        val position = fenAfter("e2e4", "e7e5")
        val engine = OpeningSuggestionEngine(
            { listOf(selected, related) },
            { listOf(OpeningIndexMatch(related.id, 2, "e2e5")) }
        )
        assertTrue(engine.findCompatibleAlternatives(selected, position, 2, OpeningPlayerColor.WHITE).isEmpty())
    }
}
