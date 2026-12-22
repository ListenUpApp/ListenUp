package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.repository.PlaybackPositionRepositoryImpl
import com.calypsan.listenup.client.data.sync.testing.ClientEngineScope
import com.calypsan.listenup.client.data.sync.testing.withClientSyncEngineAgainstServer
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.playback.buildProgressTracker
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.currentEpochMilliseconds
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

private val ROUND_TRIP = 30.seconds
private const val USER = "u1"
private val BOOK = BookId("b-shared")
private val DURATION_MS = 2.hours.inWholeMilliseconds
private val IN_END_CREDITS_MS = DURATION_MS - 500L
private val TEN_MINUTES_MS = 10.minutes.inWholeMilliseconds
private val ELEVEN_MINUTES_MS = 11.minutes.inWholeMilliseconds
private val SIXTY_MINUTES_MS = 60.minutes.inWholeMilliseconds

/**
 * One listener, two devices, one server: whose progress survives. This device is a real [ProgressTracker] over a real
 * repository and sync engine; the other one is a write made straight to the server, which then syncs in here.
 */
class PlaybackPositionTwoDeviceE2ETest :
    FunSpec({
        test("saving a paused place never overwrites the newer place another device recorded") {
            withThisDevice {
                pauseHereAt(TEN_MINUTES_MS)
                otherDeviceRecords(SIXTY_MINUTES_MS)

                tracker.savePositionNow(BOOK, TEN_MINUTES_MS, DURATION_MS)

                placeOnBothSides() shouldBe (SIXTY_MINUTES_MS to SIXTY_MINUTES_MS)
            }
        }

        test("saving a place in the end credits does not finish a book another device has restarted") {
            withThisDevice {
                startHereAt(TEN_MINUTES_MS)
                tracker.onPlaybackPaused(BOOK, IN_END_CREDITS_MS, speed = 1.0f, durationMs = DURATION_MS)
                until("the book is finished on the server") { onServer()?.finished == true }
                otherDeviceRecords(positionMs = 0L)

                tracker.savePositionNow(BOOK, IN_END_CREDITS_MS, DURATION_MS)

                placeOnBothSides() shouldBe (0L to 0L)
                here().isFinished shouldBe false
                onServer().shouldNotBeNull().finished shouldBe false
            }
        }

        test("saving the place of a book that is playing here wins over another device's") {
            withThisDevice {
                otherDeviceRecords(SIXTY_MINUTES_MS)
                startHereAt(TEN_MINUTES_MS)

                tracker.savePositionNow(BOOK, ELEVEN_MINUTES_MS, DURATION_MS)

                placeOnBothSides() shouldBe (ELEVEN_MINUTES_MS to ELEVEN_MINUTES_MS)
            }
        }
    })

/** Runs [block] on a signed-in device whose sync engine is running against the server. */
private fun withThisDevice(block: suspend ThisDevice.() -> Unit) =
    withClientSyncEngineAgainstServer {
        engine.start(currentUserId = USER)
        // The tracker saves from launched coroutines; the scope sees each of them through before the database closes.
        coroutineScope { ThisDevice(this@withClientSyncEngineAgainstServer, trackerScope = this).block() }
    }

/** The device under test, the server it syncs with, and the writes another device makes there. */
private class ThisDevice(
    private val engineScope: ClientEngineScope,
    trackerScope: CoroutineScope,
) {
    /** The tracker's clock. It stands still until [pauseHereAt] moves it, so a pause is dated by the test. */
    private var trackerNow = currentEpochMilliseconds()

    val positions =
        PlaybackPositionRepositoryImpl(
            dao = engineScope.clientDatabase.playbackPositionDao(),
            transactionRunner = RoomTransactionRunner(engineScope.clientDatabase),
            pendingQueue = engineScope.queue,
            authSession = FakeAuthSession(userId = USER),
        )

    val tracker: ProgressTracker =
        buildProgressTracker(scope = trackerScope, positionRepository = positions, nowMillis = { trackerNow })

    suspend fun here(): PlaybackPositionEntity = hereOrNull().shouldNotBeNull()

    suspend fun onServer(): PlaybackPositionSyncPayload? = engineScope.serverPlaybackPositionRepository.getPosition(USER, BOOK.value)

    suspend fun startHereAt(positionMs: Long) {
        tracker.onPlaybackStarted(BOOK, positionMs, speed = 1.0f, durationMs = DURATION_MS)
        until("the start is saved") { hereOrNull()?.positionMs == positionMs }
        everythingIsSent()
    }

    suspend fun pauseHereAt(positionMs: Long) {
        startHereAt(positionMs = 0L)
        trackerNow = currentEpochMilliseconds()
        tracker.onPlaybackPaused(BOOK, positionMs, speed = 1.0f, durationMs = DURATION_MS)
        until("the pause reaches the server") { onServer()?.positionMs == positionMs }
    }

    /** Another device records a place after everything recorded so far, and this device hears of it. */
    suspend fun otherDeviceRecords(positionMs: Long) {
        everythingIsSent()
        val playedAt = maxOf(currentEpochMilliseconds(), (onServer()?.lastPlayedAt ?: 0L) + 1L)
        engineScope.serverPlaybackPositionRepository
            .recordPositionDetailed(
                userId = USER,
                bookId = BOOK.value,
                positionMs = positionMs,
                lastPlayedAt = playedAt,
                finished = false,
                playbackSpeed = 1.0f,
                currentChapterId = null,
            ).shouldBeInstanceOf<AppResult.Success<*>>()
        until("the other device's place syncs in") { hereOrNull()?.lastPlayedAt == playedAt }
        // Whatever this device writes next is later than what the other one did.
        until("the clock moves on") { currentEpochMilliseconds() > playedAt }
    }

    /** The place stored here and on the server, once this device has nothing left to send. */
    suspend fun placeOnBothSides(): Pair<Long, Long?> {
        everythingIsSent()
        return here().positionMs to onServer()?.positionMs
    }

    /** Polls the real rows: how long delivery takes is not the test's to decide. */
    suspend fun until(
        what: String,
        condition: suspend () -> Boolean,
    ) = withClue("waiting until $what") {
        withTimeout(ROUND_TRIP) { while (!condition()) delay(5.milliseconds) }
    }

    private suspend fun hereOrNull(): PlaybackPositionEntity? = engineScope.clientDatabase.playbackPositionDao().get(BOOK)

    private suspend fun everythingIsSent() =
        until("everything is sent") {
            engineScope.clientDatabase
                .pendingOperationV2Dao()
                .observePending()
                .first()
                .isEmpty()
        }
}
