package com.chesspilot.intelligence

import com.chesspilot.chess.ChessRulesResult
import com.chesspilot.chess.ChessRulesValidator

data class HumanModeBenchmarkPosition(
    val id: String,
    val phase: GamePhase3,
    val fen: String,
    val tactical: Boolean
)

/** Small deterministic smoke suite with one representative position per product phase. */
object HumanModeBenchmarkSuite {
    val positions = listOf(
        HumanModeBenchmarkPosition(
            "opening-start", GamePhase3.AWAL_GAME,
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1", false
        ),
        HumanModeBenchmarkPosition(
            "medium-development", GamePhase3.MEDIUM_GAME,
            "r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3", false
        ),
        HumanModeBenchmarkPosition(
            "middlegame-queens-on", GamePhase3.PERTENGAHAN_GAME,
            "r2q1rk1/pp2bppp/2n1pn2/2pp4/3P4/2PBPN2/PP3PPP/RNBQ1RK1 w - - 0 25", true
        ),
        HumanModeBenchmarkPosition(
            "late-transition-queens-off", GamePhase3.PERTENGAHAN_AKHIR_GAME,
            "r3k2r/pp3ppp/2n1b3/3p4/3P4/2N1B3/PP3PPP/R3K2R w KQkq - 0 20", false
        ),
        HumanModeBenchmarkPosition(
            "well-game-rook-minor", GamePhase3.WELL_GAME,
            "4k2r/pp6/2n5/8/8/2N5/PP6/4K2R w - - 0 40", true
        ),
        HumanModeBenchmarkPosition(
            "endgame-rook-pawn", GamePhase3.END_GAME,
            "4k3/8/8/8/8/8/4P3/4K2R w - - 0 40", false
        )
    )

    fun validated(): List<HumanModeBenchmarkPosition> = positions.filter {
        ChessRulesValidator.inspect(it.fen) is ChessRulesResult.Valid &&
            GamePhaseIntelligence().detect(it.fen)?.phase == it.phase
    }
}
