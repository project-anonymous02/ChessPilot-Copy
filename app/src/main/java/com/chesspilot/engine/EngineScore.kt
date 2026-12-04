package com.chesspilot.engine

/** UCI score without collapsing forced-mate distances into fake centipawns. */
sealed interface EngineScore {
    data class Centipawn(val value: Int) : EngineScore
    data class Mate(val distance: Int) : EngineScore
}

enum class ScorePerspective { SIDE_TO_MOVE, WHITE, BLACK }
