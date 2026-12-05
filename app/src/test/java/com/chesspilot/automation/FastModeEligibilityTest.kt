package com.chesspilot.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FastModeEligibilityTest {
    private fun resolve(
        engine: Boolean = true,
        autoMove: Boolean = true,
        human: Boolean = false,
        opening: Boolean = false,
        budgetSeconds: Int = 0
    ) = FastModeEligibility.resolve(engine, autoMove, human, opening, budgetSeconds)

    @Test fun allRequiredConditionsAllowFastMode() {
        assertTrue(resolve().allowed)
    }

    @Test fun everyConflictingFeatureBlocksFastMode() {
        assertFalse(resolve(engine = false).allowed)
        assertFalse(resolve(autoMove = false).allowed)
        assertFalse(resolve(human = true).allowed)
        assertFalse(resolve(opening = true).allowed)
        assertFalse(resolve(budgetSeconds = 1).allowed)
    }

    @Test fun zeroMinutesIsExactRequirement() {
        assertTrue(resolve(budgetSeconds = 0).allowed)
        assertFalse(resolve(budgetSeconds = 30).allowed)
    }

    @Test fun firstBlockingReasonIsDeterministic() {
        assertEquals("Engine tidak aktif", resolve(engine = false, human = true).reason)
        assertEquals("Auto Move harus ON", resolve(autoMove = false).reason)
        assertEquals("Human Mode harus OFF", resolve(human = true).reason)
        assertEquals("Opening Picker harus OFF", resolve(opening = true).reason)
        assertEquals("Time Budget harus 0 menit", resolve(budgetSeconds = 300).reason)
    }
}
