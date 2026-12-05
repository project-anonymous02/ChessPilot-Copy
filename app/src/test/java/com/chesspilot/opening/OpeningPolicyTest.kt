package com.chesspilot.opening

import com.chesspilot.automation.human.HumanEloProfile
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.move.Move
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningPolicyTest {
    // Build test FENs with the same chess rules engine used by OpeningPathBuilder.
    // This keeps side-to-move, castling and en-passant fields exact.
    private val initialFen = Board().getFen()
    private val afterE4 = fenAfter("e2e4")
    private val afterNf3 = fenAfter("g1f3")
    private val afterE4E5 = fenAfter("e2e4", "e7e5")

    @Test fun elo100IsWhiteOnlyAndStopsAfterTheKingsPawnStarter() {
        val whitePolicy = OpeningPolicyResolver.resolve(HumanEloProfile.ELO_100, OpeningPlayerColor.WHITE)!!
        assertEquals(setOf("B00-836"), whitePolicy.repertoireIds)
        assertEquals(1, whitePolicy.maxBookPly)
        assertFalse(whitePolicy.allowTranspositions)
        assertNull(OpeningPolicyResolver.resolve(HumanEloProfile.ELO_100, OpeningPlayerColor.BLACK))

        val kingPawn = entry("B00-836", "King's Pawn Game", "King's Pawn Game", listOf("e2e4", "e7e5", "g1f3"))
        val engine = engine(kingPawn)
        val initialSuggestions = engine.findPolicyOpenings(initialFen, 0, OpeningPlayerColor.WHITE, whitePolicy)
        assertEquals(setOf("e2e4"), initialSuggestions.map { it.nextMoveUci }.toSet())
        assertTrue(engine.findPolicyOpenings(afterE4E5, 2, OpeningPlayerColor.WHITE, whitePolicy).isEmpty())
    }

    @Test fun elo1000UsesKingsPawnAndRetiForBothColorsButOnlyLegalResponses() {
        val whitePolicy = OpeningPolicyResolver.resolve(HumanEloProfile.ELO_1000, OpeningPlayerColor.WHITE)!!
        val blackPolicy = OpeningPolicyResolver.resolve(HumanEloProfile.ELO_1000, OpeningPlayerColor.BLACK)!!
        assertEquals(setOf("B00-836", "A09-270"), whitePolicy.repertoireIds)
        assertEquals(whitePolicy.repertoireIds, blackPolicy.repertoireIds)
        assertEquals(8, whitePolicy.maxBookPly)

        val kingPawn = entry("B00-836", "King's Pawn Game", "King's Pawn Game", listOf("e2e4", "e7e5", "g1f3"))
        val reti = entry("A09-270", "Réti Opening", "Réti Opening", listOf("g1f3", "d7d5", "c2c4"))
        val engine = engine(kingPawn, reti)

        val whiteChoices = engine.findPolicyOpenings(initialFen, 0, OpeningPlayerColor.WHITE, whitePolicy)
        assertEquals(setOf("e2e4", "g1f3"), whiteChoices.map { it.nextMoveUci }.toSet())

        val blackKingPawnResponse = engine.findPolicyOpenings(afterE4, 1, OpeningPlayerColor.BLACK, blackPolicy)
        assertEquals(setOf("e7e5"), blackKingPawnResponse.map { it.nextMoveUci }.toSet())

        val blackRetiResponse = engine.findPolicyOpenings(afterNf3, 1, OpeningPlayerColor.BLACK, blackPolicy)
        assertEquals(setOf("d7d5"), blackRetiResponse.map { it.nextMoveUci }.toSet())
    }

    @Test fun elo2000AndElo3000UseDistinctCuratedRepertoiresAndDepths() {
        val elo2000White = OpeningPolicyResolver.resolve(HumanEloProfile.ELO_2000, OpeningPlayerColor.WHITE)!!
        val elo2000Black = OpeningPolicyResolver.resolve(HumanEloProfile.ELO_2000, OpeningPlayerColor.BLACK)!!
        assertEquals(setOf("B00-836", "A09-270", "A10-279"), elo2000White.repertoireIds)
        assertEquals(setOf("B10-1085", "B20-1195", "C00-1604"), elo2000Black.repertoireIds)
        assertEquals(16, elo2000White.maxBookPly)

        val elo3000White = OpeningPolicyResolver.resolve(HumanEloProfile.ELO_3000, OpeningPlayerColor.WHITE)!!
        val elo3000Black = OpeningPolicyResolver.resolve(HumanEloProfile.ELO_3000, OpeningPlayerColor.BLACK)!!
        assertEquals(setOf("C60-2619", "C50-2432", "C44-2324"), elo3000White.repertoireIds)
        assertEquals(setOf("B10-1085", "B20-1195", "E61-3752"), elo3000Black.repertoireIds)
        assertEquals(24, elo3000White.maxBookPly)
        assertTrue(elo3000White.repertoireIds.intersect(elo2000White.repertoireIds).isEmpty())
    }

    @Test fun policyUsesCatalogPlyForDepthSoAllowedTranspositionsSurvive() {
        val kingPawn = entry("B00-836", "King's Pawn Game", "King's Pawn Game", listOf("e2e4", "e7e5", "g1f3"))
        val engine = engine(kingPawn)
        val policy = OpeningPolicy(
            repertoireIds = setOf(kingPawn.id),
            playerColor = OpeningPlayerColor.WHITE,
            maxBookPly = 8,
            allowTranspositions = true
        )

        val transposed = engine.findPolicyOpenings(afterE4E5, gamePly = 20, selectedColor = OpeningPlayerColor.WHITE, policy = policy)
        assertEquals(1, transposed.size)
        assertEquals("g1f3", transposed.single().nextMoveUci)
        assertTrue(transposed.single().transposition)

        val shallowPolicy = policy.copy(maxBookPly = 2)
        assertTrue(engine.findPolicyOpenings(afterE4E5, 20, OpeningPlayerColor.WHITE, shallowPolicy).isEmpty())
        assertTrue(engine.findPolicyOpenings(afterE4E5, 2, OpeningPlayerColor.BLACK, policy).isEmpty())
    }

    @Test fun missingPolicyRootFailsClosedInsteadOfPartiallyApplying() {
        val kingPawn = entry("B00-836", "King's Pawn Game", "King's Pawn Game", listOf("e2e4"))
        val engine = engine(kingPawn)
        val policy = OpeningPolicy(
            repertoireIds = setOf(kingPawn.id, "missing-root"),
            playerColor = OpeningPlayerColor.WHITE,
            maxBookPly = 4
        )
        assertTrue(engine.findPolicyOpenings(initialFen, 0, OpeningPlayerColor.WHITE, policy).isEmpty())
    }

    @Test fun stockfishDoesNotReceiveHumanOpeningPolicy() {
        assertNull(OpeningPolicyResolver.resolve(HumanEloProfile.STOCKFISH, OpeningPlayerColor.WHITE))
        assertNull(OpeningPolicyResolver.resolve(HumanEloProfile.STOCKFISH, OpeningPlayerColor.BLACK))
    }

    private fun fenAfter(vararg moves: String): String {
        val board = Board()
        moves.forEach { uci ->
            check(board.doMove(Move(uci, board.sideToMove), true)) { "Illegal test move: $uci" }
        }
        return board.getFen()
    }

    private fun engine(vararg entries: OpeningEntry) = OpeningSuggestionEngine(
        { entries.toList() },
        { fen ->
            val key = OpeningMatcher.positionKey(fen)
            entries.flatMap { entry ->
                entry.positions.mapIndexedNotNull { index, position ->
                    if (position.fenKey == key) OpeningIndexMatch(entry.id, index, position.nextMoveUci) else null
                }
            }
        }
    )

    private fun entry(id: String, name: String, family: String, moves: List<String>): OpeningEntry {
        val positions = requireNotNull(OpeningPathBuilder.build(moves)) { "Test line must be legal: $moves" }
        return OpeningEntry(
            id = id,
            eco = "C00",
            name = name,
            family = family,
            side = "either",
            uciMoves = moves,
            positions = positions,
            description = "Test repertoire",
            strengths = emptyList(),
            weaknesses = emptyList(),
            strategicGoals = emptyList(),
            typicalPositions = "",
            playingStyle = "",
            complexity = 2,
            recommendedFor = ""
        )
    }
}
