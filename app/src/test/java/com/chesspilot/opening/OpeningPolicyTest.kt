package com.chesspilot.opening

import com.chesspilot.automation.human.HumanEloProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningPolicyTest {
    private val afterE4E5 = "rnbqkbnr/pppp1ppp/8/4p3/4P3/8/PPPP1PPP/RNBQKBNR w KQkq - 0 2"

    @Test fun elo100HasOnlyOneShortKingsPawnRepertoire() {
        val policy = OpeningPolicyResolver.resolve(HumanEloProfile.ELO_100, OpeningPlayerColor.WHITE)!!
        assertEquals(setOf("B00-836"), policy.repertoireIds)
        assertEquals(1, policy.maxPly)
        assertFalse(policy.allowTranspositions)
    }

    @Test fun whiteAndBlackReceiveColorAppropriateRepertoireRoots() {
        val white = OpeningPolicyResolver.resolve(HumanEloProfile.ELO_1000, OpeningPlayerColor.WHITE)!!
        val black = OpeningPolicyResolver.resolve(HumanEloProfile.ELO_1000, OpeningPlayerColor.BLACK)!!
        assertEquals(setOf("B00-836", "A09-270"), white.repertoireIds)
        assertEquals(setOf("B10-1085", "B20-1195"), black.repertoireIds)
    }

    @Test fun stockfishDoesNotReceiveHumanOpeningPolicy() {
        assertNull(OpeningPolicyResolver.resolve(HumanEloProfile.STOCKFISH, OpeningPlayerColor.WHITE))
    }

    @Test fun policyFiltersByCatalogRootFamilyAndBookDepth() {
        val root = entry("B00-836", "King's Pawn Game", "King's Pawn Game")
        val variant = entry("C20-1821", "King's Pawn Game: Open Game", "King's Pawn Game")
        val unrelated = entry("A09-270", "Réti Opening", "Réti Opening")
        val engine = OpeningSuggestionEngine(
            { listOf(root, variant, unrelated) },
            { listOf(
                OpeningIndexMatch(variant.id, 2, "g1f3"),
                OpeningIndexMatch(unrelated.id, 2, "d2d4")
            ) }
        )
        val policy = OpeningPolicy(setOf(root.id), maxPly = 4)
        val suggestions = engine.findPolicyOpenings(afterE4E5, 2, OpeningPlayerColor.WHITE, policy)
        assertEquals(listOf(variant.id), suggestions.map { it.entry.id })
        assertTrue(engine.findPolicyOpenings(afterE4E5, 5, OpeningPlayerColor.WHITE, policy).isEmpty())
    }

    private fun entry(id: String, name: String, family: String) = OpeningEntry(
        id, "C00", name, family, "either", emptyList(), emptyList(),
        "", emptyList(), emptyList(), emptyList(), "", "", 2, ""
    )
}
