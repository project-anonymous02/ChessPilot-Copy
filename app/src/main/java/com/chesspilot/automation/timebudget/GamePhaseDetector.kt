package com.chesspilot.automation.timebudget

enum class GamePhase(
    val weight: Double,
    val displayName: String
) {
    OPENING(0.85, "Opening"),
    MIDDLEGAME(1.0, "Middlegame"),
    ENDGAME(1.15, "Endgame")
}

/**
 * Lightweight FEN material heuristic. It deliberately does not claim to
 * evaluate position strength or prove that a game is in a particular phase.
 */
class GamePhaseDetector {
    fun detect(fen: String): GamePhase? {
        val fields = fen.trim().split(Regex("\\s+"))
        if (fields.size != 6) return null

        val ranks = fields[0].split("/")
        if (ranks.size != 8) return null

        var queens = 0
        var rooks = 0
        var minorPieces = 0

        for (rank in ranks) {
            var fileCount = 0
            for (piece in rank) {
                when {
                    piece in '1'..'8' -> fileCount += piece.digitToInt()
                    piece in "pnbrqkPNBRQK" -> {
                        fileCount++
                        when (piece.lowercaseChar()) {
                            'q' -> queens++
                            'r' -> rooks++
                            'b', 'n' -> minorPieces++
                        }
                    }
                    else -> return null
                }
                if (fileCount > 8) return null
            }
            if (fileCount != 8) return null
        }

        val fullmoveNumber = fields[5].toIntOrNull()?.takeIf { it >= 1 } ?: return null
        val materialPhaseScore = queens * 4 + rooks * 2 + minorPieces

        return when {
            materialPhaseScore <= 6 -> GamePhase.ENDGAME
            fullmoveNumber <= 10 && materialPhaseScore >= 18 -> GamePhase.OPENING
            else -> GamePhase.MIDDLEGAME
        }
    }
}
