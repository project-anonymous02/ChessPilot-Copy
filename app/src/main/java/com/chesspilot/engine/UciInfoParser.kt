package com.chesspilot.engine

data class UciInfo(
    val depth: Int?,
    val score: String?,
    val principalVariation: List<String>,
    val multipv: Int = 1,
    /** Compatibility field for existing candidate selection; mate is also retained in engineScore. */
    val scoreCentipawns: Int? = null,
    val engineScore: EngineScore? = null,
    val scorePerspective: ScorePerspective = ScorePerspective.SIDE_TO_MOVE,
    val selectiveDepth: Int? = null,
    val nodes: Long? = null,
    val nodesPerSecond: Long? = null,
    val searchTimeMs: Long? = null,
    val lowerBound: Boolean = false,
    val upperBound: Boolean = false
)

/** Defensive parser for the UCI info fields used by analysis and diagnostics. */
object UciInfoParser {
    private val movePattern = Regex("^[a-h][1-8][a-h][1-8][qrbn]?$", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("\\s+")

    fun parseInfo(line: String): UciInfo? {
        if (!line.startsWith("info ")) return null
        val tokens = line.trim().split(whitespace)
        if (tokens.firstOrNull() != "info") return null
        fun intField(name: String, min: Int = 0): Int? {
            val index = tokens.indexOf(name)
            if (index < 0) return null
            return tokens.getOrNull(index + 1)?.toIntOrNull()?.takeIf { it >= min }
        }
        fun longField(name: String): Long? {
            val index = tokens.indexOf(name)
            if (index < 0) return null
            return tokens.getOrNull(index + 1)?.toLongOrNull()?.takeIf { it >= 0L }
        }
        val depthIndex = tokens.indexOf("depth")
        val depth = if (depthIndex >= 0) tokens.getOrNull(depthIndex + 1)?.toIntOrNull()?.takeIf { it > 0 } ?: return null else null
        val scoreIndex = tokens.indexOf("score")
        val scoreKind = tokens.getOrNull(scoreIndex + 1)
        val scoreValue = tokens.getOrNull(scoreIndex + 2)?.toIntOrNull()
        if (scoreIndex >= 0 && (scoreKind !in setOf("cp", "mate") || scoreValue == null)) return null
        val engineScore = when {
            scoreIndex < 0 -> null
            scoreKind == "cp" -> EngineScore.Centipawn(scoreValue!!)
            else -> EngineScore.Mate(scoreValue!!)
        }
        val compatibilityCp = when (engineScore) {
            is EngineScore.Centipawn -> engineScore.value
            is EngineScore.Mate -> if (engineScore.distance >= 0) {
                100_000 - engineScore.distance.coerceAtMost(99_999)
            } else {
                -100_000 - engineScore.distance.coerceAtLeast(-99_999)
            }
            null -> null
        }
        val multipvIndex = tokens.indexOf("multipv")
        val multipv = if (multipvIndex >= 0) tokens.getOrNull(multipvIndex + 1)?.toIntOrNull()
            ?.takeIf { it in 1..256 } ?: return null else 1
        val pvIndex = tokens.indexOf("pv")
        val pv = if (pvIndex >= 0) tokens.drop(pvIndex + 1).takeWhile { movePattern.matches(it) } else emptyList()
        if (pvIndex >= 0 && pv.isEmpty()) return null
        val selectiveDepth = if (tokens.contains("seldepth")) intField("seldepth", 1) ?: return null else null
        val nodes = if (tokens.contains("nodes")) longField("nodes") ?: return null else null
        val nps = if (tokens.contains("nps")) longField("nps") ?: return null else null
        val time = if (tokens.contains("time")) longField("time") ?: return null else null
        if (depth == null && engineScore == null && pv.isEmpty() && selectiveDepth == null && nodes == null) return null
        return UciInfo(
            depth = depth,
            score = if (engineScore == null) null else "$scoreKind $scoreValue",
            principalVariation = pv,
            multipv = multipv,
            scoreCentipawns = compatibilityCp,
            engineScore = engineScore,
            selectiveDepth = selectiveDepth,
            nodes = nodes,
            nodesPerSecond = nps,
            searchTimeMs = time,
            lowerBound = tokens.contains("lowerbound"),
            upperBound = tokens.contains("upperbound")
        )
    }

    fun parseBestMove(line: String): Pair<String, String?>? {
        val tokens = line.trim().split(whitespace)
        if (tokens.size < 2 || tokens[0] != "bestmove") return null
        val best = tokens[1]
        if (best != "(none)" && !movePattern.matches(best)) return null
        val ponderIndex = tokens.indexOf("ponder")
        val ponder = if (ponderIndex >= 0) tokens.getOrNull(ponderIndex + 1)?.takeIf(movePattern::matches) ?: return null else null
        return best to ponder
    }
}
