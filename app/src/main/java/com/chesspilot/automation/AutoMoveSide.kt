package com.chesspilot.automation

enum class AutoMoveSide(
    val preferenceValue: String,
    val label: String,
    val fenTurn: String?
) {
    WHITE("white", "Putih", "w"),
    BLACK("black", "Hitam", "b"),
    IGNORE("ignore", "Abaikan Bidak", null);

    companion object {
        fun fromPreference(value: String?): AutoMoveSide =
            values().firstOrNull { it.preferenceValue == value } ?: WHITE
    }
}

/** Reads the side-to-move field from a complete FEN and applies the selected-side filter. */
object AutoMoveTurnDetector {
    fun sideToMove(fen: String): String? {
        val fields = fen.trim().split(Regex("\\s+"))
        if (fields.size != 6) return null
        return fields[1].takeIf { it == "w" || it == "b" }
    }

    fun shouldEngineMove(fen: String, selectedSide: AutoMoveSide): Boolean {
        val turn = sideToMove(fen) ?: return false
        return selectedSide == AutoMoveSide.IGNORE || selectedSide.fenTurn == turn
    }
}
