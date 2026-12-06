package com.chesspilot.intelligence

import com.chesspilot.chess.ChessRulesResult
import com.chesspilot.chess.ChessRulesValidator
import com.chesspilot.chess.ChessRulesSnapshot
import com.chesspilot.chess.FenParseResult
import com.chesspilot.chess.FenParser

/** Six ChessPilot phases. WELL_GAME is a product label, not a FIDE phase. */
enum class GamePhase3(
    val label: String,
    val minBudgetMs: Long,
    val maxBudgetMs: Long
) {
    AWAL_GAME("AWAL GAME", 2_000, 9_000),
    MEDIUM_GAME("MEDIUM GAME", 4_000, 8_000),
    PERTENGAHAN_GAME("PERTENGAHAN GAME", 3_000, 120_000),
    PERTENGAHAN_AKHIR_GAME("PERTENGAHAN-AKHIR GAME", 2_000, 120_000),
    WELL_GAME("WELL GAME", 1_000, 60_000),
    END_GAME("END GAME", 2_000, 120_000)
}

data class PhaseEvidence(
    val fullmoveNumber: Int,
    val totalPieces: Int,
    val nonKingPieces: Int,
    val materialPoints: Int,
    val queens: Int,
    val rooks: Int,
    val developedMinorPieces: Int,
    val advancedPawns: Int,
    val legalMoveCount: Int
)

data class GamePhaseSnapshot(
    val phase: GamePhase3,
    val confidence: Double,
    val evidence: PhaseEvidence,
    val previousPhase: GamePhase3?,
    val transitioned: Boolean
)

/** Position-based classifier with confidence gating and transition hysteresis. */
class GamePhaseIntelligence(
    private val transitionConfidence: Double = 0.68,
    private val regressionConfidence: Double = 0.84
) {
    private var currentPhase: GamePhase3? = null

    init {
        require(transitionConfidence in 0.0..1.0)
        require(regressionConfidence in transitionConfidence..1.0)
    }

    @Synchronized
    fun detect(fen: String, rulesSnapshot: ChessRulesSnapshot? = null): GamePhaseSnapshot? {
        val parsed = (FenParser.parse(fen) as? FenParseResult.Valid)?.position ?: return null
        val rules = rulesSnapshot
            ?: (ChessRulesValidator.inspect(fen) as? ChessRulesResult.Valid)?.snapshot
            ?: return null
        val pieces = parsed.squares.mapIndexedNotNull { index, piece -> piece?.let { index to it } }
        val nonKings = pieces.filter { it.second.lowercaseChar() != 'k' }
        val queens = pieces.count { it.second.lowercaseChar() == 'q' }
        val rooks = pieces.count { it.second.lowercaseChar() == 'r' }
        val material = nonKings.fold(0) { total, entry ->
            total + when (entry.second.lowercaseChar()) {
                'p' -> 1
                'n', 'b' -> 3
                'r' -> 5
                'q' -> 9
                else -> 0
            }
        }
        val developed = pieces.count { (index, p) ->
            val rank = 8 - index / 8
            val file = index % 8
            when (p) {
                'N', 'B' -> rank != 1 || file !in setOf(1, 2, 5, 6)
                'n', 'b' -> rank != 8 || file !in setOf(1, 2, 5, 6)
                else -> false
            }
        }
        val advancedPawns = pieces.count { (index, p) ->
            val rank = 8 - index / 8
            (p == 'P' && rank >= 4) || (p == 'p' && rank <= 5)
        }
        val evidence = PhaseEvidence(
            fullmoveNumber = parsed.fullmoveNumber,
            totalPieces = pieces.size,
            nonKingPieces = nonKings.size,
            materialPoints = material,
            queens = queens,
            rooks = rooks,
            developedMinorPieces = developed,
            advancedPawns = advancedPawns,
            legalMoveCount = rules.legalMovesUci.size
        )
        val candidate = classify(evidence)
        val previous = currentPhase
        val selected = when {
            previous == null || previous == candidate.first -> candidate.first
            candidate.first.ordinal < previous.ordinal && candidate.second < regressionConfidence -> previous
            candidate.second < transitionConfidence -> previous
            else -> candidate.first
        }
        currentPhase = selected
        return GamePhaseSnapshot(
            phase = selected,
            confidence = if (selected == candidate.first) candidate.second else 1.0 - candidate.second,
            evidence = evidence,
            previousPhase = previous,
            transitioned = previous != null && previous != selected
        )
    }

    @Synchronized
    fun reset() { currentPhase = null }

    @Synchronized
    fun current(): GamePhase3? = currentPhase

    private fun classify(e: PhaseEvidence): Pair<GamePhase3, Double> = when {
        e.nonKingPieces <= 7 || e.materialPoints <= 14 -> GamePhase3.END_GAME to 0.94
        e.queens == 0 && e.nonKingPieces <= 13 -> GamePhase3.WELL_GAME to 0.88
        e.queens == 0 && e.nonKingPieces <= 18 -> GamePhase3.PERTENGAHAN_AKHIR_GAME to 0.86
        e.queens < 2 && e.materialPoints <= 52 -> GamePhase3.PERTENGAHAN_AKHIR_GAME to 0.79
        e.fullmoveNumber <= 10 && e.queens == 2 && e.developedMinorPieces <= 1 -> GamePhase3.AWAL_GAME to 0.92
        e.fullmoveNumber <= 18 && e.queens == 2 && e.developedMinorPieces >= 2 -> GamePhase3.MEDIUM_GAME to 0.78
        e.queens > 0 -> GamePhase3.PERTENGAHAN_GAME to 0.84
        else -> GamePhase3.PERTENGAHAN_AKHIR_GAME to 0.70
    }
}
