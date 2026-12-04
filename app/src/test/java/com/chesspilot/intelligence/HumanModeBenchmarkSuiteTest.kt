package com.chesspilot.intelligence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HumanModeBenchmarkSuiteTest {
    @Test fun fixedSuiteContainsOneValidatedPositionForEveryPhase() {
        val validated = HumanModeBenchmarkSuite.validated()
        assertEquals(6, validated.size)
        assertEquals(GamePhase3.values().toSet(), validated.map { it.phase }.toSet())
        assertTrue(validated.all { it.id.isNotBlank() && it.fen.isNotBlank() })
    }
}
