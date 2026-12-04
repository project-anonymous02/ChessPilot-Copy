package com.chesspilot.intelligence

import com.chesspilot.engine.EngineScore
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.move.Move

enum class MateStatus {
    MATE_FOUND, MATE_NOT_FOUND, MATE_UNCONFIRMED, MATE_LINE_CHANGED,
    POSITION_CHECKMATE, POSITION_STALEMATE, NO_LEGAL_MOVES, SEARCH_INCOMPLETE
}

data class MateAssessment(
    val status: MateStatus,
    val distance: Int? = null,
    val principalVariationUci: List<String> = emptyList(),
    val principalVariationLegal: Boolean? = null,
    val terminalResult: String? = null,
    val detail: String = ""
)

/** Separates an engine's mate forecast from a terminal board state. */
class MateIntelligence {
    fun assess(
        fen: String,
        score: EngineScore?,
        principalVariationUci: List<String> = emptyList(),
        searchComplete: Boolean = true
    ): MateAssessment = runCatching {
        val board = Board().apply { loadFromFen(fen) }
        val legalMoves = board.legalMoves()
        when {
            board.isMated -> return MateAssessment(MateStatus.POSITION_CHECKMATE, terminalResult =
                if (board.sideToMove.toString().equals("BLACK", true)) "1-0" else "0-1",
                detail = "Checkmate telah terjadi pada posisi ini")
            board.isStaleMate -> return MateAssessment(MateStatus.POSITION_STALEMATE, terminalResult = "1/2-1/2",
                detail = "Stalemate telah terjadi pada posisi ini")
            legalMoves.isEmpty() -> return MateAssessment(MateStatus.NO_LEGAL_MOVES, detail = "Tidak ada langkah legal")
        }
        if (!searchComplete) return MateAssessment(MateStatus.SEARCH_INCOMPLETE, detail = "Pencarian belum selesai")
        when (score) {
            is EngineScore.Mate -> {
                val mateVerified = validateMateVariation(fen, principalVariationUci)
                MateAssessment(
                    status = if (mateVerified == true) MateStatus.MATE_FOUND else MateStatus.MATE_UNCONFIRMED,
                    distance = score.distance,
                    principalVariationUci = principalVariationUci,
                    principalVariationLegal = mateVerified,
                    detail = if (mateVerified == true) "Variasi berakhir pada checkmate yang tervalidasi" else "Prediksi mate belum terbukti berakhir pada checkmate"
                )
            }
            is EngineScore.Centipawn -> MateAssessment(MateStatus.MATE_NOT_FOUND,
                principalVariationUci = principalVariationUci,
                principalVariationLegal = validateVariation(fen, principalVariationUci),
                detail = "Skor centipawn; tidak ada mate yang dilaporkan")
            null -> MateAssessment(MateStatus.SEARCH_INCOMPLETE, detail = "Skor engine tidak tersedia")
        }
    }.getOrElse { MateAssessment(MateStatus.MATE_UNCONFIRMED, detail = it.message ?: "FEN tidak dapat divalidasi") }

    private fun validateVariation(fen: String, moves: List<String>): Boolean? {
        if (moves.isEmpty()) return null
        return runCatching {
            val board = Board().apply { loadFromFen(fen) }
            moves.all { uci ->
                val legal = board.legalMoves().any { it.toString().equals(uci, true) }
                if (legal) board.doMove(Move(uci, board.sideToMove), true) else false
            }
        }.getOrNull()
    }

    private fun validateMateVariation(fen: String, moves: List<String>): Boolean? {
        if (moves.isEmpty()) return null
        return runCatching {
            val board = Board().apply { loadFromFen(fen) }
            for (uci in moves) {
                if (board.isMated) break
                val legal = board.legalMoves().any { it.toString().equals(uci, true) }
                if (!legal || !board.doMove(Move(uci, board.sideToMove), true)) return@runCatching false
            }
            board.isMated
        }.getOrNull()
    }
}
