package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.db.partMarksOnSave
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

private const val PLACE = 90_000L
private const val DEADLINE_SECONDS = 5L
private val book = BookId("book-a")
private val otherBook = BookId("book-b")

/**
 * Android saves the place with a `runBlocking` on the main thread as its playback service is torn down. The screens
 * write from that thread too, so a write under way there must be able to finish without it: whatever it holds, the save
 * waits for.
 */
class PlaybackPositionTeardownSaveTest :
    FunSpec({
        test("a save that blocks the main thread gets past the same book being marked finished from its page") {
            placeSavedWhile { positions, _ ->
                val _ = positions.markComplete(book, startedAt = null, finishedAt = null)
            } shouldBe PLACE
        }

        test("a save that blocks the main thread gets past another write waiting there for the database") {
            placeSavedWhile { _, db ->
                val transactions = RoomTransactionRunner(db)
                val held = CountDownLatch(1)
                val _ =
                    CoroutineScope(currentCoroutineContext() + Dispatchers.IO).launch {
                        transactions.atomically {
                            held.countDown()
                            delay(200)
                        }
                    }
                held.await()
                transactions.atomically { db.playbackPositionDao().delete(otherBook) }
            } shouldBe PLACE
        }
    })

/** The place saved by a save that holds up the main thread while [underWay], begun on it, has not finished. */
private suspend fun placeSavedWhile(underWay: suspend (PlaybackPositionRepositoryImpl, ListenUpDatabase) -> Unit): Long {
    val mainThread = Executors.newSingleThreadExecutor { task -> Thread(task, "main").apply { isDaemon = true } }
    val main = CoroutineScope(mainThread.asCoroutineDispatcher())
    val db = createInMemoryTestDatabase()
    val positions =
        PlaybackPositionRepositoryImpl(
            dao = db.playbackPositionDao(),
            partMarks = partMarksOnSave(db),
            transactionRunner = RoomTransactionRunner(db),
            pendingQueue = PendingOperationQueue(dao = db.pendingOperationV2Dao(), sender = { AppResult.Success(Unit) }),
            authSession = FakeAuthSession(userId = "u1"),
            serverSupport = FakeServerSupport(),
            deviceInfo = { DeviceInfo(deviceName = "Test phone") },
        )
    // The database is open and the book has a row before anything is timed.
    val _ = positions.savePlaybackState(book, PlaybackUpdate.PlaybackPaused(positionMs = 1L, speed = 1f))
    val teardown =
        mainThread.submit {
            val _ = main.launch(start = CoroutineStart.UNDISPATCHED) { underWay(positions, db) }
            runBlocking(NonCancellable) {
                val _ = positions.savePlaybackState(book, PlaybackUpdate.PlaybackPaused(PLACE, speed = 1f))
            }
        }
    try {
        val _ = teardown.get(DEADLINE_SECONDS, TimeUnit.SECONDS)
        val saved = db.playbackPositionDao().getLive(book).shouldNotBeNull()
        db.closeAfterCancelling(main)
        return saved.positionMs
    } finally {
        // Last: what still waits for its turn on this thread never gets it, and closing waits for it to end.
        val _ = mainThread.shutdownNow()
    }
}
