package com.chesspilot.recording

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Pure integrity guards shared by archive decoding and unit tests. */
object GameArchiveIntegrity {
    fun missingMovesArray(): Nothing = throw IOException(
        "Entri game tidak memiliki array moves; arsip ditolak agar riwayat tidak hilang"
    )

    fun invalidMoveObject(index: Int): Nothing = throw IOException(
        "Move record ke-$index bukan objek JSON; arsip ditolak"
    )

    fun requiredMoveField(index: Int, field: String, value: String): String =
        value.takeIf(String::isNotBlank)
            ?: throw IOException("Move record ke-$index tidak memiliki $field")
}

/** Storage contract so recorder execution can be tested independently from Android files. */
interface GameRecordingPersistence {
    fun load(): List<RecordedGame>
    fun upsert(game: RecordedGame)
    fun delete(gameId: String)
}

/** Atomic, app-private persistence for active and completed recordings. */
class GameRecordingStore(context: Context) : GameRecordingPersistence {
    private val archiveFile = File(context.filesDir, "chesspilot_recorded_games.json")
    private val atomicFile = AtomicFile(archiveFile)

    /**
     * A missing archive is a valid empty state. Any existing-but-unreadable
     * archive is an error: callers must not treat corruption as an empty list,
     * because a subsequent upsert would overwrite recoverable history.
     */
    @Synchronized
    override fun load(): List<RecordedGame> {
        return try {
            atomicFile.openRead().bufferedReader().use { reader ->
                val raw = reader.readText()
                if (raw.isBlank()) throw IOException("Arsip game kosong/rusak")
                val root = try { JSONObject(raw) } catch (error: Exception) {
                    throw IOException("Format arsip game tidak valid", error)
                }
                val array = root.optJSONArray("games")
                    ?: throw IOException("Arsip game tidak memiliki array 'games'")
                buildList {
                    for (index in 0 until array.length()) {
                        val item = array.optJSONObject(index)
                            ?: throw IOException("Entri game ke-$index tidak valid")
                        try {
                            add(decodeGame(item))
                        } catch (error: Exception) {
                            throw IOException("Entri game ke-$index gagal dibaca", error)
                        }
                    }
                }
            }
        } catch (error: FileNotFoundException) {
            val backupExists = File(archiveFile.path + ".bak").exists()
            if (!archiveFile.exists() && !backupExists) emptyList()
            else throw IOException("Arsip game ada tetapi tidak dapat dibuka; penulisan diblokir", error)
        } catch (error: IOException) {
            throw error
        } catch (error: Exception) {
            throw IOException("Gagal membaca arsip game; penulisan diblokir untuk melindungi data", error)
        }
    }

    @Synchronized
    private fun save(games: List<RecordedGame>) {
        val root = JSONObject().put("version", 3).put("games", JSONArray().apply {
            games.forEach { put(encodeGame(it)) }
        })
        val stream = atomicFile.startWrite()
        try {
            stream.write(root.toString().toByteArray(Charsets.UTF_8))
            stream.fd.sync()
            atomicFile.finishWrite(stream)
        } catch (error: Throwable) {
            atomicFile.failWrite(stream)
            throw error
        }
    }

    @Synchronized
    override fun upsert(game: RecordedGame) {
        val current = load().filterNot { it.id == game.id }
        save(listOf(game) + current)
    }

    @Synchronized
    override fun delete(gameId: String) = save(load().filterNot { it.id == gameId })

    @Synchronized
    fun updateMoveAnalysis(gameId: String, ply: Int, metadata: RecordedAnalysisMetadata): Boolean {
        val games = load()
        val target = games.firstOrNull { it.id == gameId } ?: return false
        if (target.moves.none { it.ply == ply }) return false
        val updated = target.copy(moves = target.moves.map { move ->
            if (move.ply != ply) move else {
                val previous = move.analysis ?: RecordedAnalysisMetadata()
                move.copy(analysis = previous.copy(
                    phase = metadata.phase ?: previous.phase,
                    complexity = metadata.complexity ?: previous.complexity,
                    budgetAllocatedMs = metadata.budgetAllocatedMs ?: previous.budgetAllocatedMs,
                    budgetConsumedMs = metadata.budgetConsumedMs ?: previous.budgetConsumedMs,
                    engineScore = metadata.engineScore ?: previous.engineScore,
                    mateDistance = metadata.mateDistance ?: previous.mateDistance,
                    searchDepth = metadata.searchDepth ?: previous.searchDepth,
                    humanMode = metadata.humanMode ?: previous.humanMode,
                    humanModeControlled = metadata.humanModeControlled ?: previous.humanModeControlled,
                    eventIds = if (metadata.eventIds.isEmpty()) previous.eventIds else (previous.eventIds + metadata.eventIds).distinct(),
                    moveQuality = metadata.moveQuality ?: previous.moveQuality,
                    bestMoveUci = metadata.bestMoveUci ?: previous.bestMoveUci,
                    missedWin = metadata.missedWin ?: previous.missedWin,
                    missedMate = metadata.missedMate ?: previous.missedMate,
                    reviewLabel = metadata.reviewLabel ?: previous.reviewLabel,
                    accuracyContribution = if (metadata.reviewLabel != null) metadata.accuracyContribution else metadata.accuracyContribution ?: previous.accuracyContribution,
                    centipawnLoss = if (metadata.reviewLabel != null) metadata.centipawnLoss else metadata.centipawnLoss ?: previous.centipawnLoss
                ))
            }
        })
        save(games.map { if (it.id == gameId) updated else it })
        return true
    }

