package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.test.fake.FakeDownloadRepository
import com.calypsan.listenup.client.test.fake.FakePlaybackPositionRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

private const val BOOK_MS = 7_200_000L
private const val PLACE = 90_000L
private const val MINUTE = 60_000L
private const val DEADLINE_SECONDS = 5L
private val book = BookId("book-a")

/**
 * Android saves the place from `onDestroy` and `onTaskRemoved` with a `runBlocking` on the main thread, which is also
 * the player's. Whatever the tracker is in the middle of there must be able to finish without that thread, or the save
 * waits for it for good and the app freezes.
 */
class ProgressTrackerTeardownSaveTest :
    FunSpec({
        test("a save that blocks the main thread gets past a read that began on it") {
            savedWhileUnderWay { tracker -> tracker.getResumePosition(book) } shouldBe PLACE
        }

        test("a save that blocks the main thread gets past another save that began on it") {
            savedWhileUnderWay { tracker -> tracker.savePositionNow(book, MINUTE, BOOK_MS) } shouldBe PLACE
        }

        test("a save that blocks the main thread gets past a jump that is keeping the place") {
            savedWhileUnderWay { tracker ->
                val kept = tracker.places.placeBefore(book)
                tracker.places.placeBefore(book, earlier = kept).awaitRead()
            } shouldBe PLACE
        }

        test("a save that blocks the main thread gets past a jump being undone") {
            val other = BookId("book-b")
            savedWhileUnderWay { tracker ->
                val kept = tracker.places.placeBefore(other)
                tracker.places.putBack(kept, livePositionMs = { MINUTE })
            } shouldBe PLACE
        }
    })

/** The place saved by a save that holds up the main thread while [underWay], begun on it, has not finished. */
private fun savedWhileUnderWay(underWay: suspend (ProgressTracker) -> Unit): Long? {
    val mainThread = Executors.newSingleThreadExecutor { task -> Thread(task, "main").apply { isDaemon = true } }
    val main = mainThread.asCoroutineDispatcher()
    val positions = SlowPositions()
    val scope = CoroutineScope(main)
    val tracker =
        ProgressTracker(
            downloadRepository = FakeDownloadRepository(),
            positionRepository = positions,
            scope = scope,
            errorBus = ErrorBus(),
        )
    val teardown =
        mainThread.submit {
            val _ = scope.launch(start = CoroutineStart.UNDISPATCHED) { underWay(tracker) }
            runBlocking(NonCancellable) { tracker.savePositionNow(book, PLACE, BOOK_MS) }
        }
    try {
        val _ = teardown.get(DEADLINE_SECONDS, TimeUnit.SECONDS)
    } finally {
        val _ = mainThread.shutdownNow()
    }
    return positions.saved
}

/** Positions that answer from another thread, a moment later, as a database does. */
private class SlowPositions(
    private val stored: FakePlaybackPositionRepository = FakePlaybackPositionRepository(),
) : PlaybackPositionRepository by stored {
    @Volatile
    var saved: Long? = null

    override suspend fun get(bookId: BookId): AppResult<PlaybackPosition?> =
        withContext(Dispatchers.IO) {
            delay(100)
            stored.get(bookId)
        }

    override suspend fun savePlaybackState(
        bookId: BookId,
        update: PlaybackUpdate,
    ): AppResult<Unit> =
        withContext(Dispatchers.IO) {
            delay(100)
            if (bookId == book) saved = (update as? PlaybackUpdate.PeriodicUpdate)?.positionMs
            stored.savePlaybackState(bookId, update)
        }
}
