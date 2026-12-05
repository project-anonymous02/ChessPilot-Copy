package com.chesspilot.intelligence

import com.chesspilot.engine.EngineScore
import com.chesspilot.engine.ScorePerspective
import com.github.bhlangonijr.chesslib.Side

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

/** Live move classifier. Both evaluations are normalized to the mover before loss is calculated. */
class MoveQualityAnalyzer(private val thresholds: MoveQualityThresholds = MoveQualityThresholds()) {
    fun classify(
        playedMoveUci: String,
        bestMoveUci: String?,
        beforeScore: EngineScore?,
        afterScore: EngineScore?,
        tacticalBrillianceValidated: Boolean = false,
        beforePerspective: ScorePerspective = ScorePerspective.SIDE_TO_MOVE,
        afterPerspective: ScorePerspective = ScorePerspective.SIDE_TO_MOVE,
        beforeFen: String? = null,
        afterFen: String? = null,
        mover: Side? = beforeFen?.let(MoveScoreNormalizer::sideToMove)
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
        val actualMover = mover ?: return MoveQualityAssessment(
            MoveQuality.UNCLASSIFIED, null, playedMoveUci, bestMoveUci,
            "Warna pemain tidak dapat ditentukan dari FEN", 0.0
        )
        val beforePosition = beforeFen ?: return MoveQualityAssessment(
            MoveQuality.UNCLASSIFIED, null, playedMoveUci, bestMoveUci,
            "FEN sebelum langkah diperlukan untuk normalisasi skor", 0.0
        )
        val afterPosition = afterFen ?: return MoveQualityAssessment(
            MoveQuality.UNCLASSIFIED, null, playedMoveUci, bestMoveUci,
            "FEN setelah langkah diperlukan untuk normalisasi skor", 0.0
        )
        val beforeMover = MoveScoreNormalizer.toMoverPerspective(beforeScore, beforePerspective, beforePosition, actualMover)
        val afterMover = MoveScoreNormalizer.toMoverPerspective(afterScore, afterPerspective, afterPosition, actualMover)
        if (beforeMover == null || afterMover == null) {
            return MoveQualityAssessment(MoveQuality.UNCLASSIFIED, null, playedMoveUci, bestMoveUci,
                "Perspektif evaluasi tidak dapat dinormalisasi", 0.0)
        }
        MoveScoreNormalizer.mateLossQuality(beforeMover, afterMover)?.let { mateQuality ->
            return MoveQualityAssessment(mateQuality, null, playedMoveUci, bestMoveUci,
                "Evaluasi mate menunjukkan pemain kehilangan mate paksa atau menerima mate", 0.9)
        }
        val loss = MoveScoreNormalizer.centipawnLoss(beforeMover, afterMover)
            ?: return MoveQualityAssessment(MoveQuality.UNCLASSIFIED, null, playedMoveUci, bestMoveUci,
                "Skor mate tidak dikonversi menjadi centipawn; bukti tidak cukup untuk klasifikasi", 0.0)
        val quality = when {
            loss <= thresholds.excellentLossCp -> MoveQuality.EXCELLENT
            loss <= thresholds.goodLossCp -> MoveQuality.GOOD
            loss <= thresholds.inaccuracyLossCp -> MoveQuality.INACCURACY
            loss <= thresholds.mistakeLossCp -> MoveQuality.MISTAKE
            else -> MoveQuality.BLUNDER
        }
        return MoveQualityAssessment(quality, loss, playedMoveUci, bestMoveUci,
            "Kehilangan evaluasi dari perspektif pemain: ${loss}cp", 0.85)
    }
}