    private fun encodeGame(game: RecordedGame) = JSONObject()
        .put("id", game.id)
        .put("createdAtMs", game.createdAtMs)
        .put("updatedAtMs", game.updatedAtMs)
        .put("initialFen", game.initialFen)
        .put("whitePlayer", game.whitePlayer)
        .put("blackPlayer", game.blackPlayer)
        .put("result", game.result)
        .put("terminationReason", game.terminationReason)
        .put("durationMs", game.durationMs)
        .put("recordingStatus", game.recordingStatus)
        .put("source", game.source)
        .put("humanModeElo", game.humanModeElo)
        .put("opening", game.opening?.let { opening -> JSONObject()
            .put("selectedOpeningId", opening.selectedOpeningId)
            .put("selectedOpeningName", opening.selectedOpeningName)
            .put("actualOpeningName", opening.actualOpeningName)
            .put("eco", opening.eco)
            .put("variation", opening.variation)
            .put("state", opening.state)
            .put("lastMatchingPly", opening.lastMatchingPly)
            .put("manuallyCancelled", opening.manuallyCancelled)
            .put("actualOpeningId", opening.actualOpeningId)
            .put("openingPolicy", opening.openingPolicy)
            .put("selectionMode", opening.selectionMode)
        })
        .put("moves", JSONArray().apply {
            game.moves.forEach { move ->
                put(JSONObject()
                    .put("ply", move.ply)
                    .put("side", move.side)
                    .put("san", move.san)
                    .put("uci", move.uci)
                    .put("fenAfter", move.fenAfter)
                    .put("timestampMs", move.timestampMs)
                    .put("fenBefore", move.fenBefore)
                    .apply {
                        move.opening?.let { metadata ->
                            put("opening", JSONObject()
                                .put("openingId", metadata.openingId)
                                .put("openingName", metadata.openingName)
                                .put("variationId", metadata.variationId)
                                .put("variationName", metadata.variationName)
                                .put("isBookMove", metadata.isBookMove)
                                .put("wasDeviation", metadata.wasDeviation))
                        }
                        move.analysis?.let { metadata ->
                            put("analysis", JSONObject()
                                .put("phase", metadata.phase)
                                .put("complexity", metadata.complexity)
                                .put("budgetAllocatedMs", metadata.budgetAllocatedMs)
                                .put("budgetConsumedMs", metadata.budgetConsumedMs)
                                .put("engineScore", metadata.engineScore)
                                .put("mateDistance", metadata.mateDistance)
                                .put("searchDepth", metadata.searchDepth)
                                .put("humanMode", metadata.humanMode)
                                .put("humanModeControlled", metadata.humanModeControlled)
                                .put("eventIds", JSONArray(metadata.eventIds))
                                .put("moveQuality", metadata.moveQuality)
                                .put("bestMoveUci", metadata.bestMoveUci)
                                .put("centipawnLoss", metadata.centipawnLoss)
                                .put("accuracyContribution", metadata.accuracyContribution)
                                .put("missedWin", metadata.missedWin)
                                .put("missedMate", metadata.missedMate)
                                .put("reviewLabel", metadata.reviewLabel))
                        }
                    })
            }
        })

