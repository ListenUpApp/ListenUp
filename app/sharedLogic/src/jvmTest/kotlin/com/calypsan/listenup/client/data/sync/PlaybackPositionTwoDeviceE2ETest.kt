package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.repository.PartMarksAtFinish
import com.calypsan.listenup.client.data.repository.PlaybackPositionRepositoryImpl
import com.calypsan.listenup.client.data.sync.testing.ClientEngineScope
import com.calypsan.listenup.client.data.sync.testing.unheard
import com.calypsan.listenup.client.data.sync.testing.withClientSyncEngineAgainstServer
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.playback.buildProgressTracker
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.currentEpochMilliseconds
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withTimeout

private val ROUND_TRIP = 30.seconds
private const val USER = "u1"
private val BOOK = BookId("b-shared")
private val DURATION_MS = 2.hours.inWholeMilliseconds
private val IN_END_CREDITS_MS = DURATION_MS - 500L
private val TEN_MINUTES_MS = 10.minutes.inWholeMilliseconds
private val ELEVEN_MINUTES_MS = 11.minutes.inWholeMilliseconds
private val SIXTY_MINUTES_MS = 60.minutes.inWholeMilliseconds
private val SEVENTY_MINUTES_MS = 70.minutes.inWholeMilliseconds
private const val DAY_1 = 1_730_000_000_000L
private val DAY_9 = DAY_1 + 8.days.inWholeMilliseconds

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

        test("a place the listener moved a paused book to is saved, though the player never reported the move") {
            withThisDevice {
                pauseHereAt(TEN_MINUTES_MS)
                timePasses()

                tracker.savePositionNow(BOOK, ELEVEN_MINUTES_MS, DURATION_MS)

                placeOnBothSides() shouldBe (ELEVEN_MINUTES_MS to ELEVEN_MINUTES_MS)
            }
        }

        test("a paused book loaded again and never played does not claim the place it was loaded at") {
            withThisDevice {
                pauseHereAt(TEN_MINUTES_MS)
                otherDeviceRecords(SIXTY_MINUTES_MS)
                // Loading it again starts from the place just heard of; the other device then plays on.
                tracker.noteStartOffset(BOOK, startMs = SIXTY_MINUTES_MS, resumedFromMs = SIXTY_MINUTES_MS)
                otherDeviceRecords(SEVENTY_MINUTES_MS)

                tracker.savePositionNow(BOOK, SIXTY_MINUTES_MS, DURATION_MS)

                placeOnBothSides() shouldBe (SEVENTY_MINUTES_MS to SEVENTY_MINUTES_MS)
            }
        }

        test("a pause reported again by a player that is already paused overwrites nothing") {
            withThisDevice {
                pauseHereAt(TEN_MINUTES_MS)
                otherDeviceRecords(SIXTY_MINUTES_MS)

                // Android's service reports the pause once more when it stops itself after idling.
                tracker.onPlaybackPaused(BOOK, TEN_MINUTES_MS, speed = 1.0f, durationMs = DURATION_MS)
                trackerHasSaved()

                placeOnBothSides() shouldBe (SIXTY_MINUTES_MS to SIXTY_MINUTES_MS)
            }
        }

        test("a preference changed while paused is stored on both sides and leaves the newer place alone") {
            withThisDevice {
                pauseHereAt(TEN_MINUTES_MS)
                otherDeviceRecords(SIXTY_MINUTES_MS)

                changePreference(
                    name = "speed",
                    change = { onSpeedChanged(BOOK, TEN_MINUTES_MS, newSpeed = 1.5f) },
                    storedHere = { it.playbackSpeed == 1.5f && it.hasCustomSpeed },
                    storedOnServer = { it.playbackSpeed == 1.5f && it.hasCustomSpeed },
                )
                changePreference(
                    name = "speed reset",
                    change = { onSpeedReset(BOOK, TEN_MINUTES_MS, defaultSpeed = 1.25f) },
                    storedHere = { it.playbackSpeed == 1.25f && !it.hasCustomSpeed },
                    storedOnServer = { it.playbackSpeed == 1.25f && !it.hasCustomSpeed },
                )
                changePreference(
                    name = "boost",
                    change = { onVolumeBoostChanged(BOOK, TEN_MINUTES_MS, newBoostDb = 6f) },
                    storedHere = { it.volumeBoostDb == 6f && it.hasCustomBoost },
                    storedOnServer = { it.volumeBoostDb == 6f && it.hasCustomBoost },
                )
                changePreference(
                    name = "boost reset",
                    change = { onBoostReset(BOOK, TEN_MINUTES_MS, defaultBoostDb = 3f) },
                    storedHere = { it.volumeBoostDb == 3f && !it.hasCustomBoost },
                    storedOnServer = { it.volumeBoostDb == 3f && !it.hasCustomBoost },
                )
                changePreference(
                    name = "measured gain",
                    change = { onMeasuredGain(BOOK, TEN_MINUTES_MS, gainDb = -2.5f) },
                    storedHere = { it.measuredGainDb == -2.5f },
                    storedOnServer = { it.measuredGainDb == -2.5f },
                )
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

        test("a book restarted here and finished again on another device has the new finish date") {
            withThisDevice {
                finishedOnDay1()
                positions
                    .savePlaybackState(BOOK, PlaybackUpdate.Restart(positionMs = 0L))
                    .shouldBeInstanceOf<AppResult.Success<Unit>>()
                until("the restart reaches the server") { onServer()?.finished == false }

                // As every client does at a finish: the date its synced row already carries, else the day it is.
                val knownFinish = onServer()?.finishedAt
                otherDeviceRecords(DURATION_MS, finished = true, finishedAt = knownFinish ?: DAY_9)

                here().finishedAt shouldBe DAY_9
            }
        }

        test("a book restarted on another device and finished again here has the new finish date") {
            withThisDevice {
                finishedOnDay1()
                otherDeviceRecords(positionMs = 0L)
                val finishedAgainFrom = currentEpochMilliseconds()

                tracker.onBookFinished(BOOK, DURATION_MS, DURATION_MS) shouldBe true
                until("the finish reaches the server") { onServer()?.finished == true }

                here().finishedAt.shouldNotBeNull() shouldBeGreaterThanOrEqual finishedAgainFrom
                onServer()?.finishedAt shouldBe here().finishedAt
            }
        }

        test("a finish said here reaches the server past this device's own later saves, with the day it was said") {
            withThisDevice {
                val said = currentEpochMilliseconds()
                until("a moment passes") { currentEpochMilliseconds() > said }
                pauseHereAt(TEN_MINUTES_MS)
                tracker.onSpeedChanged(BOOK, TEN_MINUTES_MS, newSpeed = 1.5f)
                until("the speed reaches the server") { onServer()?.playbackSpeed == 1.5f }

                saysFinished(said)

                until("the finish reaches the server") { onServer()?.finished == true }
                onServer()?.finishedAt shouldBe said
                here().finishedAt shouldBe said
            }
        }

        test("a finish said here before another device played on ends up as that device has it, on both sides") {
            withThisDevice {
                pauseHereAt(TEN_MINUTES_MS)
                val pausedAt = here().lastPlayedAt.shouldNotBeNull()
                until("a moment passes after the pause") { currentEpochMilliseconds() > pausedAt }
                val said = currentEpochMilliseconds()
                // The other device played on a moment later, still before the finish is saved here.
                val elsewhereAt = said + 1
                otherDeviceRecordsUnheard(SIXTY_MINUTES_MS, elsewhereAt)
                until("that moment has passed") { currentEpochMilliseconds() > elsewhereAt }
                saysFinished(said)

                until("the other device's place is here") { here().lastPlayedAt == elsewhereAt }
                placeOnBothSides() shouldBe (SIXTY_MINUTES_MS to SIXTY_MINUTES_MS)
                here().isFinished shouldBe false
                onServer()?.finished shouldBe false
            }
        }

        test("a book finished again without a restart keeps its first finish date") {
            withThisDevice {
                finishedOnDay1()

                tracker.onBookFinished(BOOK, DURATION_MS, DURATION_MS) shouldBe true
                until("the second finish reaches the server") { onServer()?.let { it.lastPlayedAt > DAY_1 } == true }

                here().finishedAt shouldBe DAY_1
                onServer()?.finishedAt shouldBe DAY_1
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
    private val trackerScope: CoroutineScope,
) {
    /** The tracker's clock. It stands still until [timePasses], so what the tracker sees is dated by the test. */
    private var trackerNow = currentEpochMilliseconds()

    val positions =
        PlaybackPositionRepositoryImpl(
            dao = engineScope.clientDatabase.playbackPositionDao(),
            partMarks = PartMarksAtFinish(engineScope.clientDatabase.readingOrderPartMarkDao(), engineScope.clientDatabase.bookDao()),
            transactionRunner = RoomTransactionRunner(engineScope.clientDatabase),
            pendingQueue = engineScope.queue,
            authSession = FakeAuthSession(userId = USER),
            serverSupport = FakeServerSupport(),
            deviceInfo = { DeviceInfo(deviceName = "Test phone") },
        )

    val tracker: ProgressTracker =
        buildProgressTracker(scope = trackerScope, positionRepository = positions, nowMillis = { trackerNow })

    suspend fun here(): PlaybackPositionEntity = hereOrNull().shouldNotBeNull()

    suspend fun onServer(): PlaybackPositionSyncPayload? = engineScope.serverPlaybackPositionRepository.getPosition(USER, BOOK.value)

    /** Every save the tracker has launched is done. */
    suspend fun trackerHasSaved() =
        trackerScope.coroutineContext.job.children
            .toList()
            .joinAll()

    /** Moves the tracker's clock past everything stored here so far. */
    suspend fun timePasses() {
        val storedUntil = hereOrNull()?.lastPlayedAt ?: 0L
        until("the clock moves on") { currentEpochMilliseconds() > storedUntil }
        trackerNow = currentEpochMilliseconds()
    }

    suspend fun startHereAt(positionMs: Long) {
        tracker.onPlaybackStarted(BOOK, positionMs, speed = 1.0f, durationMs = DURATION_MS)
        until("the start is saved") { hereOrNull()?.positionMs == positionMs }
        everythingIsSent()
    }

    suspend fun pauseHereAt(positionMs: Long) {
        startHereAt(positionMs = 0L)
        timePasses()
        tracker.onPlaybackPaused(BOOK, positionMs, speed = 1.0f, durationMs = DURATION_MS)
        until("the pause reaches the server") { onServer()?.positionMs == positionMs }
    }

    suspend fun finishedOnDay1() = otherDeviceRecords(DURATION_MS, finished = true, finishedAt = DAY_1, lastPlayedAt = DAY_1)

    /** Another device records a place after everything recorded so far, and this device hears of it. */
    suspend fun otherDeviceRecords(
        positionMs: Long,
        finished: Boolean = false,
        finishedAt: Long? = null,
        lastPlayedAt: Long? = null,
    ) {
        everythingIsSent()
        val playedAt = lastPlayedAt ?: maxOf(currentEpochMilliseconds(), (onServer()?.lastPlayedAt ?: 0L) + 1L)
        engineScope.serverPlaybackPositionRepository
            .recordPositionDetailed(
                userId = USER,
                bookId = BOOK.value,
                positionMs = positionMs,
                lastPlayedAt = playedAt,
                finished = finished,
                playbackSpeed = 1.0f,
                currentChapterId = null,
                finishedAt = finishedAt,
            ).shouldBeInstanceOf<AppResult.Success<*>>()
        until("the other device's place syncs in") { hereOrNull()?.lastPlayedAt == playedAt }
        // Whatever this device does next is later than what the other one did.
        timePasses()
    }

    /** Another device records a place at [atMs], and this device doesn't hear of it. */
    suspend fun otherDeviceRecordsUnheard(
        positionMs: Long,
        atMs: Long,
    ) {
        unheard {
            engineScope.serverPlaybackPositionRepository.recordPositionDetailed(
                userId = USER,
                bookId = BOOK.value,
                positionMs = positionMs,
                lastPlayedAt = atMs,
                finished = false,
                playbackSpeed = 1.0f,
                currentChapterId = null,
            )
        }.shouldBeInstanceOf<AppResult.Success<*>>()
        hereOrNull()?.positionMs shouldBe TEN_MINUTES_MS
    }

    /** The listener said at [atMs] that hearing its parts finished the book. */
    suspend fun saysFinished(atMs: Long) =
        positions
            .savePlaybackState(BOOK, PlaybackUpdate.FinishedByParts(atMs))
            .shouldBeInstanceOf<AppResult.Success<Unit>>()

    /** Makes one preference [change] and checks it is stored on both sides, with the other device's place intact. */
    suspend fun changePreference(
        name: String,
        change: ProgressTracker.() -> Unit,
        storedHere: (PlaybackPositionEntity) -> Boolean,
        storedOnServer: (PlaybackPositionSyncPayload) -> Boolean,
    ) = withClue(name) {
        tracker.change()
        until("$name is stored on the server") { onServer()?.let(storedOnServer) == true }
        until("$name is stored here") { storedHere(here()) }
        placeOnBothSides() shouldBe (SIXTY_MINUTES_MS to SIXTY_MINUTES_MS)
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
