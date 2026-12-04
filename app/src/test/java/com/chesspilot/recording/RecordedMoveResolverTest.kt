package com.chesspilot.recording

import com.github.bhlangonijr.chesslib.Board
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class RecordedMoveResolverTest {
    @Test
    fun resolvesOnlyConfirmedLegalSinglePlyAndGeneratesSan() {
        val before = Board().fen
        val after = Board().apply { doMove("e4") }.fen

        val resolved = RecordedMoveResolver.resolve(before, after)

        assertNotNull(resolved)
        assertEquals("e2e4", resolved!!.first)
        assertEquals("e4", resolved.second)
    }

    @Test
    fun ignoresDuplicateOrUnrelatedPositionEvents() {
        val initial = Board().fen
        val afterTwoPlies = Board().apply { doMove("e4"); doMove("e5") }.fen

        assertNull(RecordedMoveResolver.resolve(initial, initial))
        assertNull(RecordedMoveResolver.resolve(initial, afterTwoPlies))
    }

    @Test
    fun recordsSpecialMovesUsingFullFenTransition() {
        val before = "r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1"
        val after = Board().apply { loadFromFen(before); doMove("O-O") }.fen

        val resolved = RecordedMoveResolver.resolve(before, after)

        assertNotNull(resolved)
        assertEquals("e1g1", resolved!!.first)
        assertEquals("O-O", resolved.second)
    }
}
