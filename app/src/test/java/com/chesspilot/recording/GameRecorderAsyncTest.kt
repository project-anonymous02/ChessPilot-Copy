package com.chesspilot.recording

import com.github.bhlangonijr.chesslib.Board
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.LinkedBlockingQueue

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
        assertNotNull("initial archive write did not complete", store.awaitWrite())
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
        assertNotNull("move archive write did not complete", store.awaitWrite())
        assertEquals(1, second?.moves?.size)
        assertEquals("e2e4", second?.moves?.single()?.uci)
        assertEquals(second?.id, store.load().singleOrNull()?.id)
    }


    @Test
    fun snapshotReadsDoNotWaitForSlowArchiveWrites() {
        val writeStarted = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        val store = InMemoryRecordingStore(writeStarted, releaseWrite)
        val recorder = GameRecorder(store)
        val callbackDone = CountDownLatch(1)

        recorder.observePositionAsync(START_FEN, startIfMissing = true) { callbackDone.countDown() }
        assertTrue("archive write did not start", writeStarted.await(5, TimeUnit.SECONDS))

        val snapshotDone = CountDownLatch(1)
        var snapshot: List<RecordedGame>? = null
        Thread {
            snapshot = recorder.games()
            snapshotDone.countDown()
        }.apply { isDaemon = true }.start()

        try {
            assertTrue("recording callback waited for archive I/O", callbackDone.await(1, TimeUnit.SECONDS))
            assertTrue("UI-facing snapshot waited for archive I/O", snapshotDone.await(1, TimeUnit.SECONDS))
            assertNotNull(snapshot?.singleOrNull())
        } finally {
            releaseWrite.countDown()
        }
        assertNotNull("slow archive write did not finish", store.awaitWrite())
    }

    private class InMemoryRecordingStore(
        private val writeStarted: CountDownLatch? = null,
        private val releaseWrite: CountDownLatch? = null
    ) : GameRecordingPersistence {
        private val records = mutableListOf<RecordedGame>()
        private val completedWrites = LinkedBlockingQueue<RecordedGame>()

        fun awaitWrite(): RecordedGame? = completedWrites.poll(5, TimeUnit.SECONDS)
        @Volatile var lastWriteThread: Thread? = null
            private set

        @Synchronized
        override fun load(): List<RecordedGame> = records.toList()

        @Synchronized
        override fun upsert(game: RecordedGame) {
            lastWriteThread = Thread.currentThread()
            writeStarted?.countDown()
            if (releaseWrite != null) check(releaseWrite.await(5, TimeUnit.SECONDS))
            records.removeAll { it.id == game.id }
            records.add(game)
            completedWrites.offer(game)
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
