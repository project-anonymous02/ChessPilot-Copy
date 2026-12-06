package com.chesspilot.intelligence

import com.chesspilot.chess.ChessRulesResult
import com.chesspilot.chess.ChessRulesValidator
import com.chesspilot.chess.ChessRulesSnapshot
import com.chesspilot.chess.FenParseResult
import com.chesspilot.chess.FenParser
import com.chesspilot.engine.EngineScore
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class ComplexityCategory { LOW, MODERATE, HIGH, VERY_HIGH, CRITICAL }

data class ComplexitySignals(
    val evaluationHistoryCp: List<Int> = emptyList(),
    val multiPvScoresCp: List<Int> = emptyList(),
    val multiPvScores: List<EngineScore> = emptyList(),
    val tacticalThreatCount: Int = 0,
    val kingSafetyRisk: Double = 0.0,
    val forcedVariation: Boolean = false,
    val searchStable: Boolean? = null
)

data class ComplexitySnapshot(
    val category: ComplexityCategory,
    val score: Int,
    val confidence: Double,
    val legalMoveCount: Int,
    val evaluationVolatilityCp: Int,
    val multiPvSpreadCp: Int,
    val materialImbalance: Double,
    val evidence: List<String>,
    val positionKey: String
)

/** Deterministic heuristic. Engine-derived signals are optional and explicitly represented. */
class PositionComplexityAnalyzer {
    fun analyze(
        fen: String,
        signals: ComplexitySignals = ComplexitySignals(),
        rulesSnapshot: ChessRulesSnapshot? = null
    ): ComplexitySnapshot? {
        val position = (FenParser.parse(fen) as? FenParseResult.Valid)?.position ?: return null
        val rules = rulesSnapshot
            ?: (ChessRulesValidator.inspect(fen) as? ChessRulesResult.Valid)?.snapshot
            ?: return null
        val legalMoves = rules.legalMovesUci.size
        val whiteMaterial = position.squares.filterNotNull().filter { it.isUpperCase() }
            .sumOf(::pieceValue)
        val blackMaterial = position.squares.filterNotNull().filter { it.isLowerCase() }
            .sumOf(::pieceValue)
        val totalMaterial = (whiteMaterial + blackMaterial).coerceAtLeast(1)
        val imbalance = abs(whiteMaterial - blackMaterial).toDouble() / totalMaterial
        val volatility = signals.evaluationHistoryCp.zipWithNext { a, b -> abs(a - b) }.maxOrNull() ?: 0
        // Mate scores are ordinal outcomes, not centipawn magnitudes. Exclude
        // them from numerical spread instead of accepting synthetic cp values.
        val numericScores = signals.multiPvScores.mapNotNull { (it as? EngineScore.Centipawn)?.value }
            .ifEmpty { signals.multiPvScoresCp }
        val spread = if (numericScores.size >= 2) {
            (numericScores.maxOrNull()!! - numericScores.minOrNull()!!).coerceAtLeast(0)
        } else 0
        val parts = mutableListOf<String>()
        var score = 0
        val mobility = min(legalMoves, 40) * 0.35
        score += mobility.toInt()
        if (legalMoves >= 30) parts += "legal mobility tinggi"
        val tactical = min(signals.tacticalThreatCount.coerceAtLeast(0), 4) * 7
        score += tactical
        if (tactical > 0) parts += "indikasi taktis: ${signals.tacticalThreatCount}"
        val volatilityScore = min(volatility / 12, 20)
        score += volatilityScore
        if (volatilityScore > 0) parts += "volatilitas evaluasi ${volatility}cp"
        val spreadScore = min(spread / 18, 10)
        score += spreadScore
        if (spreadScore > 0) parts += "sebaran MultiPV ${spread}cp"
        val kingRisk = (signals.kingSafetyRisk.coerceIn(0.0, 1.0) * 15).toInt()
        score += kingRisk
        if (kingRisk > 0) parts += "risiko king safety"
        val imbalanceScore = (imbalance * 10).toInt()
        score += imbalanceScore
        if (imbalanceScore >= 3) parts += "ketidakseimbangan material"
        val forcedVariation = signals.forcedVariation || legalMoves <= 3
        if (forcedVariation) { score += 12; parts += "forced variation" }
        if (signals.searchStable == false) { score += 10; parts += "search belum stabil" }
        score = score.coerceIn(0, 100)
        val category = when {
            score >= 80 -> ComplexityCategory.CRITICAL
            score >= 62 -> ComplexityCategory.VERY_HIGH
            score >= 43 -> ComplexityCategory.HIGH
            score >= 23 -> ComplexityCategory.MODERATE
            else -> ComplexityCategory.LOW
        }
        val availableSignals = 1 +
            (if (signals.evaluationHistoryCp.size >= 2) 1 else 0) +
            (if (numericScores.size >= 2) 1 else 0) +
            (if (signals.tacticalThreatCount > 0) 1 else 0) +
            (if (signals.searchStable != null) 1 else 0)
        val confidence = (0.52 + availableSignals * 0.085).coerceIn(0.52, 0.95)
        if (parts.isEmpty()) parts += "tidak ada sinyal kompleksitas kuat"
        return ComplexitySnapshot(
            category, score, confidence, legalMoves, volatility, spread, imbalance,
            parts, position.toFen()
        )
    }

    private fun pieceValue(piece: Char): Int = when (piece.lowercaseChar()) {
        'p' -> 1; 'n', 'b' -> 3; 'r' -> 5; 'q' -> 9; else -> 0
    }
}
