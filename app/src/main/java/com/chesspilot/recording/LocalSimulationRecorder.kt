package com.chesspilot.recording

import com.github.bhlangonijr.chesslib.Board
import java.util.UUID

/** Independent local-session writer; it never claims another recorder's active session. */
class LocalSimulationRecorder(private val store: GameRecordingStore) {
    private var active: RecordedGame? = null

    @Synchronized
    fun start(initialFen: String, playerLabel: String): RecordedGame? = runCatching {
        active?.let { interrupt("Local simulation replaced by a new session") }
        val normalized = Board().apply { loadFromFen(initialFen) }.getFen()
        store.load().filter {
            it.recordingStatus == RecordedGame.STATUS_RECORDING && it.source == RecordedGame.SOURCE_LOCAL_SIMULATION
        }.forEach { stale ->
            val now = System.currentTimeMillis()
            store.upsert(stale.copy(
                updatedAtMs = now,
                durationMs = (now - stale.createdAtMs).coerceAtLeast(0L),
                terminationReason = "Recovered as interrupted after app restart",
                recordingStatus = RecordedGame.STATUS_INTERRUPTED
            ))
        }
        if (GameTerminationDetector.inspect(normalized) != null) return null
        val now = System.currentTimeMillis()
        RecordedGame(
            id = UUID.randomUUID().toString(),
            createdAtMs = now,
            updatedAtMs = now,
            initialFen = normalized,
            moves = emptyList(),
            whitePlayer = playerLabel,
            blackPlayer = playerLabel,
            source = RecordedGame.SOURCE_LOCAL_SIMULATION
        ).also {
            store.upsert(it)
            active = it
        }
    }.getOrNull()

    @Synchronized
    fun recordPosition(fen: String, metadata: RecordedAnalysisMetadata): Boolean = runCatching {
        val game = refreshActive() ?: return false
        val normalized = Board().apply { loadFromFen(fen) }.getFen()
        if (normalized == game.finalFen) return true
        val transition = RecordedMoveResolver.resolve(game.finalFen, normalized) ?: run {
            interrupt("Local recording interrupted: non-adjacent board transition")
            return false
        }
        val now = System.currentTimeMillis()
        val move = RecordedMove(
            ply = game.moves.size + 1,
            side = if (game.finalFen.split(' ').getOrNull(1) == "w") "White" else "Black",
            san = transition.second,
            uci = transition.first,
            fenAfter = normalized,
            timestampMs = now,
            analysis = metadata,
            fenBefore = game.finalFen
        )
        game.copy(
            updatedAtMs = now,
            moves = game.moves + move,
            durationMs = (now - game.createdAtMs).coerceAtLeast(0L)
        ).also {
            store.upsert(it)
            active = it
        }
        true
    }.getOrDefault(false)

    @Synchronized
    fun updateLastMoveQuality(quality: String, eventIds: List<String> = emptyList()): Boolean = runCatching {
        val game = refreshActive() ?: return false
        val last = game.moves.lastOrNull() ?: return false
        val previousMetadata = last.analysis ?: RecordedAnalysisMetadata()
        val metadata = previousMetadata.copy(
            moveQuality = quality,
            eventIds = (previousMetadata.eventIds + eventIds).distinct()
        )
        val updated = game.copy(
            updatedAtMs = System.currentTimeMillis(),
            moves = game.moves.dropLast(1) + last.copy(analysis = metadata)
        )
        store.upsert(updated)
        active = updated
        true
    }.getOrDefault(false)

    @Synchronized
    fun completeIfTerminal(fen: String): Boolean = runCatching {
        val game = refreshActive() ?: return false
        val normalized = Board().apply { loadFromFen(fen) }.getFen()
        if (normalized != game.finalFen) return false
        val terminal = GameTerminationDetector.inspect(game) ?: return false
        val now = System.currentTimeMillis()
        store.upsert(game.copy(
            updatedAtMs = now,
            durationMs = (now - game.createdAtMs).coerceAtLeast(0L),
            result = terminal.result,
            terminationReason = terminal.reason,
            recordingStatus = RecordedGame.STATUS_COMPLETED
        ))
        active = null
        true
    }.getOrDefault(false)

    @Synchronized
    fun interrupt(reason: String): Boolean {
        val game = refreshActive() ?: return false
        val now = System.currentTimeMillis()
        val saved = runCatching {
            store.upsert(game.copy(
                updatedAtMs = now,
                durationMs = (now - game.createdAtMs).coerceAtLeast(0L),
                terminationReason = reason,
                recordingStatus = RecordedGame.STATUS_INTERRUPTED
            ))
        }.isSuccess
        active = null
        return saved
    }

    @Synchronized fun activeGameId(): String? = active?.id

    private fun refreshActive(): RecordedGame? {
        val id = active?.id ?: return null
        val latest = store.load().firstOrNull { it.id == id } ?: active
        active = latest
        return latest
    }
}
