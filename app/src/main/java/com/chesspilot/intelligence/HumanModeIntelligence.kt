package com.chesspilot.intelligence

import com.chesspilot.automation.human.HumanEloProfile

/** Benchmark inputs are measured outcomes, not claims that a preset is certified Elo. */
data class HumanModeObservation(
    val phase: GamePhase3,
    val tacticalPosition: Boolean,
    val selectedMoveWasBest: Boolean,
    val centipawnLoss: Int?,
    val selectedRank: Int?,
    val repeatedPositionKey: String,
    val selectedMoveUci: String
)

data class PhaseBenchmark(
    val samples: Int,
    val bestMoveRate: Double,
    val meanCentipawnLoss: Double,
    val tacticalBestMoveRate: Double,
    val positionalBestMoveRate: Double
)

data class HumanModeBenchmarkResult(
    val profile: HumanEloProfile,
    val phases: Map<GamePhase3, PhaseBenchmark>,
    val consistencyRate: Double,
    val reproducibilityRate: Double,
    val calibrated: Boolean = false
)

class HumanModeIntelligence(private val profile: HumanEloProfile) {
    private val observations = mutableListOf<HumanModeObservation>()

    @Synchronized fun record(observation: HumanModeObservation) { observations += observation }

    /** Records a result produced by running a fixed suite position through the existing engine/profile selector. */
    @Synchronized
    fun recordBenchmarkOutcome(
        positionId: String,
        selectedMoveUci: String,
        engineBestMoveUci: String,
        centipawnLoss: Int?,
        selectedRank: Int?
    ): Boolean {
        val position = HumanModeBenchmarkSuite.validated().firstOrNull { it.id == positionId } ?: return false
        observations += HumanModeObservation(
            phase = position.phase,
            tacticalPosition = position.tactical,
            selectedMoveWasBest = selectedMoveUci.equals(engineBestMoveUci, true),
            centipawnLoss = centipawnLoss,
            selectedRank = selectedRank,
            repeatedPositionKey = position.fen,
            selectedMoveUci = selectedMoveUci
        )
        return true
    }

    @Synchronized
    fun benchmark(): HumanModeBenchmarkResult {
        val phaseResults = GamePhase3.values().associateWith { phase ->
            val items = observations.filter { it.phase == phase }
            val tactical = items.filter { it.tacticalPosition }
            val positional = items.filterNot { it.tacticalPosition }
            fun rate(values: List<HumanModeObservation>) =
                if (values.isEmpty()) 0.0 else values.count { it.selectedMoveWasBest }.toDouble() / values.size
            PhaseBenchmark(
                samples = items.size,
                bestMoveRate = rate(items),
                meanCentipawnLoss = items.mapNotNull { it.centipawnLoss }.average().takeIf { it.isFinite() } ?: 0.0,
                tacticalBestMoveRate = rate(tactical),
                positionalBestMoveRate = rate(positional)
            )
        }
        val byPosition = observations.groupBy { it.repeatedPositionKey }
        val repeated = byPosition.values.filter { it.size > 1 }
        val reproducibility = if (repeated.isEmpty()) 0.0 else repeated.count { group ->
            group.map { it.selectedMoveUci }.distinct().size == 1
        }.toDouble() / repeated.size
        val consistency = if (observations.isEmpty()) 0.0 else {
            val ranks = observations.mapNotNull { it.selectedRank }
            if (ranks.size < 2) 1.0 else 1.0 / (1.0 + (ranks.maxOrNull()!! - ranks.minOrNull()!!).toDouble())
        }
        return HumanModeBenchmarkResult(profile, phaseResults, consistency, reproducibility, calibrated = false)
    }

    @Synchronized fun clear() { observations.clear() }
}
