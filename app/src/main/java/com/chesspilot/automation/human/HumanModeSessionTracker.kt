package com.chesspilot.automation.human

import com.chesspilot.intelligence.MoveQuality

/** Per-game statistical targets. They guide selection but never override legality or tactical constraints. */
data class HumanQualityTarget(val ranges: Map<MoveQuality, IntRange>) {
    companion object {
        fun forProfile(profile: HumanEloProfile): HumanQualityTarget = when (profile) {
            HumanEloProfile.ELO_100 -> HumanQualityTarget(mapOf(
                MoveQuality.BEST to 1..2,
                MoveQuality.EXCELLENT to 2..3,
                MoveQuality.GOOD to 2..3,
                MoveQuality.INACCURACY to 1..3,
                MoveQuality.MISTAKE to 1..3,
                MoveQuality.BLUNDER to 0..3
            ))
            HumanEloProfile.ELO_1000 -> HumanQualityTarget(mapOf(
                MoveQuality.BRILLIANT to 0..1,
                MoveQuality.BEST to 2..3,
                MoveQuality.EXCELLENT to 2..4,
                MoveQuality.GOOD to 2..5,
                MoveQuality.INACCURACY to 2..5,
                MoveQuality.MISTAKE to 2..5,
                MoveQuality.BLUNDER to 2..3
            ))
            HumanEloProfile.ELO_2000 -> HumanQualityTarget(mapOf(
                MoveQuality.BRILLIANT to 2..3,
                MoveQuality.BEST to 5..20,
                MoveQuality.EXCELLENT to 3..5,
                MoveQuality.GOOD to 5..8,
                MoveQuality.INACCURACY to 1..3,
                MoveQuality.MISTAKE to 2..4,
                MoveQuality.BLUNDER to 0..1
            ))
            HumanEloProfile.ELO_3000 -> HumanQualityTarget(mapOf(
                MoveQuality.BRILLIANT to 0..3,
                MoveQuality.BEST to 20..100,
                MoveQuality.EXCELLENT to 5..30,
                MoveQuality.GOOD to 5..30,
                MoveQuality.INACCURACY to 0..3,
                MoveQuality.MISTAKE to 0..2,
                MoveQuality.BLUNDER to 0..1
            ))
            HumanEloProfile.STOCKFISH -> HumanQualityTarget(emptyMap())
        }
    }
}

data class HumanModeSessionSnapshot(
    val gameId: String,
    val profile: HumanEloProfile,
    val counts: Map<MoveQuality, Int>,
    val targets: Map<MoveQuality, IntRange>,
    val confirmedMoveCount: Int,
    val recordedMoveKeys: Set<String> = emptySet()
) {
    fun count(quality: MoveQuality): Int = counts[quality] ?: 0
}

/** Counts confirmed moves once per stable move key; candidate predictions are never recorded as outcomes. */
class HumanModeSessionTracker(
    gameId: String,
    private val profile: HumanEloProfile
) {
    private var gameId: String = gameId
    private val counts = MoveQuality.values().associateWith { 0 }.toMutableMap()
    private val recordedMoveKeys = LinkedHashSet<String>()
    private val target = HumanQualityTarget.forProfile(profile)

    @Synchronized
    fun recordConfirmedMove(moveKey: String, quality: MoveQuality): Boolean {
        if (profile == HumanEloProfile.STOCKFISH || moveKey.isBlank() || quality == MoveQuality.UNCLASSIFIED) return false
        if (profile == HumanEloProfile.ELO_100 && quality == MoveQuality.BRILLIANT) return false
        if (!recordedMoveKeys.add(moveKey)) return false
        counts[quality] = (counts[quality] ?: 0) + 1
        // Bound memory in long-running or resumed sessions while retaining idempotency for recent moves.
        if (recordedMoveKeys.size > 2048) recordedMoveKeys.remove(recordedMoveKeys.first())
        return true
    }

    @Synchronized
    fun snapshot(): HumanModeSessionSnapshot = HumanModeSessionSnapshot(
        gameId = gameId,
        profile = profile,
        counts = counts.toMap(),
        targets = target.ranges,
        confirmedMoveCount = counts.values.sum(),
        recordedMoveKeys = recordedMoveKeys.toSet()
    )

    /** Restore only verified outcomes. Rebinding is used when a transient automation
     * coordinator is recreated while the durable recorded-game identity stays stable. */
    @Synchronized
    fun restore(snapshot: HumanModeSessionSnapshot, allowGameIdRebind: Boolean = false): Boolean {
        if (profile != snapshot.profile || recordedMoveKeys.isNotEmpty()) return false
        if (gameId != snapshot.gameId && !allowGameIdRebind) return false
        if (allowGameIdRebind) gameId = snapshot.gameId
        counts.keys.forEach { quality -> counts[quality] = (snapshot.counts[quality] ?: 0).coerceAtLeast(0) }
        recordedMoveKeys.clear()
        recordedMoveKeys.addAll(snapshot.recordedMoveKeys.filter(String::isNotBlank))
        // Older snapshots without idempotency keys are not safe to restore as live
        // state because a later callback could count an already archived move again.
        if (recordedMoveKeys.isEmpty() && snapshot.confirmedMoveCount > 0) {
            counts.keys.forEach { counts[it] = 0 }
            return false
        }
        return true
    }

    companion object {
        /** Reconstructs session counts from move metadata persisted by GameRecorder. */
        fun fromRecordedGame(
            game: com.chesspilot.recording.RecordedGame,
            profile: HumanEloProfile
        ): HumanModeSessionSnapshot? {
            if (profile == HumanEloProfile.STOCKFISH) return null
            val tracker = HumanModeSessionTracker(game.id, profile)
            val gameProfileMatches = game.humanModeElo == profile.label || game.humanModeElo == profile.name
            game.moves.forEach { move ->
                val metadata = move.analysis ?: return@forEach
                // Never reconstruct from opponent moves or legacy records that lack
                // explicit side-control provenance; their profile label alone is insufficient.
                if (metadata.humanModeControlled != true) return@forEach
                val moveProfileMatches = metadata.humanMode == profile.label || metadata.humanMode == profile.name ||
                    (metadata.humanMode == null && gameProfileMatches)
                if (!moveProfileMatches) return@forEach
                val rawQuality = metadata.moveQuality ?: metadata.reviewLabel ?: return@forEach
                val quality = when (rawQuality.uppercase()) {
                    "BEST", "BEST_MOVE" -> MoveQuality.BEST
                    "EXCELLENT" -> MoveQuality.EXCELLENT
                    "GOOD" -> MoveQuality.GOOD
                    "INACCURACY" -> MoveQuality.INACCURACY
                    "MISTAKE" -> MoveQuality.MISTAKE
                    "BLUNDER" -> MoveQuality.BLUNDER
                    "BRILLIANT" -> MoveQuality.BRILLIANT
                    else -> MoveQuality.UNCLASSIFIED
                }
                if (quality == MoveQuality.UNCLASSIFIED) return@forEach
                val beforeFen = move.fenBefore.ifBlank { return@forEach }
                tracker.recordConfirmedMove("${beforeFen.trim()}|${move.uci.lowercase()}", quality)
            }
            return tracker.snapshot().takeIf { it.confirmedMoveCount > 0 }
        }
    }
}
