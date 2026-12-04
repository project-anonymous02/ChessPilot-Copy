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
    fun retainsStructuredMateDistanceAndSearchMetadata() {
        val info = UciInfoParser.parseInfo(
            "info depth 19 seldepth 25 multipv 2 score mate -3 lowerbound nodes 12345 nps 6789 time 456 pv e2e4 e7e5"
        )
        assertEquals(EngineScore.Mate(-3), info?.engineScore)
        assertEquals(25, info?.selectiveDepth)
        assertEquals(12_345L, info?.nodes)
        assertEquals(6_789L, info?.nodesPerSecond)
        assertEquals(456L, info?.searchTimeMs)
        assertEquals(true, info?.lowerBound)
    }

    @Test
    fun mapsMateScoreOutsideNormalCentipawnRange() {
        val info = UciInfoParser.parseInfo(
            "info depth 9 multipv 1 score mate 2 nodes 200 pv e7e8q"
        )
        assertEquals(99_998, info?.scoreCentipawns)
    }
}
