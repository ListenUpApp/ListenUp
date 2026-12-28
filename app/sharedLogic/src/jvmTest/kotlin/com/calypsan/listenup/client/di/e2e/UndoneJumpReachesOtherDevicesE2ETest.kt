package com.calypsan.listenup.client.di.e2e

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.di.PLAYER_SCOPE
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.usecase.auth.LogoutUseCase
import com.calypsan.listenup.client.playback.PlaceJump
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.koin.core.KoinApplication
import org.koin.core.qualifier.named

private val book = BookId("open-road")
private const val BOOK_MS = 3_600_000L
private const val FINISHED_AT_PLACE = 3_500_000L
private const val JUMPED_TO = 1_200_000L

/**
 * What a jump, and the Undo of it, leave on the server and on the listener's other devices, over the real server. The
 * devices take turns: two client graphs open at once in one process would share their singletons.
 */
class UndoneJumpReachesOtherDevicesE2ETest :
    FunSpec({
        val server = autoClose(ProfileServer())

        beforeSpec {
            server.addBook(book.value, "The Open Road")
            ProfileDevice().use { device ->
                device.use(ProfileHome.Original, server.url) {
                    val accounts = koin.get<AuthRepository>()
                    accounts.setup(person("anna")).shouldBeInstanceOf<AppResult.Success<*>>()
                    accounts.register(person("ben")).shouldBeInstanceOf<AppResult.Success<*>>()
                }
            }
        }

        test("undoing a jump into a finished book puts its place and finish back on the server and every device") {
            ProfileDevice().use { phone ->
                val finishedAt =
                    phone.use(ProfileHome.Original, server.url) {
                        signIn("anna")
                        awaitBook()
                        val finishedAt = finishTheBook()

                        val undo = jump()
                        val player = koin.get<ProgressTracker>()
                        player.startRelisten(book, JUMPED_TO)
                        player.onPlaybackStarted(book, JUMPED_TO, speed = 1f, durationMs = BOOK_MS)
                        player.places.awaitWaiting()
                        sendAll()
                        // The speed is sent, and Undo pressed before the server's own word of it is back: the stream
                        // that brings it is down, as it is for a moment on any slow connection.
                        koin.get<SyncRepository>().disconnect()
                        player.onSpeedChanged(book, JUMPED_TO, newSpeed = 1.5f)
                        player.places.awaitWaiting()
                        sendAll()

                        undo.undo()
                        player.places.awaitWaiting()
                        // A finish waits for the server to say what it keeps, which it does once the stream is back.
                        koin.get<SyncRepository>().connectRealtime()
                        sendAll()
                        finishedAt
                    }

                val old = [FINISHED_AT_PLACE, true, finishedAt]
                ProfileDevice().use { tablet ->
                    tablet.use(ProfileHome.Original, server.url) {
                        signIn("anna")
                        awaitPlace().run { [positionMs, isFinished, this.finishedAt] } shouldBe old
                    }
                }
                // Had the server refused the Undo, the phone would take the server's place over as it catches up.
                phone.use(ProfileHome.Original, server.url) {
                    comeBack()
                    awaitPlace().run { [positionMs, isFinished, this.finishedAt] } shouldBe old
                }
            }
        }

        test("a jump into a finished book stands where it went when the app closes before a sound is heard") {
            ProfileDevice().use { phone ->
                phone.use(ProfileHome.Original, server.url) {
                    signIn("ben")
                    awaitBook()
                    val _ = finishTheBook()

                    koin.get<ProgressTracker>().startRelisten(book, JUMPED_TO)
                    sendAll()
                }
            }

            ProfileDevice().use { tablet ->
                tablet.use(ProfileHome.Original, server.url) {
                    signIn("ben")
                    awaitPlace().run { [positionMs, isFinished] } shouldBe [JUMPED_TO, false]
                }
            }
        }

        test("a finish that could still be taken back reaches the server when its reader signs out") {
            ProfileDevice().use { television ->
                television.use(ProfileHome.Original, server.url) {
                    signIn("anna")
                    awaitBook()
                    val positions = koin.get<PlaybackPositionRepository>()
                    positions
                        .savePlaybackState(book, PlaybackUpdate.Restart(positionMs = 0L))
                        .shouldBeInstanceOf<AppResult.Success<*>>()
                    positions
                        .savePlaybackState(book, PlaybackUpdate.PeriodicUpdate(JUMPED_TO, speed = 1f))
                        .shouldBeInstanceOf<AppResult.Success<*>>()
                    sendAll()
                    koin.get<ProgressTracker>().heldFinish.hold(book) {
                        positions.markComplete(book).shouldBeInstanceOf<AppResult.Success<*>>()
                    }
                    koin.get<LogoutUseCase>()()
                }
            }
            ProfileDevice().use { tablet ->
                tablet.use(ProfileHome.Original, server.url) {
                    signIn("anna")
                    awaitPlace().run { [positionMs, isFinished] } shouldBe [JUMPED_TO, true]
                }
            }
        }
    })

/** Listens to the end and answers the day of the finish, which the server has by then. */
private suspend fun KoinApplication.finishTheBook(): Long {
    val positions = koin.get<PlaybackPositionRepository>()
    positions
        .savePlaybackState(book, PlaybackUpdate.PeriodicUpdate(FINISHED_AT_PLACE, speed = 1f))
        .shouldBeInstanceOf<AppResult.Success<*>>()
    positions.markComplete(book).shouldBeInstanceOf<AppResult.Success<*>>()
    sendAll()
    return awaitPlace().finishedAt.shouldNotBeNull()
}

/** Sends what is queued, and makes sure the server has it. A finish can't go before the server says what it keeps. */
private suspend fun KoinApplication.sendAll() {
    val queue = koin.get<PendingOperationQueue>()
    withTimeout(15.seconds) { while (queue.drain().remainingDispatchable > 0) delay(20.milliseconds) }
}

private suspend fun KoinApplication.awaitBook() {
    withTimeout(15.seconds) {
        koin.get<BookRepository>().observeBookListItems().first { books -> books.any { it.id == book } }
    }
}

/** This device's place in the book, once it has one: a device that has just connected has caught up with the server. */
private suspend fun KoinApplication.awaitPlace(): PlaybackPositionEntity =
    withTimeout(15.seconds) {
        koin
            .get<ListenUpDatabase>()
            .playbackPositionDao()
            .observe(book)
            .filterNotNull()
            .first()
    }

/** Jumps as the history screen does: on the player's own thread. */
private suspend fun KoinApplication.jump() =
    withContext(koin.get<CoroutineScope>(named(PLAYER_SCOPE)).coroutineContext.minusKey(Job)) {
        koin.get<PlaceJump>().jump(book, JUMPED_TO)
    }
