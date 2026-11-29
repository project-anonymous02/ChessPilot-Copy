package com.chesspilot.engine

import kotlin.math.max
import kotlin.math.min

/** Allocates per-position Stockfish time from one global monotonic session budget. */
class TimeBudgetManager(
    totalBudgetMs: Long,
    private val expectedPlies: Int = 60,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private val totalMs = totalBudgetMs.coerceAtLeast(1L)
    private val startedAtMs = clock()
    private var pausedAtMs: Long? = null
    private var accumulatedPauseMs = 0L
    private var completedPlies = 0

    init {
        require(expectedPlies >= 1) { "expectedPlies must be positive." }
    }

    @Synchronized
    fun remainingTimeMs(): Long {
        val end = pausedAtMs ?: clock()
        val elapsed = (end - startedAtMs - accumulatedPauseMs).coerceAtLeast(0L)
        return (totalMs - elapsed).coerceAtLeast(0L)
    }

    /** Keeps 10% in reserve, shares the rest across 60 estimated plies, and caps one search at 30s. */
    @Synchronized
    fun nextSearchBudgetMs(legalMoveCount: Int): Long {
        val remaining = remainingTimeMs()
        if (remaining <= 0L) return 0L
        val reserve = max(250L, remaining / 10L).coerceAtMost(remaining)
        val usable = (remaining - reserve).coerceAtLeast(1L)
        val pliesLeft = (expectedPlies - completedPlies).coerceAtLeast(1)
        val baseShare = usable / pliesLeft
        val complexity = 0.70 + min(legalMoveCount.coerceIn(1, 40), 40) * 0.018
        val proposed = (baseShare * complexity).toLong().coerceAtLeast(1L)
        return min(proposed, min(30_000L, remaining))
    }

    @Synchronized fun recordCompletedPly() { completedPlies++ }

    @Synchronized
    fun pause() {
        if (pausedAtMs == null && remainingTimeMs() > 0L) pausedAtMs = clock()
    }

    @Synchronized
    fun resume() {
        val pausedAt = pausedAtMs ?: return
        accumulatedPauseMs += (clock() - pausedAt).coerceAtLeast(0L)
        pausedAtMs = null
    }

    @Synchronized fun completedPlyCount(): Int = completedPlies
}
