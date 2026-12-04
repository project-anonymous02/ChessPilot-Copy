package com.chesspilot.intelligence

import com.chesspilot.automation.human.HumanEloProfile
import kotlin.math.roundToLong

data class PhaseBudgetRange(val minimumMs: Long, val maximumMs: Long) {
    init { require(minimumMs > 0 && maximumMs >= minimumMs) }
}

data class AdaptiveBudgetConfig(
    val ranges: Map<GamePhase3, PhaseBudgetRange> = GamePhase3.values().associateWith {
        PhaseBudgetRange(it.minBudgetMs, it.maxBudgetMs)
    },
    val globalBudgetMs: Long? = null,
    val futureReserveFraction: Double = 0.10,
    val absoluteSearchCapMs: Long = 120_000L
) {
    init {
        require(ranges.keys.containsAll(GamePhase3.values().toList()))
        require(globalBudgetMs == null || globalBudgetMs > 0L)
        require(futureReserveFraction in 0.0..0.5)
        require(absoluteSearchCapMs in 1L..120_000L)
    }
}

data class BudgetRequest(
    val phase: GamePhase3,
    val complexity: ComplexityCategory,
    val profile: HumanEloProfile = HumanEloProfile.STOCKFISH,
    val remainingGlobalBudgetMs: Long? = null,
    val estimatedRemainingPlies: Int = 1
)

data class SearchBudgetAllocation(
    val allocatedMs: Long,
    val configuredMinimumMs: Long,
    val configuredMaximumMs: Long,
    val remainingGlobalBudgetMs: Long?,
    val reservedForFutureMs: Long,
    val reason: String
)

/** Pure deterministic allocator. Global reserve constrains, but never falsifies, phase minima. */
class AdaptiveBudgetEngine(private val config: AdaptiveBudgetConfig = AdaptiveBudgetConfig()) {
    fun allocate(request: BudgetRequest): SearchBudgetAllocation {
        val range = config.ranges.getValue(request.phase)
        val complexityFactor = when (request.complexity) {
            ComplexityCategory.LOW -> 0.0
            ComplexityCategory.MODERATE -> 0.25
            ComplexityCategory.HIGH -> 0.55
            ComplexityCategory.VERY_HIGH -> 0.80
            ComplexityCategory.CRITICAL -> 1.0
        }
        val profileFactor = request.profile.searchTimeMultiplier.coerceIn(0.5, 1.5)
        val phaseTarget = (range.minimumMs +
            (range.maximumMs - range.minimumMs) * complexityFactor).roundToLong()
        val proposed = (phaseTarget * profileFactor).roundToLong()
            .coerceIn(range.minimumMs, range.maximumMs)
            .coerceAtMost(config.absoluteSearchCapMs)
        val remaining = request.remainingGlobalBudgetMs ?: config.globalBudgetMs
        if (remaining == null) {
            return SearchBudgetAllocation(
                proposed, range.minimumMs, range.maximumMs, null, 0L,
                "${request.phase.label} • ${request.complexity} • profil ${request.profile.name}"
            )
        }
        if (remaining <= 0L) {
            return SearchBudgetAllocation(0L, range.minimumMs, range.maximumMs, 0L, 0L, "Global search budget exhausted")
        }
        val reserve = if (request.estimatedRemainingPlies > 1) {
            (remaining * config.futureReserveFraction).roundToLong().coerceAtMost(remaining - 1L)
        } else 0L
        val available = (remaining - reserve).coerceAtLeast(1L)
        val allocation = minOf(proposed, available, config.absoluteSearchCapMs)
        return SearchBudgetAllocation(
            allocation, range.minimumMs, range.maximumMs, remaining, reserve,
            if (allocation < range.minimumMs) "Global budget constrained phase minimum" else
                "${request.phase.label} • ${request.complexity} • profil ${request.profile.name}"
        )
    }
}

/** Counts actual engine compute time supplied by completed search results. */
class SearchBudgetLedger(totalBudgetMs: Long) {
    private val total = totalBudgetMs.coerceAtLeast(0L)
    private var consumed = 0L
    private var searches = 0
    private var plies = 0

    @Synchronized fun recordSearch(elapsedMs: Long) {
        searches++
        plies++
        if (elapsedMs <= 0L) return
        consumed = if (elapsedMs >= total - consumed) total else consumed + elapsedMs
    }
    @Synchronized fun recordInterruptedSearch(elapsedMs: Long) {
        searches++
        if (elapsedMs <= 0L) return
        consumed = if (elapsedMs >= total - consumed) total else consumed + elapsedMs
    }
    @Synchronized fun recordFallbackPly() { plies++ }
    @Synchronized fun remainingMs(): Long = (total - consumed).coerceAtLeast(0L)
    @Synchronized fun consumedMs(): Long = consumed
    @Synchronized fun totalMs(): Long = total
    @Synchronized fun completedSearches(): Int = searches
    @Synchronized fun completedPlies(): Int = plies
    @Synchronized fun exhausted(): Boolean = total > 0L && consumed >= total
}

/** Monotonic per-search deadline; inject the clock for deterministic tests. */
class SearchDeadline(
    budgetMs: Long,
    private val nanoClock: () -> Long = System::nanoTime
) {
    private val startedAt = nanoClock()
    private val budgetNanos = budgetMs.coerceAtLeast(0L).coerceAtMost(Long.MAX_VALUE / 1_000_000L) * 1_000_000L
    private val deadline = if (budgetNanos > 0L && startedAt > Long.MAX_VALUE - budgetNanos) Long.MAX_VALUE else startedAt + budgetNanos
    fun remainingMs(): Long = ((deadline - nanoClock()).coerceAtLeast(0L) / 1_000_000L)
    fun isExpired(): Boolean = remainingMs() == 0L
}
