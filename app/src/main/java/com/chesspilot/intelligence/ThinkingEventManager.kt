package com.chesspilot.intelligence

import java.util.UUID

enum class ThinkingEventType {
    BRILLIANT_MOVE, CRITICAL_POSITION, FORCED_MATE, DEFENSIVE_POSITION,
    TACTICAL_OPPORTUNITY, UNEXPECTED_EVALUATION, UNEXPECTED_MOVE,
    DEFENSIVE_RESOURCE, QUIET_IMPROVEMENT, MISTAKE_RECOVERY, SIMPLIFICATION,
    ENDGAME_TRANSITION, SEARCH_RECOVERY, GAME_TERMINATION
}

enum class ThinkingEventStatus {
    DETECTED, VALIDATING, CONFIRMED, REJECTED, PLAYBACK_PENDING, PLAYING,
    COMPLETED, CANCELLED, SUPERSEDED, FAILED
}

data class ThinkingEvent(
    val id: String,
    val gameId: String,
    val moveIndex: Int,
    val positionFen: String,
    val type: ThinkingEventType,
    val priority: Int,
    val triggerReason: String,
    val analysisEvidence: Map<String, String>,
    val timestampMs: Long,
    val status: ThinkingEventStatus = ThinkingEventStatus.DETECTED
)

data class EventObservation(
    val gameId: String,
    val moveIndex: Int,
    val fen: String,
    val complexity: ComplexitySnapshot? = null,
    val mate: MateAssessment? = null,
    val phase: GamePhaseSnapshot? = null,
    val previousEvaluationCp: Int? = null,
    val currentEvaluationCp: Int? = null,
    val moveQuality: MoveQualityAssessment? = null,
    val tacticalOpportunity: Boolean = false,
    val defensivePosition: Boolean = false,
    val simplifiedFromPieceCount: Int? = null,
    val terminalResult: String? = null,
    val searchRecovered: Boolean = false,
    val humanProfile: com.chesspilot.automation.human.HumanEloProfile = com.chesspilot.automation.human.HumanEloProfile.STOCKFISH
)

/** Per-game event lifecycle and deduplication for app and local analysis adapters. */
class ThinkingEventManager(private val clock: () -> Long = System::currentTimeMillis) {
    private val events = linkedMapOf<String, ThinkingEvent>()

    @Synchronized
    fun observe(input: EventObservation): List<ThinkingEvent> {
        val candidates = mutableListOf<Pair<ThinkingEventType, String>>()
        if (input.terminalResult != null) candidates += ThinkingEventType.GAME_TERMINATION to "Terminal result ${input.terminalResult}"
        if (input.mate?.status == MateStatus.MATE_FOUND) candidates += ThinkingEventType.FORCED_MATE to "Engine mate line validated"
        if (input.complexity?.category == ComplexityCategory.CRITICAL) candidates += ThinkingEventType.CRITICAL_POSITION to "Complexity score ${input.complexity.score}"
        if (input.tacticalOpportunity) candidates += ThinkingEventType.TACTICAL_OPPORTUNITY to "MultiPV spread and complexity indicate a tactical decision point"
        if (input.defensivePosition) candidates += ThinkingEventType.DEFENSIVE_POSITION to "High-complexity position with constrained legal mobility"
        val unexpectedMoveThreshold = when (input.humanProfile) {
            com.chesspilot.automation.human.HumanEloProfile.ELO_100 -> 18
            com.chesspilot.automation.human.HumanEloProfile.ELO_1000 -> 22
            com.chesspilot.automation.human.HumanEloProfile.ELO_2000 -> 28
            com.chesspilot.automation.human.HumanEloProfile.ELO_3000 -> 32
            com.chesspilot.automation.human.HumanEloProfile.STOCKFISH -> 24
        }
        val unexpectedCategories = if (input.humanProfile in setOf(
                com.chesspilot.automation.human.HumanEloProfile.ELO_2000,
                com.chesspilot.automation.human.HumanEloProfile.ELO_3000
            )) setOf(ComplexityCategory.CRITICAL) else setOf(ComplexityCategory.VERY_HIGH, ComplexityCategory.CRITICAL)
        if (input.complexity != null && input.complexity.category in unexpectedCategories &&
            input.complexity.legalMoveCount >= unexpectedMoveThreshold) {
            candidates += ThinkingEventType.UNEXPECTED_MOVE to "Posisi memiliki banyak kandidat legal dan kompleksitas ekstrem"
        }
        if (input.moveQuality?.quality == MoveQuality.BRILLIANT) candidates += ThinkingEventType.BRILLIANT_MOVE to input.moveQuality.evidence
        if (input.moveQuality?.quality == MoveQuality.GOOD || input.moveQuality?.quality == MoveQuality.EXCELLENT) {
            candidates += ThinkingEventType.QUIET_IMPROVEMENT to "Pilihan langkah berkualitas tinggi dengan kehilangan evaluasi rendah"
        }
        if (input.moveQuality?.quality == MoveQuality.MISTAKE || input.moveQuality?.quality == MoveQuality.BLUNDER) {
            val rareAtHighLevel = input.humanProfile in setOf(
                com.chesspilot.automation.human.HumanEloProfile.ELO_2000,
                com.chesspilot.automation.human.HumanEloProfile.ELO_3000
            )
            if (!rareAtHighLevel || input.moveQuality.quality == MoveQuality.BLUNDER && input.moveQuality.confidence >= 0.9) {
                candidates += ThinkingEventType.MISTAKE_RECOVERY to "Langkah perlu ditinjau; evaluasi menunjukkan penurunan kualitas"
            }
        }
        if (input.defensivePosition && input.moveQuality?.quality in setOf(MoveQuality.BEST, MoveQuality.EXCELLENT)) {
            candidates += ThinkingEventType.DEFENSIVE_RESOURCE to "Ditemukan respons berkualitas dalam posisi bertahan"
        }
        if (input.previousEvaluationCp != null && input.currentEvaluationCp != null &&
            kotlin.math.abs(input.currentEvaluationCp - input.previousEvaluationCp) >= 180) {
            candidates += ThinkingEventType.UNEXPECTED_EVALUATION to "Evaluation swing ${input.currentEvaluationCp - input.previousEvaluationCp}cp"
        }
        if (input.simplifiedFromPieceCount != null && input.simplifiedFromPieceCount >= 4) {
            candidates += ThinkingEventType.SIMPLIFICATION to "Material count reduced"
        }
        if (input.phase?.transitioned == true && input.phase.phase in setOf(GamePhase3.WELL_GAME, GamePhase3.END_GAME)) {
            candidates += ThinkingEventType.ENDGAME_TRANSITION to "Phase changed to ${input.phase.phase.label}"
        }
        if (input.searchRecovered) candidates += ThinkingEventType.SEARCH_RECOVERY to "Search recovered after interruption"
        return candidates.mapNotNull { (type, reason) ->
            val key = eventKey(input.gameId, input.moveIndex, input.fen, type)
            if (key in events) null else {
                val event = ThinkingEvent(
                    id = UUID.nameUUIDFromBytes(key.toByteArray()).toString(),
                    gameId = input.gameId,
                    moveIndex = input.moveIndex,
                    positionFen = input.fen,
                    type = type,
                    priority = priority(type),
                    triggerReason = reason,
                    analysisEvidence = buildMap {
                        input.complexity?.let { put("complexity", "${it.category}:${it.score}") }
                        input.mate?.let { put("mate", "${it.status}:${it.distance ?: "—"}") }
                        input.phase?.let { put("phase", "${it.phase.label}:${it.confidence}") }
                        input.moveQuality?.let { put("moveQuality", it.quality.name) }
                    },
                    timestampMs = clock()
                )
                events[key] = event
                event
            }
        }.sortedByDescending { it.priority }
    }

