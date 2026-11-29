package com.chesspilot.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class UciInfoParserMultiPvTest {
    @Test
    fun parsesRankedCandidateAndCentipawnScore() {
        val info = UciInfoParser.parseInfo(
            "info depth 12 seldepth 18 multipv 3 score cp -42 nodes 12345 pv c2c4 e7e5"
        )
        assertNotNull(info)
        assertEquals(3, info?.multipv)
        assertEquals(-42, info?.scoreCentipawns)
        assertEquals("c2c4", info?.principalVariation?.first())
    }

    @Test
    fun mapsMateScoreOutsideNormalCentipawnRange() {
        val info = UciInfoParser.parseInfo(
            "info depth 9 multipv 1 score mate 2 nodes 200 pv e7e8q"
        )
        assertEquals(99_998, info?.scoreCentipawns)
    }
}
