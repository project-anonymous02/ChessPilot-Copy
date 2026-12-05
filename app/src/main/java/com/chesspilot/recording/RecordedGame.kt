package com.chesspilot.recording

data class RecordedAnalysisMetadata(
    val phase: String? = null,
    val complexity: String? = null,
    val budgetAllocatedMs: Long? = null,
    val budgetConsumedMs: Long? = null,
    val engineScore: String? = null,
    val mateDistance: Int? = null,
    val searchDepth: Int? = null,
    val humanMode: String? = null,
    /** True only when the recorded move was played by the selected Human Mode side. */
    val humanModeControlled: Boolean? = null,
    val eventIds: List<String> = emptyList(),
    val moveQuality: String? = null,
    val bestMoveUci: String? = null,
    val centipawnLoss: Int? = null,
    val accuracyContribution: Double? = null,
    val missedWin: Boolean? = null,
    val missedMate: Boolean? = null,
    val reviewLabel: String? = null
)

data class RecordedOpeningMetadata(
    val selectedOpeningId: String? = null,
    val selectedOpeningName: String? = null,
    val actualOpeningName: String? = null,
    val eco: String? = null,
    val variation: String? = null,
    val state: String = "NOT_STARTED",
    val lastMatchingPly: Int? = null,
    val manuallyCancelled: Boolean = false,
    val actualOpeningId: String? = null,
    val openingPolicy: String? = null,
    val selectionMode: String? = null
)

data class RecordedOpeningMoveMetadata(
    val openingId: String? = null,
    val openingName: String? = null,
    val variationId: String? = null,
    val variationName: String? = null,
    val isBookMove: Boolean = false,
    val wasDeviation: Boolean = false
)

/** Keeps the deviation marker on the first move that actually leaves a locked repertoire. */
object RecordedOpeningMovePolicy {
    fun isFirstDeviation(
        openingActive: Boolean,
        openingState: String,
        isBookMove: Boolean,
        previousMoves: List<RecordedMove>
    ): Boolean = openingActive && openingState == "DEVIATED" && !isBookMove &&
        previousMoves.none { it.opening?.wasDeviation == true }
}

data class RecordedMove(
    val ply: Int,
    val side: String,
    val san: String,
    val uci: String,
    val fenAfter: String,
    val timestampMs: Long,
    val analysis: RecordedAnalysisMetadata? = null,
    val fenBefore: String = "",
    val opening: RecordedOpeningMoveMetadata? = null
)

data class RecordedGame(
    val id: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val initialFen: String,
    val moves: List<RecordedMove>,
    val whitePlayer: String = "",
    val blackPlayer: String = "",
    val result: String = "*",
    val terminationReason: String = "",
    val durationMs: Long = 0L,
    val recordingStatus: String = STATUS_RECORDING,
    val source: String = SOURCE_LIVE,
    val humanModeElo: String? = null,
    val opening: RecordedOpeningMetadata? = null
) {
    val moveCount: Int get() = moves.size
    val finalFen: String get() = moves.lastOrNull()?.fenAfter ?: initialFen

    companion object {
        const val STATUS_RECORDING = "RECORDING"
        const val STATUS_COMPLETED = "COMPLETED"
        const val STATUS_INTERRUPTED = "INTERRUPTED"
        const val SOURCE_LIVE = "LIVE_BOARD"
        const val SOURCE_LOCAL_SIMULATION = "LOCAL_SIMULATION"
    }
}
