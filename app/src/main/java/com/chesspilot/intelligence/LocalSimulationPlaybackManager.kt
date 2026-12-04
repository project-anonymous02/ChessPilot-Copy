package com.chesspilot.intelligence

/** Playback clock is intentionally independent from the Stockfish computation ledger. */
data class PlaybackState(
    val activeEventId: String?,
    val state: ThinkingEventStatus?,
    val previousDelayMs: Long,
    val currentDelayMs: Long,
    val remainingMs: Long
)

class LocalSimulationPlaybackManager(
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private var eventId: String? = null
    private var eventStatus: ThinkingEventStatus? = null
    private var previousDelay = 0L
    private var deadline = 0L
    private var pausedRemainingMs: Long? = null

    @Synchronized
    fun begin(
        event: ThinkingEvent,
        currentDelayMs: Long,
        remainingBudgetMs: Long? = null
    ): PlaybackState? {
        val configuredDuration = durationFor(event) ?: return null
        // Event playback must fit inside the remaining game/search budget. A
        // depleted budget suppresses playback instead of adding extra delay.
        val duration = remainingBudgetMs?.let {
            if (it <= 0L) return null
            minOf(configuredDuration, it)
        } ?: configuredDuration
        if (duration <= 0L) return null
        previousDelay = currentDelayMs.coerceAtLeast(0L)
        eventId = event.id
        eventStatus = ThinkingEventStatus.PLAYING
        deadline = clock() + duration
        pausedRemainingMs = null
        return snapshot()
    }

    private fun durationFor(event: ThinkingEvent): Long? {
        // Deterministic per-event duration: reproducible in tests and stable on resume.
        val seed = event.id.hashCode().toLong().and(0x7fffffffL)
        fun between(min: Long, max: Long) = min + seed % (max - min + 1L)
        return when (event.type) {
            ThinkingEventType.BRILLIANT_MOVE -> between(30_000L, 60_000L)
            ThinkingEventType.UNEXPECTED_MOVE -> between(20_000L, 46_000L)
            ThinkingEventType.CRITICAL_POSITION -> between(12_000L, 24_000L)
            ThinkingEventType.FORCED_MATE -> between(8_000L, 18_000L)
            ThinkingEventType.TACTICAL_OPPORTUNITY,
            ThinkingEventType.DEFENSIVE_RESOURCE -> between(7_000L, 16_000L)
            else -> null
        }
    }

    @Synchronized
    fun snapshot(): PlaybackState = PlaybackState(
        activeEventId = eventId,
        state = eventStatus,
        previousDelayMs = previousDelay,
        currentDelayMs = if (eventId == null) previousDelay else (pausedRemainingMs ?: maxOf(0L, deadline - clock())),
        remainingMs = if (eventId == null) 0L else (pausedRemainingMs ?: maxOf(0L, deadline - clock()))
    )

    @Synchronized
    fun pause(): PlaybackState {
        if (eventId != null && pausedRemainingMs == null) pausedRemainingMs = maxOf(0L, deadline - clock())
        return snapshot()
    }

    @Synchronized
    fun resume(): PlaybackState {
        val remaining = pausedRemainingMs ?: return snapshot()
        deadline = clock() + remaining
        pausedRemainingMs = null
        return snapshot()
    }

    @Synchronized
    fun completeIfElapsed(): PlaybackState {
        if (eventId != null && pausedRemainingMs == null && clock() >= deadline) {
            eventId = null
            eventStatus = ThinkingEventStatus.COMPLETED
        }
        return snapshot()
    }

    @Synchronized
    fun cancel(): PlaybackState {
        eventId = null
        eventStatus = ThinkingEventStatus.CANCELLED
        deadline = 0L
        pausedRemainingMs = null
        return snapshot()
    }
}
