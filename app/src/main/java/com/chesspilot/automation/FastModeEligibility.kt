package com.chesspilot.automation

data class FastModeEligibilityResult(
    val allowed: Boolean,
    val reason: String
)

/** Central policy for the mutually exclusive ultra-fast engine mode. */
object FastModeEligibility {
    fun resolve(
        engineActive: Boolean,
        autoMoveEnabled: Boolean,
        humanModeEnabled: Boolean,
        openingPickerEnabled: Boolean,
        timeBudgetSeconds: Int
    ): FastModeEligibilityResult {
        val reason = when {
            !engineActive -> "Engine tidak aktif"
            !autoMoveEnabled -> "Auto Move harus ON"
            humanModeEnabled -> "Human Mode harus OFF"
            openingPickerEnabled -> "Opening Picker harus OFF"
            timeBudgetSeconds != 0 -> "Time Budget harus 0 menit"
            else -> null
        }
        return FastModeEligibilityResult(reason == null, reason ?: "Siap digunakan")
    }
}
