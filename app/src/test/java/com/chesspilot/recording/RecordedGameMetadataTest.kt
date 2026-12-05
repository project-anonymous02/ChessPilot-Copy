package com.chesspilot.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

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

    @Test fun deviationIsMarkedOnlyOnceAfterLeavingTheSelectedOpening() {
        val first = RecordedMove(
            1, "Black", "d5", "d7d5", "fen-1", 100L,
            opening = RecordedOpeningMoveMetadata(wasDeviation = true)
        )
        assertEquals(
            true,
            RecordedOpeningMovePolicy.isFirstDeviation(
                openingActive = true,
                openingState = "DEVIATED",
                isBookMove = false,
                previousMoves = emptyList()
            )
        )
        assertEquals(
            false,
            RecordedOpeningMovePolicy.isFirstDeviation(
                openingActive = true,
                openingState = "DEVIATED",
                isBookMove = false,
                previousMoves = listOf(first)
            )
        )
        assertEquals(
            false,
            RecordedOpeningMovePolicy.isFirstDeviation(
                openingActive = true,
                openingState = "DEVIATED",
                isBookMove = true,
                previousMoves = emptyList()
            )
        )
        assertEquals(
            false,
            RecordedOpeningMovePolicy.isFirstDeviation(
                openingActive = false,
                openingState = "DEVIATED",
                isBookMove = false,
                previousMoves = emptyList()
            )
        )
    }

    @Test fun moveFenBeforeDefaultsForLegacyRecords() {
        val move = RecordedMove(1, "White", "e4", "e2e4", "fen-after", 100L)
        assertEquals("", move.fenBefore)
    }

    @Test fun corruptArchiveMoveStructureIsRejectedInsteadOfSilentlyDropped() {
        assertTrue(runCatching { GameArchiveIntegrity.missingMovesArray() }.exceptionOrNull() is IOException)
        assertTrue(runCatching { GameArchiveIntegrity.invalidMoveObject(2) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { GameArchiveIntegrity.requiredMoveField(1, "UCI", "") }.exceptionOrNull() is IOException)
        assertTrue(runCatching { GameArchiveIntegrity.requiredMoveField(1, "fenAfter", "   ") }.exceptionOrNull() is IOException)
        assertEquals("e2e4", GameArchiveIntegrity.requiredMoveField(1, "UCI", "e2e4"))
    }

    @Test fun localSimulationSourceIsDistinct() {
        assertEquals("LOCAL_SIMULATION", RecordedGame.SOURCE_LOCAL_SIMULATION)
        assertEquals("LIVE_BOARD", RecordedGame.SOURCE_LIVE)
    }
}
