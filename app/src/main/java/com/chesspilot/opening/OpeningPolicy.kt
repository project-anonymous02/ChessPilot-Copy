package com.chesspilot.opening

import com.chesspilot.automation.human.HumanEloProfile

/**
 * Catalog-backed automatic repertoire policy for one controlled player color.
 *
 * [maxBookPly] is an exclusive catalog-ply limit: a position at catalog ply N
 * may provide a move only when N is smaller than this value. It is deliberately
 * evaluated against the matched variation ply, not the live game's ply, so a
 * permitted transposition remains usable later in a game.
 */
data class OpeningPolicy(
    val repertoireIds: Set<String>,
    val playerColor: OpeningPlayerColor,
    val maxBookPly: Int,
    val strictBookExecution: Boolean = true,
    val allowTranspositions: Boolean = true,
    val allowDeviation: Boolean = true
) {
    init {
        require(repertoireIds.isNotEmpty()) { "An automatic opening policy needs at least one repertoire root" }
        require(maxBookPly > 0) { "maxBookPly must be positive" }
    }
}

/**
 * Stable root IDs from the bundled catalog. Root IDs resolve to complete
 * catalog families; move ownership is still determined from the live FEN and
 * legal indexed continuation, never from the root's display name or side tag.
 */
object OpeningPolicyResolver {
    private const val KINGS_PAWN = "B00-836"
    private const val RETI = "A09-270"
    private const val ENGLISH = "A10-279"
    private const val CARO_KANN = "B10-1085"
    private const val SICILIAN = "B20-1195"
    private const val FRENCH = "C00-1604"
    private const val RUY_LOPEZ = "C60-2619"
    private const val ITALIAN = "C50-2432"
    private const val SCOTCH = "C44-2324"
    private const val KINGS_INDIAN = "E61-3752"

    fun resolve(profile: HumanEloProfile, color: OpeningPlayerColor): OpeningPolicy? = when (profile) {
        HumanEloProfile.STOCKFISH -> null

        // Elo 100 has one White-only starter. Black follows the opponent and
        // immediately uses normal Human Mode; it must never be forced to play e4.
        HumanEloProfile.ELO_100 -> if (color == OpeningPlayerColor.WHITE) {
            policy(color, setOf(KINGS_PAWN), maxBookPly = 1, allowTranspositions = false)
        } else {
            null
        }

        // The same two repertoire identities work for either color. The index
        // returns only the move belonging to the selected color on its actual turn.
        HumanEloProfile.ELO_1000 -> policy(
            color,
            setOf(KINGS_PAWN, RETI),
            maxBookPly = 8
        )

        // Three established repertoires per color, with deeper continuation.
        HumanEloProfile.ELO_2000 -> policy(
            color,
            if (color == OpeningPlayerColor.WHITE) setOf(KINGS_PAWN, RETI, ENGLISH)
            else setOf(CARO_KANN, SICILIAN, FRENCH),
            maxBookPly = 16
        )

        // A narrower, more theoretical repertoire with a deeper book horizon.
        HumanEloProfile.ELO_3000 -> policy(
            color,
            if (color == OpeningPlayerColor.WHITE) setOf(RUY_LOPEZ, ITALIAN, SCOTCH)
            else setOf(CARO_KANN, SICILIAN, KINGS_INDIAN),
            maxBookPly = 24
        )
    }

    private fun policy(
        color: OpeningPlayerColor,
        repertoireIds: Set<String>,
        maxBookPly: Int,
        allowTranspositions: Boolean = true
    ) = OpeningPolicy(
        repertoireIds = repertoireIds,
        playerColor = color,
        maxBookPly = maxBookPly,
        strictBookExecution = true,
        allowTranspositions = allowTranspositions,
        allowDeviation = true
    )
}
