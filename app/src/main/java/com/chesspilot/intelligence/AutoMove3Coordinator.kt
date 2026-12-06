package com.chesspilot.intelligence

import com.chesspilot.automation.human.HumanEloProfile
import com.chesspilot.chess.ChessRulesResult
import com.chesspilot.chess.ChessRulesSnapshot
import com.chesspilot.chess.ChessRulesValidator
import com.chesspilot.automation.human.HumanModeSessionTracker
import com.chesspilot.automation.human.HumanModeSessionSnapshot
import com.chesspilot.engine.EngineAnalysis
import com.chesspilot.engine.EngineScore
import com.chesspilot.recording.GameTerminationDetector
import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Side
import com.github.bhlangonijr.chesslib.move.Move

data class AutoMove3State(
    val phase: GamePhaseSnapshot?,
    val complexity: ComplexitySnapshot?,
    val mate: MateAssessment?,
    val allocation: SearchBudgetAllocation?,
    val events: List<ThinkingEvent>,
    val latestAnalysis: EngineAnalysis?,
    val moveQuality: MoveQualityAssessment? = null,
    val benchmark: HumanModeBenchmarkResult,
    val phaseHistory: List<GamePhaseSnapshot> = emptyList(),
    val lastSearchAllocationMs: Long? = null,
    val lastSearchTimeMs: Long = 0L,
    val lastSearchPhase: GamePhaseSnapshot? = null,
    val lastSearchComplexity: ComplexitySnapshot? = null
)

