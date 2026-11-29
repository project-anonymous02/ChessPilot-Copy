package com.chesspilot.automation

import com.chesspilot.automation.timebudget.BudgetEnforcer
import com.chesspilot.automation.timebudget.BudgetRebalancer
import com.chesspilot.automation.timebudget.DelayDecision
import com.chesspilot.automation.timebudget.GamePhase
import com.chesspilot.automation.timebudget.GamePhaseDetector
import com.chesspilot.automation.timebudget.RemainingMovesEstimate
import com.chesspilot.automation.timebudget.RemainingMovesEstimator
import com.chesspilot.automation.timebudget.TimeBudgetAllocator
import com.chesspilot.automation.timebudget.TimeBudgetConfig
import com.chesspilot.automation.timebudget.TimeBudgetState
import com.chesspilot.automation.timebudget.TimeBudgetTracker
import kotlin.random.Random

/**
 * Facade used by ChessComActivity. Each move gets a fresh adaptive allocation
 * based on the latest FEN, phase, move estimate, and remaining wait budget.
 */
class AutoMoveDelayBudgetManager(
    totalBudgetMs: Long,
    private val config: TimeBudgetConfig = TimeBudgetConfig(totalBudgetMs),
    random: Random = Random.Default
) {
    private val totalMs = totalBudgetMs.coerceAtLeast(0L)
    private val tracker = TimeBudgetTracker(totalMs)
    private val phaseDetector = GamePhaseDetector()
    private val estimator = RemainingMovesEstimator(config)
    private val rebalancer = BudgetRebalancer(TimeBudgetAllocator(config, random))
    private val enforcer = BudgetEnforcer()
    private val movesByPhase = mutableMapOf(
        GamePhase.OPENING to 0,
        GamePhase.MIDDLEGAME to 0,
        GamePhase.ENDGAME to 0
    )

    private var currentPhase = GamePhase.OPENING
    private var engineActionsPerPly = 1
    private var completedMoves = 0
    private var lastEstimate = estimator.estimate(currentPhase, 0)
    private var currentDecision: DelayDecision? = null

    init {
        require(config.totalBudgetMs == totalMs) {
            "Config totalBudgetMs must match the manager budget."
        }
    }

    @Synchronized
    fun nextDelayMs(fen: String, selectedSide: AutoMoveSide): Long {
        val detectedPhase = phaseDetector.detect(fen)
        if (detectedPhase != null && detectedPhase.ordinal > currentPhase.ordinal) {
            currentPhase = detectedPhase
        }

        engineActionsPerPly = if (selectedSide == AutoMoveSide.IGNORE) 2 else 1
        lastEstimate = estimator.estimate(
            currentPhase = currentPhase,
            completedMovesInCurrentPhase = movesByPhase.getValue(currentPhase),
            engineActionsPerPly = engineActionsPerPly
        )

        val remaining = tracker.remainingMs()
        val requested = rebalancer.rebalance(
            remainingBudgetMs = remaining,
            currentPhase = currentPhase,
            estimate = lastEstimate
        )
        val safeDelay = enforcer.enforce(
            requestedDelayMs = requested,
            remainingBudgetMs = remaining,
            maxSingleDelayMs = config.maxSingleDelayMs
        )

        currentDecision = DelayDecision(
            delayMs = safeDelay,
            phase = currentPhase,
            estimate = lastEstimate,
            remainingBudgetBeforeDelayMs = remaining
        )
        return safeDelay
    }

    /** Compatibility accessor; call nextDelayMs(fen, side) before using it. */
    @Synchronized
    fun nextDelayMs(): Long = currentDecision?.delayMs ?: 0L

    @Synchronized
    fun recordWaitedMs(milliseconds: Long) {
        tracker.recordWaitedMs(milliseconds)
    }

    @Synchronized
    fun recordMoveAttempted() {
        movesByPhase[currentPhase] = movesByPhase.getValue(currentPhase) + 1
        completedMoves++
    }

    @Synchronized
    fun remainingBudgetMs(): Long = tracker.remainingMs()

    @Synchronized
    fun consumedBudgetMs(): Long = tracker.consumedMs()

    @Synchronized
    fun totalBudgetMs(): Long = totalMs

    @Synchronized
    fun completedMoveCount(): Int = completedMoves

    @Synchronized
    fun currentPhase(): GamePhase = currentPhase

    @Synchronized
    fun lastDecision(): DelayDecision? = currentDecision

    @Synchronized
    fun snapshot(pendingWaitMs: Long = 0L): TimeBudgetState {
        val consumed = tracker.previewConsumedMs(pendingWaitMs)
        val remaining = (totalMs - consumed).coerceAtLeast(0L)
        return TimeBudgetState(
            totalBudgetMs = totalMs,
            consumedBudgetMs = consumed,
            remainingBudgetMs = remaining,
            completedMoves = completedMoves,
            phase = currentPhase,
            estimatedRemainingMoves = lastEstimate.totalMoves
        )
    }

    @Synchronized
    fun isImmediateMode(): Boolean = totalMs == 0L

    @Synchronized
    fun isBudgetExhausted(): Boolean = totalMs > 0L && tracker.remainingMs() == 0L
}