    @Synchronized
    fun transition(eventId: String, next: ThinkingEventStatus): ThinkingEvent? {
        val entry = events.entries.firstOrNull { it.value.id == eventId } ?: return null
        val current = entry.value
        if (next !in allowedTransitions(current.status)) return null
        return current.copy(status = next).also { entry.setValue(it) }
    }

    @Synchronized fun allEvents(): List<ThinkingEvent> = events.values.sortedWith(
        compareBy<ThinkingEvent> { it.timestampMs }.thenByDescending { it.priority }
    )

    @Synchronized fun eventsForGame(gameId: String): List<ThinkingEvent> = allEvents().filter { it.gameId == gameId }

    @Synchronized fun clearGame(gameId: String) { events.entries.removeAll { it.value.gameId == gameId } }

    private fun eventKey(gameId: String, ply: Int, fen: String, type: ThinkingEventType) =
        "$gameId|$ply|${fen.trim()}|$type"

    private fun priority(type: ThinkingEventType): Int = when (type) {
        ThinkingEventType.GAME_TERMINATION -> 100
        ThinkingEventType.FORCED_MATE -> 95
        ThinkingEventType.CRITICAL_POSITION -> 90
        ThinkingEventType.TACTICAL_OPPORTUNITY -> 80
        ThinkingEventType.BRILLIANT_MOVE -> 75
        ThinkingEventType.DEFENSIVE_POSITION -> 70
        ThinkingEventType.UNEXPECTED_EVALUATION -> 65
        ThinkingEventType.UNEXPECTED_MOVE -> 72
        ThinkingEventType.DEFENSIVE_RESOURCE -> 68
        ThinkingEventType.QUIET_IMPROVEMENT -> 35
        ThinkingEventType.MISTAKE_RECOVERY -> 55
        ThinkingEventType.SIMPLIFICATION -> 50
        ThinkingEventType.ENDGAME_TRANSITION -> 45
        ThinkingEventType.SEARCH_RECOVERY -> 40
    }

    private fun allowedTransitions(status: ThinkingEventStatus): Set<ThinkingEventStatus> = when (status) {
        ThinkingEventStatus.DETECTED -> setOf(ThinkingEventStatus.VALIDATING, ThinkingEventStatus.REJECTED, ThinkingEventStatus.CANCELLED)
        ThinkingEventStatus.VALIDATING -> setOf(ThinkingEventStatus.CONFIRMED, ThinkingEventStatus.REJECTED, ThinkingEventStatus.FAILED)
        ThinkingEventStatus.CONFIRMED -> setOf(ThinkingEventStatus.PLAYBACK_PENDING, ThinkingEventStatus.COMPLETED, ThinkingEventStatus.CANCELLED)
        ThinkingEventStatus.PLAYBACK_PENDING -> setOf(ThinkingEventStatus.PLAYING, ThinkingEventStatus.CANCELLED, ThinkingEventStatus.SUPERSEDED)
        ThinkingEventStatus.PLAYING -> setOf(ThinkingEventStatus.COMPLETED, ThinkingEventStatus.CANCELLED, ThinkingEventStatus.SUPERSEDED, ThinkingEventStatus.FAILED)
        else -> emptySet()
    }
}