    private fun decodeGame(json: JSONObject): RecordedGame {
        val moves = json.optJSONArray("moves") ?: GameArchiveIntegrity.missingMovesArray()
        return RecordedGame(
            id = json.getString("id"),
            createdAtMs = json.optLong("createdAtMs"),
            updatedAtMs = json.optLong("updatedAtMs"),
            initialFen = json.getString("initialFen"),
            moves = buildList {
                var previousFen = json.getString("initialFen")
                for (index in 0 until moves.length()) {
                    val item = moves.optJSONObject(index) ?: GameArchiveIntegrity.invalidMoveObject(index)
                    val moveUci = GameArchiveIntegrity.requiredMoveField(index, "UCI", item.optString("uci"))
                    val moveFenAfter = GameArchiveIntegrity.requiredMoveField(index, "fenAfter", item.optString("fenAfter"))
                    add(RecordedMove(
                        ply = item.optInt("ply", index + 1),
                        side = item.optString("side", ""),
                        san = item.optString("san", "?"),
                        uci = moveUci,
                        fenAfter = moveFenAfter,
                        timestampMs = item.optLong("timestampMs"),
                        analysis = item.optJSONObject("analysis")?.let { metadata ->
                            val eventArray = metadata.optJSONArray("eventIds") ?: JSONArray()
                            RecordedAnalysisMetadata(
                                phase = metadata.optString("phase").takeIf(String::isNotBlank),
                                complexity = metadata.optString("complexity").takeIf(String::isNotBlank),
                                budgetAllocatedMs = metadata.optLong("budgetAllocatedMs").takeIf { metadata.has("budgetAllocatedMs") },
                                budgetConsumedMs = metadata.optLong("budgetConsumedMs").takeIf { metadata.has("budgetConsumedMs") },
                                engineScore = metadata.optString("engineScore").takeIf(String::isNotBlank),
                                mateDistance = metadata.optInt("mateDistance").takeIf { metadata.has("mateDistance") },
                                searchDepth = metadata.optInt("searchDepth").takeIf { metadata.has("searchDepth") },
                                humanMode = metadata.optString("humanMode").takeIf(String::isNotBlank),
                                humanModeControlled = if (metadata.has("humanModeControlled")) metadata.optBoolean("humanModeControlled") else null,
                                eventIds = buildList { for (eventIndex in 0 until eventArray.length()) add(eventArray.optString(eventIndex)) },
                                moveQuality = metadata.optString("moveQuality").takeIf(String::isNotBlank),
                                bestMoveUci = metadata.optString("bestMoveUci").takeIf(String::isNotBlank),
                                centipawnLoss = metadata.optInt("centipawnLoss").takeIf { metadata.has("centipawnLoss") },
                                accuracyContribution = metadata.optDouble("accuracyContribution").takeIf { metadata.has("accuracyContribution") },
                                missedWin = if (metadata.has("missedWin")) metadata.optBoolean("missedWin") else null,
                                missedMate = if (metadata.has("missedMate")) metadata.optBoolean("missedMate") else null,
                                reviewLabel = metadata.optString("reviewLabel").takeIf(String::isNotBlank)
                            )
                        },
                        fenBefore = item.optString("fenBefore", previousFen).ifBlank { previousFen },
                        opening = item.optJSONObject("opening")?.let { metadata -> RecordedOpeningMoveMetadata(
                            openingId = metadata.optString("openingId").takeIf(String::isNotBlank),
                            openingName = metadata.optString("openingName").takeIf(String::isNotBlank),
                            variationId = metadata.optString("variationId").takeIf(String::isNotBlank),
                            variationName = metadata.optString("variationName").takeIf(String::isNotBlank),
                            isBookMove = metadata.optBoolean("isBookMove", false),
                            wasDeviation = metadata.optBoolean("wasDeviation", false)
                        ) }
                    ))
                    previousFen = moveFenAfter
                }
            },
            whitePlayer = json.optString("whitePlayer", ""),
            blackPlayer = json.optString("blackPlayer", ""),
            result = json.optString("result", "*"),
            terminationReason = json.optString("terminationReason", ""),
            durationMs = json.optLong("durationMs"),
            recordingStatus = json.optString("recordingStatus", RecordedGame.STATUS_INTERRUPTED),
            source = json.optString("source", RecordedGame.SOURCE_LIVE),
            humanModeElo = json.optString("humanModeElo").takeIf(String::isNotBlank),
            opening = json.optJSONObject("opening")?.let { opening -> RecordedOpeningMetadata(
                selectedOpeningId = opening.optString("selectedOpeningId").takeIf(String::isNotBlank),
                selectedOpeningName = opening.optString("selectedOpeningName").takeIf(String::isNotBlank),
                actualOpeningName = opening.optString("actualOpeningName").takeIf(String::isNotBlank),
                eco = opening.optString("eco").takeIf(String::isNotBlank),
                variation = opening.optString("variation").takeIf(String::isNotBlank),
                state = opening.optString("state", "NOT_STARTED"),
                lastMatchingPly = opening.optInt("lastMatchingPly").takeIf { opening.has("lastMatchingPly") },
                manuallyCancelled = opening.optBoolean("manuallyCancelled", false),
                actualOpeningId = opening.optString("actualOpeningId").takeIf(String::isNotBlank),
                openingPolicy = opening.optString("openingPolicy").takeIf(String::isNotBlank),
                selectionMode = opening.optString("selectionMode").takeIf(String::isNotBlank)
            ) }
        )
    }
}
