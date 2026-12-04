package com.chesspilot.intelligence

import com.chesspilot.engine.EngineAnalysis

/** Rejects late callbacks unless they belong to the currently active request and exact FEN. */
class SearchResultManager {
    private var generation = 0L
    private var activeFen: String? = null
    private var latest: Pair<String, EngineAnalysis>? = null

    @Synchronized fun begin(fen: String): Long {
        generation++
        activeFen = fen.trim()
        return generation
    }

    @Synchronized fun accept(requestId: Long, fen: String, result: EngineAnalysis): Boolean {
        if (requestId != generation || activeFen != fen.trim()) return false
        latest = fen.trim() to result
        return true
    }

    @Synchronized fun latestFor(fen: String): EngineAnalysis? =
        latest?.takeIf { it.first == fen.trim() }?.second

    @Synchronized fun invalidate() { generation++; activeFen = null }
}
