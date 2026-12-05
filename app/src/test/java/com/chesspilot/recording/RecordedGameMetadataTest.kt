package com.chesspilot.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordedGameMetadataTest {
    @Test fun legacyMoveDefaultsToNoAnalysisMetadata() {
        val move = RecordedMove(1, "White", "e4", "e2e4", "fen", 100L)
        assertNull(move.analysis)
    }

    @Test fun legacyGameDefaultsToLiveBoardSource() {
        val game = RecordedGame("id", 1L, 1L, "fen", emptyList())
        assertEquals(RecordedGame.SOURCE_LIVE, game.source)
    }

    @Test fun openingAndHumanModeMetadataDefaultSafelyForLegacyGames() {
        val game = RecordedGame("legacy", 1L, 1L, "fen", emptyList())
        assertNull(game.humanModeElo)
        assertNull(game.opening)
    }

    @Test fun legacyMovesDefaultToNoOpeningMoveMetadata() {
        val move = RecordedMove(1, "White", "e4", "e2e4", "fen-after", 100L)
        assertNull(move.opening)
    }

    @Test fun legacyOpeningMetadataDefaultsToNoAutomaticPolicy() {
        val opening = RecordedOpeningMetadata(selectedOpeningId = "B00-836")
        assertNull(opening.actualOpeningId)
        assertNull(opening.openingPolicy)
        assertNull(opening.selectionMode)
    }

    @Test fun openingMoveMetadataKeepsBookAndDeviationAsSeparateFlags() {
        val metadata = RecordedOpeningMoveMetadata(
            openingId = "B00-836",
            openingName = "King's Pawn Game",
            variationId = "C20-1821",
            variationName = "King's Pawn Game: Open Game",
            isBookMove = true,
            wasDeviation = false
        )
        assertEquals(true, metadata.isBookMove)
        assertEquals(false, metadata.wasDeviation)
    }

    @Test fun moveFenBeforeDefaultsForLegacyRecords() {
        val move = RecordedMove(1, "White", "e4", "e2e4", "fen-after", 100L)
        assertEquals("", move.fenBefore)
    }

    @Test fun localSimulationSourceIsDistinct() {
        assertEquals("LOCAL_SIMULATION", RecordedGame.SOURCE_LOCAL_SIMULATION)
        assertEquals("LIVE_BOARD", RecordedGame.SOURCE_LIVE)
    }
}
