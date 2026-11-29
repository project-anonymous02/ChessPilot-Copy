package com.chesspilot.engine

import kotlin.math.ceil
import kotlin.math.min
import kotlin.random.Random

data class AdaptiveSearchDecision(
    val searchTimeMs: Long,
    val complexity: String,
    val remainingBeforeMs: Long,
    val completedSearches: Int
)

/** Game-wide search budget that charges only measured Stockfish search time. */
class AdaptiveSearchBudgetManager(
    totalBudgetMs: Long,
    private val expectedPlies: Int = 40,
    private val random: Random = Random.Default,
    private val fastModeMs: Long = 90L
) {
    private val totalMs = totalBudgetMs.coerceAtLeast(0L)
    private var consumedMs = 0L
    private var completedSearches = 0
    private var lastDecision: AdaptiveSearchDecision? = null

    init {
        require(expectedPlies >= 1) { "expectedPlies must be positive." }
        require(fastModeMs in 30L..500L) { "fastModeMs must be between 30 and 500 ms." }
    }

    @Synchronized
    fun nextSearchBudgetMs(fen: String, profileMultiplier: Double = 1.0): Long {
        require(profileMultiplier in 0.5..1.5) { "profileMultiplier must be between 0.5 and 1.5." }
        val remaining = remainingTimeMs()
        if (totalMs == 0L || remaining <= 0L) {
            lastDecision = AdaptiveSearchDecision(fastModeMs, "Fast mode", remaining, completedSearches)
            return fastModeMs
        }

        val complexity = estimateComplexity(fen)
        val pliesLeft = (expectedPlies - completedSearches).coerceAtLeast(1)
        val reserve = (remaining / 12L).coerceAtMost(remaining / 3L)
        val usable = (remaining - reserve).coerceAtLeast(1L)
        val baseShare = ceil(usable.toDouble() / pliesLeft).toLong()
        val jitter = random.nextDouble(0.88, 1.13)
        val proposed = (baseShare * complexity.first * profileMultiplier * jitter).toLong()
        val upperBound = min(12_000L, remaining).coerceAtLeast(1L)
        val allocation = proposed.coerceIn(min(80L, upperBound), upperBound)
        lastDecision = AdaptiveSearchDecision(allocation, complexity.second, remaining, completedSearches)
        return allocation
    }

    @Synchronized
    fun recordSearchTime(elapsedMs: Long) {
        if (elapsedMs <= 0L) return
        if (totalMs > 0L) consumedMs = (consumedMs + elapsedMs).coerceAtMost(totalMs)
        completedSearches++
    }

    @Synchronized fun remainingTimeMs(): Long = (totalMs - consumedMs).coerceAtLeast(0L)
    @Synchronized fun consumedTimeMs(): Long = consumedMs
    @Synchronized fun totalTimeMs(): Long = totalMs
    @Synchronized fun completedSearchCount(): Int = completedSearches
    @Synchronized fun lastDecision(): AdaptiveSearchDecision? = lastDecision
    @Synchronized fun isFastMode(): Boolean = totalMs == 0L || remainingTimeMs() == 0L

    private fun estimateComplexity(fen: String): Pair<Double, String> {
        val board = fen.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
        val pieces = board.filter { it in "pnbrqkPNBRQK" }
        if (pieces.isEmpty()) return 0.8 to "Endgame sederhana"
        val queens = pieces.count { it == 'q' || it == 'Q' }
        val rooks = pieces.count { it == 'r' || it == 'R' }
        val minors = pieces.count { it in "bnBN" }
        val pawns = pieces.count { it == 'p' || it == 'P' }
        val nonKings = pieces.count { it != 'k' && it != 'K' }
        return when {
            nonKings <= 5 -> 0.72 to "Endgame / langkah mudah"
            queens > 0 && nonKings >= 14 -> 1.48 to "Taktis / kompleks"
            queens > 0 -> 1.28 to "Middlegame dengan queen"
            rooks >= 2 && minors >= 2 -> 1.12 to "Posisi terbuka"
            minors >= 3 || pawns >= 10 -> 1.0 to "Posisi normal"
            else -> 0.86 to "Posisi relatif sederhana"
        }
    }
}
