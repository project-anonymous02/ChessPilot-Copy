package com.chesspilot.intelligence

import com.chesspilot.engine.EngineAnalysis
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchResultManagerTest {
    @Test fun staleGenerationCannotOverwriteNewerPosition() {
        val manager = SearchResultManager()
        val old = manager.begin("fen-a")
        val current = manager.begin("fen-b")
        val analysis = EngineAnalysis("e2e4", null, 10, "cp 20", listOf("e2e4"))
        assertFalse(manager.accept(old, "fen-a", analysis))
        assertTrue(manager.accept(current, "fen-b", analysis))
        assertTrue(manager.latestFor("fen-b") != null)
    }
}
