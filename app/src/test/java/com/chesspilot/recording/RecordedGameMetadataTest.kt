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

    @Test fun moveFenBeforeDefaultsForLegacyRecords() {
        val move = RecordedMove(1, "White", "e4", "e2e4", "fen-after", 100L)
        assertEquals("", move.fenBefore)
    }

    @Test fun localSimulationSourceIsDistinct() {
        assertEquals("LOCAL_SIMULATION", RecordedGame.SOURCE_LOCAL_SIMULATION)
        assertEquals("LIVE_BOARD", RecordedGame.SOURCE_LIVE)
    }
}
