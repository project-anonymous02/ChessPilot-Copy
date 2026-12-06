package com.chesspilot.intelligence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.chesspilot.chess.ChessRulesValidator
import com.chesspilot.chess.ChessRulesResult

class GamePhaseIntelligenceTest {
    private val start = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    private val midEnd = "r3k2r/pp3ppp/2n1b3/3p4/3P4/2N1B3/PP3PPP/R3K2R w KQkq - 0 20"
    private val well = "4k2r/pp6/2n5/8/8/2N5/PP6/4K2R w - - 0 40"
    private val end = "4k3/8/8/8/8/8/4P3/4K2R w - - 0 40"

    @Test fun recognizesOpeningAndCarriesEvidence() {
        val result = GamePhaseIntelligence().detect(start)
        assertNotNull(result)
        assertEquals(GamePhase3.AWAL_GAME, result?.phase)
        assertTrue(result!!.confidence >= 0.68)
        assertTrue(result.evidence.legalMoveCount > 0)
    }

    @Test fun distinguishesMediumGameAndMiddlegame() {
        val medium = "r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3"
        val middlegame = "r2q1rk1/pp2bppp/2n1pn2/2pp4/3P4/2PBPN2/PP3PPP/RNBQ1RK1 w - - 0 25"
        assertEquals(GamePhase3.MEDIUM_GAME, GamePhaseIntelligence().detect(medium)?.phase)
        assertEquals(GamePhase3.PERTENGAHAN_GAME, GamePhaseIntelligence().detect(middlegame)?.phase)
    }

    @Test fun distinguishesLateGameAndEndgameLabels() {
        assertEquals(GamePhase3.PERTENGAHAN_AKHIR_GAME, GamePhaseIntelligence().detect(midEnd)?.phase)
        assertEquals(GamePhase3.WELL_GAME, GamePhaseIntelligence().detect(well)?.phase)
        assertEquals(GamePhase3.END_GAME, GamePhaseIntelligence().detect(end)?.phase)
    }

    @Test fun precomputedLegalMoveSnapshotPreservesPhaseResult() {
        val snapshot = (ChessRulesValidator.inspect(start) as? ChessRulesResult.Valid)?.snapshot
        assertNotNull(snapshot)
        val direct = GamePhaseIntelligence().detect(start)
        val reused = GamePhaseIntelligence().detect(start, snapshot)
        assertEquals(direct, reused)
    }

    @Test fun invalidFenDoesNotCreatePhase() {
        assertEquals(null, GamePhaseIntelligence().detect("not a fen"))
    }

    @Test fun lowConfidenceRegressionIsHeldByHysteresis() {
        val detector = GamePhaseIntelligence()
        assertEquals(GamePhase3.END_GAME, detector.detect(end)?.phase)
        val ambiguous = "r3k2r/ppp2ppp/2n1bn2/3pp3/3PP3/2N1BN2/PPP2PPP/R3K2R w KQkq - 0 10"
        assertEquals(GamePhase3.END_GAME, detector.detect(ambiguous)?.phase)
    }
}
