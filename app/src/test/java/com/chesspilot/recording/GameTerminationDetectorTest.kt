package com.chesspilot.recording

import org.junit.Assert.assertEquals
import org.junit.Test

class GameTerminationDetectorTest {
    @Test fun detectsThreefoldRepetitionFromRecordedHistory() {
        val start = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        val moves = listOf("g1f3", "g8f6", "f3g1", "f6g8", "g1f3", "g8f6", "f3g1", "f6g8")
            .mapIndexed { index, uci ->
                RecordedMove(index + 1, if (index % 2 == 0) "White" else "Black", uci, uci, "", index.toLong())
            }
        val game = RecordedGame("repetition", 1L, 1L, start, moves)
        assertEquals("Draw by threefold repetition", GameTerminationDetector.inspect(game)?.reason)
    }
}
