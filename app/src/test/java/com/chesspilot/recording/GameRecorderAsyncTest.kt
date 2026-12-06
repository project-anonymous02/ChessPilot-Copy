package com.chesspilot.recording

import com.github.bhlangonijr.chesslib.Board
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class GameRecorderAsyncTest {
    @Test
    fun observationsValidateAndPersistOffCallerThreadInOrder() {
        val store = InMemoryRecordingStore()
        val recorder = GameRecorder(store)
        val callerThread = Thread.currentThread()
        val firstDone = CountDownLatch(1)
        var first: RecordedGame? = null
        var firstCallbackThread: Thread? = null

        recorder.observePositionAsync(START_FEN, startIfMissing = true) { result ->
            first = result
            firstCallbackThread = Thread.currentThread()
            firstDone.countDown()
        }

        assertTrue("initial recording did not finish", firstDone.await(5, TimeUnit.SECONDS))
        assertNotNull(first)
        assertNotSame("recording callback ran on caller thread", callerThread, firstCallbackThread)
        assertNotSame("archive write ran on caller thread", callerThread, store.lastWriteThread)

        val board = Board().apply {
            loadFromFen(START_FEN)
            doMove("e4")
        }
        val secondDone = CountDownLatch(1)
        var second: RecordedGame? = null
        recorder.observePositionAsync(board.getFen(), startIfMissing = true) { result ->
            second = result
            secondDone.countDown()
        }

        assertTrue("move recording did not finish", secondDone.await(5, TimeUnit.SECONDS))
        assertEquals(1, second?.moves?.size)
        assertEquals("e2e4", second?.moves?.single()?.uci)
        assertEquals(second?.id, store.load().singleOrNull()?.id)
    }

    private class InMemoryRecordingStore : GameRecordingPersistence {
        private val records = mutableListOf<RecordedGame>()
        @Volatile var lastWriteThread: Thread? = null
            private set

        @Synchronized
        override fun load(): List<RecordedGame> = records.toList()

        @Synchronized
        override fun upsert(game: RecordedGame) {
            lastWriteThread = Thread.currentThread()
            records.removeAll { it.id == game.id }
            records.add(game)
        }

        @Synchronized
        override fun delete(gameId: String) {
            records.removeAll { it.id == gameId }
        }
    }

    private companion object {
        const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    }
}
