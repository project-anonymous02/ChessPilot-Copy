package com.chesspilot.opening

enum class OpeningSessionState {
    IDLE,
    MATCHING,
    WAITING_FOR_SELECTION,
    WAITING_FOR_TURN,
    LOCKED,
    EXECUTING,
    COMPLETED,
    DEVIATED,
    CANCELLED
}

enum class OpeningMatchType { EXACT, TRANSPOSITION, PARTIAL }

data class OpeningSessionSnapshot(
    val sessionId: String? = null,
    val generation: Long = 0L,
    val fen: String? = null,
    val state: OpeningSessionState = OpeningSessionState.IDLE,
    val selectedOpeningId: String? = null,
    val suggestedOpeningIds: Set<String> = emptySet()
)

/** Generation-safe owner of the live opening-selection lifecycle. */
class OpeningSessionController {
    private var current = OpeningSessionSnapshot()

    @Synchronized
    fun snapshot(): OpeningSessionSnapshot = current.copy(suggestedOpeningIds = current.suggestedOpeningIds.toSet())

    @Synchronized
    fun observe(sessionId: String, fen: String): OpeningSessionSnapshot {
        require(sessionId.isNotBlank())
        require(fen.isNotBlank())
        if (current.sessionId != sessionId) {
            current = OpeningSessionSnapshot(
                sessionId = sessionId,
                generation = current.generation + 1,
                fen = fen,
                state = OpeningSessionState.IDLE
            )
        } else if (current.fen != fen) {
            current = current.copy(
                generation = current.generation + 1,
                fen = fen,
                state = current.state,
                suggestedOpeningIds = emptySet()
            )
        }
        return snapshot()
    }

    @Synchronized
    fun markMatching(sessionId: String, fen: String) {
        observe(sessionId, fen)
        if (current.state !in setOf(OpeningSessionState.WAITING_FOR_SELECTION, OpeningSessionState.WAITING_FOR_TURN)) {
            current = current.copy(state = OpeningSessionState.MATCHING, suggestedOpeningIds = emptySet())
        }
    }

    @Synchronized
    fun finishMatchingWithoutSuggestions(sessionId: String, fen: String) {
        observe(sessionId, fen)
        if (current.state == OpeningSessionState.MATCHING) {
            current = current.copy(state = OpeningSessionState.IDLE, suggestedOpeningIds = emptySet())
        }
    }

    @Synchronized
    fun waitForTurn(sessionId: String, fen: String) {
        observe(sessionId, fen)
        current = current.copy(
            generation = current.generation + 1,
            state = OpeningSessionState.WAITING_FOR_TURN,
            suggestedOpeningIds = emptySet()
        )
    }

    @Synchronized
    fun waitForSelection(sessionId: String, fen: String, suggestions: Collection<String>): OpeningSessionSnapshot {
        require(suggestions.isNotEmpty())
        observe(sessionId, fen)
        current = current.copy(
            generation = current.generation + 1,
            state = OpeningSessionState.WAITING_FOR_SELECTION,
            selectedOpeningId = null,
            suggestedOpeningIds = suggestions.filter(String::isNotBlank).toSet()
        )
        return snapshot()
    }

    /** Selection from a live suggestion must match the exact session, FEN and generation. */
    @Synchronized
    fun select(
        sessionId: String,
        fen: String,
        expectedGeneration: Long,
        openingId: String
    ): Boolean {
        if (current.sessionId != sessionId || current.fen != fen || current.generation != expectedGeneration) return false
        if (current.state != OpeningSessionState.WAITING_FOR_SELECTION || openingId.isBlank()) return false
        current = current.copy(
            generation = current.generation + 1,
            state = OpeningSessionState.LOCKED,
            selectedOpeningId = openingId,
            suggestedOpeningIds = emptySet()
        )
        return true
    }

    /** Manual picker selection is allowed without a pending automatic wait. */
    @Synchronized
    fun selectManual(sessionId: String, fen: String, openingId: String) {
        observe(sessionId, fen)
        current = current.copy(
            generation = current.generation + 1,
            state = OpeningSessionState.LOCKED,
            selectedOpeningId = openingId,
            suggestedOpeningIds = emptySet()
        )
    }

    @Synchronized
    fun cancel(sessionId: String, fen: String) {
        observe(sessionId, fen)
        current = current.copy(
            generation = current.generation + 1,
            state = OpeningSessionState.CANCELLED,
            selectedOpeningId = null,
            suggestedOpeningIds = emptySet()
        )
    }

    @Synchronized
    fun cancelWaiting(sessionId: String, fen: String) {
        observe(sessionId, fen)
        if (current.state in setOf(OpeningSessionState.WAITING_FOR_SELECTION, OpeningSessionState.WAITING_FOR_TURN)) {
            current = current.copy(
                generation = current.generation + 1,
                state = OpeningSessionState.CANCELLED,
                suggestedOpeningIds = emptySet()
            )
        }
    }

    @Synchronized
    fun markAutomaticExecution(sessionId: String, fen: String) {
        observe(sessionId, fen)
        if (current.state !in setOf(OpeningSessionState.WAITING_FOR_SELECTION, OpeningSessionState.WAITING_FOR_TURN, OpeningSessionState.CANCELLED)) {
            current = current.copy(state = OpeningSessionState.EXECUTING, selectedOpeningId = null)
        }
    }

    @Synchronized
    fun reflectOpeningState(sessionId: String, fen: String, openingState: OpeningState) {
        observe(sessionId, fen)
        if (current.state in setOf(OpeningSessionState.WAITING_FOR_SELECTION, OpeningSessionState.WAITING_FOR_TURN) && openingState == OpeningState.NOT_STARTED) return
        val mapped = when (openingState) {
            OpeningState.NOT_STARTED -> OpeningSessionState.IDLE
            OpeningState.SELECTED -> OpeningSessionState.LOCKED
            OpeningState.ACTIVE, OpeningState.TRANSPOSITION -> OpeningSessionState.EXECUTING
            OpeningState.COMPLETED -> OpeningSessionState.COMPLETED
            OpeningState.DEVIATED -> OpeningSessionState.DEVIATED
            OpeningState.CANCELLED -> OpeningSessionState.CANCELLED
        }
        current = current.copy(state = mapped)
    }
}
