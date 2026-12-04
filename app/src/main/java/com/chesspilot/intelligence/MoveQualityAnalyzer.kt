package com.chesspilot.intelligence

import com.chesspilot.engine.EngineScore

enum class MoveQuality { BEST, EXCELLENT, GOOD, INACCURACY, MISTAKE, BLUNDER, BRILLIANT, UNCLASSIFIED }

data class MoveQualityThresholds(
    val excellentLossCp: Int = 10,
    val goodLossCp: Int = 30,
    val inaccuracyLossCp: Int = 80,
    val mistakeLossCp: Int = 150
) {
    init {
        require(excellentLossCp >= 0)
        require(goodLossCp >= excellentLossCp)
        require(inaccuracyLossCp >= goodLossCp)
        require(mistakeLossCp >= inaccuracyLossCp)
    }
}

data class MoveQualityAssessment(
    val quality: MoveQuality,
    val centipawnLoss: Int?,
    val playedMoveUci: String,
    val bestMoveUci: String?,
    val evidence: String,
    val confidence: Double
)

/** Scores are compared from the mover's perspective; mate scores stay typed and are not fabricated as cp. */
class MoveQualityAnalyzer(private val thresholds: MoveQualityThresholds = MoveQualityThresholds()) {
    fun classify(
        playedMoveUci: String,
        bestMoveUci: String?,
        beforeScore: EngineScore?,
        afterScore: EngineScore?,
        tacticalBrillianceValidated: Boolean = false
    ): MoveQualityAssessment {
        if (playedMoveUci.isBlank() || beforeScore == null || afterScore == null) {
            return MoveQualityAssessment(MoveQuality.UNCLASSIFIED, null, playedMoveUci, bestMoveUci,
                "Data evaluasi tidak lengkap", 0.0)
        }
        if (tacticalBrillianceValidated) {
            return MoveQualityAssessment(
                MoveQuality.BRILLIANT, null, playedMoveUci, bestMoveUci,
                "Pengorbanan material diverifikasi oleh balasan engine dan retensi expected-score", 0.92
            )
        }
        if (playedMoveUci.equals(bestMoveUci, true)) {
            return MoveQualityAssessment(MoveQuality.BEST, 0, playedMoveUci, bestMoveUci,
                "Langkah sama dengan kandidat terbaik", 0.95)
        }
        val loss = when {
            beforeScore is EngineScore.Centipawn && afterScore is EngineScore.Centipawn ->
                (beforeScore.value + afterScore.value).coerceAtLeast(0)
            else -> return MoveQualityAssessment(
                MoveQuality.UNCLASSIFIED, null, playedMoveUci, bestMoveUci,
                "Skor mate memerlukan pembanding jarak mate khusus; tidak dikonversi ke centipawn", 0.0
            )
        }
        val quality = when {
            loss <= thresholds.excellentLossCp -> MoveQuality.EXCELLENT
            loss <= thresholds.goodLossCp -> MoveQuality.GOOD
            loss <= thresholds.inaccuracyLossCp -> MoveQuality.INACCURACY
            loss <= thresholds.mistakeLossCp -> MoveQuality.MISTAKE
            else -> MoveQuality.BLUNDER
        }
        return MoveQualityAssessment(quality, loss, playedMoveUci, bestMoveUci,
            "Estimasi kehilangan evaluasi: ${loss}cp; ambang bersifat konfigurasi awal", 0.65)
    }
}