/** Shared per-game intelligence state used by the app and Local Lab adapters. */
class AutoMove3Coordinator(
    private val gameId: String,
    private val profile: HumanEloProfile = HumanEloProfile.STOCKFISH,
    private val budgetEngine: AdaptiveBudgetEngine = AdaptiveBudgetEngine(),
    private val humanMode: HumanModeIntelligence = HumanModeIntelligence(profile)
) {
    private val phases = GamePhaseIntelligence()
    private val complexityAnalyzer = PositionComplexityAnalyzer()
    private val mateIntelligence = MateIntelligence()
    private val moveQualityAnalyzer = MoveQualityAnalyzer()
    private val humanQualityTracker = HumanModeSessionTracker(gameId, profile)
    private val eventManager = ThinkingEventManager()
    private val searchResults = SearchResultManager()
    private var previousEvaluationCp: Int? = null
    private var previousMaterialCount: Int? = null
    private var lastAnalyzedPhase: GamePhaseSnapshot? = null
    private var lastAnalyzedComplexity: ComplexitySnapshot? = null
    private var lastAllocatedFen: String? = null
    private var lastAllocatedPhase: GamePhaseSnapshot? = null
    private var lastAllocatedRules: ChessRulesSnapshot? = null
    private var lastAllocatedBudgetMs: Long? = null
    private var pendingSearchBudgetMs: Long? = null
    private var latestComplexitySignals = ComplexitySignals()
    private val phaseTransitions = mutableListOf<GamePhaseSnapshot>()
    private var latestState = AutoMove3State(null, null, null, null, emptyList(), null, benchmark = humanMode.benchmark())

    @Synchronized
    fun allocate(fen: String, remainingGlobalBudgetMs: Long, estimatedRemainingPlies: Int): SearchBudgetAllocation? {
        lastAllocatedBudgetMs = null
        val rules = (ChessRulesValidator.inspect(fen) as? ChessRulesResult.Valid)?.snapshot ?: return null
        val phase = phases.detect(fen, rules) ?: return null
        val complexity = complexityAnalyzer.analyze(fen, latestComplexitySignals, rules) ?: return null
        val allocation = budgetEngine.allocate(
            BudgetRequest(phase.phase, complexity.category, profile, remainingGlobalBudgetMs, estimatedRemainingPlies)
        )
        lastAllocatedFen = fen.trim()
        lastAllocatedPhase = phase
        lastAllocatedRules = rules
        lastAllocatedBudgetMs = allocation.allocatedMs
        latestState = latestState.copy(phase = phase, complexity = complexity, allocation = allocation)
        return allocation
    }

    @Synchronized
    fun beginSearch(fen: String, allocatedBudgetMs: Long? = lastAllocatedBudgetMs): Long {
        pendingSearchBudgetMs = allocatedBudgetMs
        return searchResults.begin(fen)
    }

    @Synchronized
    fun onSearchCompleted(
        fen: String,
        analysis: EngineAnalysis,
        signals: ComplexitySignals = ComplexitySignals(),
        searchComplete: Boolean = analysis.searchComplete,
        moveIndex: Int = 0,
        requestId: Long? = null
    ): AutoMove3State {
        val acceptedRequest = requestId ?: searchResults.begin(fen)
        if (!searchResults.accept(acceptedRequest, fen, analysis)) return latestState
        val allocationMatchesPosition = lastAllocatedFen == fen.trim()
        val allocatedPhase = if (allocationMatchesPosition) lastAllocatedPhase else null
        val allocatedRules = if (allocationMatchesPosition) lastAllocatedRules else null
        lastAllocatedFen = null
        lastAllocatedPhase = null
        lastAllocatedRules = null
        val score = analysis.scoreDetail ?: parseLegacyScore(analysis.score)
        val currentEvaluationWhiteCp = (score as? EngineScore.Centipawn)?.value?.let { cp ->
            when (analysis.scorePerspective) {
                com.chesspilot.engine.ScorePerspective.WHITE -> cp
                com.chesspilot.engine.ScorePerspective.BLACK -> -cp
                com.chesspilot.engine.ScorePerspective.SIDE_TO_MOVE ->
                    if (fen.trim().split(Regex("\\s+")).getOrNull(1) == "b") -cp else cp
            }
        }
        val candidateScoresWhite = analysis.candidates.mapNotNull { candidate ->
            val cp = (candidate.score ?: EngineScore.Centipawn(candidate.scoreCentipawns)) as? EngineScore.Centipawn
                ?: return@mapNotNull null
            when (candidate.scorePerspective) {
                com.chesspilot.engine.ScorePerspective.WHITE -> cp.value
                com.chesspilot.engine.ScorePerspective.BLACK -> -cp.value
                com.chesspilot.engine.ScorePerspective.SIDE_TO_MOVE ->
                    if (fen.trim().split(Regex("\\s+")).getOrNull(1) == "b") -cp.value else cp.value
            }
        }
        val volatilitySignal = previousEvaluationCp != null && currentEvaluationWhiteCp != null &&
            kotlin.math.abs(currentEvaluationWhiteCp - previousEvaluationCp!!) >= 120
        val effectiveSignals = signals.copy(
            evaluationHistoryCp = signals.evaluationHistoryCp.ifEmpty { listOfNotNull(previousEvaluationCp, currentEvaluationWhiteCp) },
            multiPvScoresCp = signals.multiPvScoresCp.ifEmpty { candidateScoresWhite },
            multiPvScores = signals.multiPvScores.ifEmpty { analysis.candidates.mapNotNull { it.score } },
            tacticalThreatCount = maxOf(signals.tacticalThreatCount, if (volatilitySignal) 1 else 0),
            searchStable = signals.searchStable ?: (analysis.depth != null && analysis.depth >= 12 && analysis.principalVariationUci.isNotEmpty())
        )
        val rules = allocatedRules
            ?: (ChessRulesValidator.inspect(fen) as? ChessRulesResult.Valid)?.snapshot
        val phase = allocatedPhase ?: rules?.let { phases.detect(fen, it) }
        val complexity = complexityAnalyzer.analyze(fen, effectiveSignals, rules)
        latestComplexitySignals = effectiveSignals
        val mate = mateIntelligence.assess(fen, score, analysis.principalVariationUci, searchComplete)
        val materialCount = fen.substringBefore(' ').count { it in "pnbrqkPNBRQK" }
        val terminal = GameTerminationDetector.inspect(fen)
        eventManager.observe(
            EventObservation(
                gameId = gameId,
                moveIndex = moveIndex,
                fen = fen,
                complexity = complexity,
                mate = mate,
                phase = phase,
                previousEvaluationCp = previousEvaluationCp,
                currentEvaluationCp = currentEvaluationWhiteCp,
                simplifiedFromPieceCount = previousMaterialCount?.takeIf { it - materialCount >= 4 },
                terminalResult = terminal?.result,
                tacticalOpportunity = candidateScoresWhite.size >= 2 &&
                    (candidateScoresWhite.maxOrNull()!! - candidateScoresWhite.minOrNull()!!) >= 140 &&
                    complexity?.category in setOf(ComplexityCategory.HIGH, ComplexityCategory.VERY_HIGH, ComplexityCategory.CRITICAL),
                defensivePosition = complexity?.let { snapshot ->
                    snapshot.legalMoveCount <= 8 && snapshot.category in setOf(
                        ComplexityCategory.HIGH, ComplexityCategory.VERY_HIGH, ComplexityCategory.CRITICAL
                    )
                } == true,
                humanProfile = profile
            )
        )
        previousEvaluationCp = currentEvaluationWhiteCp
        previousMaterialCount = materialCount
        lastAnalyzedPhase = phase
        lastAnalyzedComplexity = complexity
        if (phase != null && phase.transitioned) {
            phaseTransitions += phase
            if (phaseTransitions.size > 256) phaseTransitions.removeAt(0)
        }
        latestState = AutoMove3State(
            phase, complexity, mate, latestState.allocation, eventManager.eventsForGame(gameId), analysis,
            moveQuality = latestState.moveQuality,
            benchmark = humanMode.benchmark(),
            phaseHistory = phaseTransitions.toList(),
            lastSearchAllocationMs = pendingSearchBudgetMs,
            lastSearchTimeMs = analysis.searchTimeMs,
            lastSearchPhase = phase,
            lastSearchComplexity = complexity
        )
        pendingSearchBudgetMs = null
        lastAllocatedBudgetMs = null
        return latestState
    }

    @Synchronized
    fun evaluatePlayedMove(
        beforeFen: String,
        playedMoveUci: String,
        afterAnalysis: EngineAnalysis,
        tacticalBrillianceValidated: Boolean = false,
        moveIndex: Int = 0,
        trackInHumanSession: Boolean = true
    ): MoveQualityAssessment {
        val before = searchResults.latestFor(beforeFen)
        val afterScore = afterAnalysis.scoreDetail ?: afterAnalysis.score?.let(::parseLegacyScore)
        // Conservative automatic proof: a non-top MultiPV move was close to
        // the engine's top choice in a complex position and the resulting
        // opponent-to-move analysis validates a forced mate for the mover.
        val validatedBrilliance = profile != HumanEloProfile.ELO_100 && (
            tacticalBrillianceValidated ||
                MaterialSacrificeValidator.isValidated(beforeFen, playedMoveUci, before, afterAnalysis)
            )
        val beforeScore = before?.scoreDetail ?: before?.score?.let(::parseLegacyScore)
        val beforeBoard = runCatching { Board().apply { loadFromFen(beforeFen) } }.getOrNull()
        val mover = beforeBoard?.sideToMove
        val afterFen = beforeBoard?.let { board ->
            runCatching {
                check(board.doMove(Move(playedMoveUci, board.sideToMove), true))
                board.getFen()
            }.getOrNull()
        }
        val assessment = moveQualityAnalyzer.classify(
            playedMoveUci = playedMoveUci,
            bestMoveUci = before?.bestMoveUci,
            beforeScore = beforeScore,
            afterScore = afterScore,
            tacticalBrillianceValidated = validatedBrilliance,
            beforePerspective = before?.scorePerspective ?: com.chesspilot.engine.ScorePerspective.SIDE_TO_MOVE,
            afterPerspective = afterAnalysis.scorePerspective,
            beforeFen = beforeFen,
            afterFen = afterFen,
            mover = mover
        )
        if (trackInHumanSession) {
            humanQualityTracker.recordConfirmedMove("${beforeFen.trim()}|${playedMoveUci.lowercase()}", assessment.quality)
        }
        val phase = lastAnalyzedPhase
        val complexity = lastAnalyzedComplexity
        val mate = before?.let { mateIntelligence.assess(beforeFen, it.scoreDetail ?: it.score?.let(::parseLegacyScore), it.principalVariationUci, it.searchComplete) }
        eventManager.observe(
            EventObservation(
                gameId = gameId,
                moveIndex = moveIndex,
                fen = beforeFen,
                complexity = complexity,
                mate = mate,
                phase = phase,
                moveQuality = assessment,
                defensivePosition = complexity?.let { snapshot ->
                    snapshot.legalMoveCount <= 8 && snapshot.category in setOf(
                        ComplexityCategory.HIGH, ComplexityCategory.VERY_HIGH, ComplexityCategory.CRITICAL
                    )
                } == true,
                humanProfile = profile
            )
        )
        humanMode.record(
            HumanModeObservation(
                phase = phase?.phase ?: GamePhase3.PERTENGAHAN_GAME,
                tacticalPosition = complexity?.category in setOf(ComplexityCategory.HIGH, ComplexityCategory.VERY_HIGH, ComplexityCategory.CRITICAL),
                selectedMoveWasBest = playedMoveUci.equals(before?.bestMoveUci, true),
                centipawnLoss = assessment.centipawnLoss,
                selectedRank = before?.candidates?.firstOrNull { it.moveUci.equals(playedMoveUci, true) }?.multipv,
                repeatedPositionKey = beforeFen.trim(),
                selectedMoveUci = playedMoveUci
            )
        )
        latestState = latestState.copy(
            events = eventManager.eventsForGame(gameId),
            moveQuality = assessment,
            benchmark = humanMode.benchmark()
        )
        return assessment
    }

    @Synchronized fun confirmEventForPlayback(eventId: String): ThinkingEvent? {
        eventManager.transition(eventId, ThinkingEventStatus.VALIDATING) ?: return null
        val confirmed = eventManager.transition(eventId, ThinkingEventStatus.CONFIRMED) ?: return null
        val pending = eventManager.transition(eventId, ThinkingEventStatus.PLAYBACK_PENDING) ?: confirmed
        latestState = latestState.copy(events = eventManager.eventsForGame(gameId))
        return pending
    }

    @Synchronized fun markEventPlaying(eventId: String): ThinkingEvent? =
        eventManager.transition(eventId, ThinkingEventStatus.PLAYING).also {
            latestState = latestState.copy(events = eventManager.eventsForGame(gameId))
        }

    @Synchronized fun completeEvent(eventId: String): ThinkingEvent? =
        eventManager.transition(eventId, ThinkingEventStatus.COMPLETED).also {
            latestState = latestState.copy(events = eventManager.eventsForGame(gameId))
        }

    @Synchronized fun cancelEvent(eventId: String): ThinkingEvent? =
        eventManager.transition(eventId, ThinkingEventStatus.CANCELLED).also {
            latestState = latestState.copy(events = eventManager.eventsForGame(gameId))
        }

    @Synchronized fun currentState(): AutoMove3State = latestState
    @Synchronized fun humanQualitySnapshot(): HumanModeSessionSnapshot = humanQualityTracker.snapshot()
    @Synchronized fun restoreHumanQualitySession(snapshot: HumanModeSessionSnapshot): Boolean =
        humanQualityTracker.restore(snapshot, allowGameIdRebind = true)
    @Synchronized fun latestValidAnalysis(fen: String): EngineAnalysis? = searchResults.latestFor(fen)
    @Synchronized fun events(): List<ThinkingEvent> = eventManager.eventsForGame(gameId)
    @Synchronized fun phaseHistory(): List<GamePhaseSnapshot> = phaseTransitions.toList()
    @Synchronized fun recordSearchRecovery(fen: String, moveIndex: Int) {
        eventManager.observe(EventObservation(gameId = gameId, moveIndex = moveIndex, fen = fen, searchRecovered = true))
        latestState = latestState.copy(events = eventManager.eventsForGame(gameId))
    }
    @Synchronized fun invalidateSearch() = searchResults.invalidate()

    private fun parseLegacyScore(value: String?): EngineScore? {
        val parts = value?.split(' ') ?: return null
        val number = parts.getOrNull(1)?.toIntOrNull() ?: return null
        return when (parts.firstOrNull()) {
            "cp" -> EngineScore.Centipawn(number)
            "mate" -> EngineScore.Mate(number)
            else -> null
        }
    }
}
