package com.chesspilot.opening

import com.chesspilot.automation.human.HumanEloProfile

/** Catalog-backed automatic opening repertoire policy for Human Mode. */
data class OpeningPolicy(
    val repertoireIds: Set<String>,
    val maxPly: Int,
    val strictBookExecution: Boolean = true,
    val allowTranspositions: Boolean = true,
    val allowDeviation: Boolean = true
)

/**
 * These stable IDs identify repertoire roots in the bundled catalog. Their family
 * shards supply the actual legal continuations; no opening names are hardcoded.
 */
object OpeningPolicyResolver {
    private val KING_PAWN = "B00-836"
    private val RETI = "A09-270"
    private val ENGLISH = "A10-279"
    private val CARO_KANN = "B10-1085"
    private val SICILIAN = "B20-1195"
    private val FRENCH = "C00-1604"

    fun resolve(profile: HumanEloProfile, color: OpeningPlayerColor): OpeningPolicy? = when (profile) {
        HumanEloProfile.STOCKFISH -> null
        HumanEloProfile.ELO_100 -> OpeningPolicy(
            repertoireIds = setOf(KING_PAWN),
            maxPly = 1,
            strictBookExecution = true,
            allowTranspositions = false,
            allowDeviation = true
        )
        HumanEloProfile.ELO_1000 -> OpeningPolicy(
            repertoireIds = if (color == OpeningPlayerColor.WHITE) setOf(KING_PAWN, RETI)
                else setOf(CARO_KANN, SICILIAN),
            maxPly = 8,
            strictBookExecution = true,
            allowTranspositions = true,
            allowDeviation = true
        )
        HumanEloProfile.ELO_2000 -> OpeningPolicy(
            repertoireIds = if (color == OpeningPlayerColor.WHITE) setOf(KING_PAWN, RETI, ENGLISH)
                else setOf(CARO_KANN, SICILIAN, FRENCH),
            maxPly = 16,
            strictBookExecution = true,
            allowTranspositions = true,
            allowDeviation = true
        )
        HumanEloProfile.ELO_3000 -> OpeningPolicy(
            repertoireIds = if (color == OpeningPlayerColor.WHITE) setOf(KING_PAWN, RETI, ENGLISH)
                else setOf(CARO_KANN, SICILIAN, FRENCH),
            maxPly = 24,
            strictBookExecution = true,
            allowTranspositions = true,
            allowDeviation = true
        )
    }
}
