package com.calypsan.listenup.client.di.e2e

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.local.db.TransactionRunner
import com.calypsan.listenup.client.data.profile.ProfileHome
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.domain.repository.AuthRepository
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.usecase.auth.LogoutUseCase
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.koin.core.KoinApplication
import org.koin.core.qualifier.named
import org.koin.dsl.module
import kotlin.time.Duration.Companion.seconds

private val HEARD = BookId("open-road")
private val QUEUED = BookId("long-way")
private const val ANNAS_PLACE = 600_000L
private const val PLAYER = "player"

/** [places] of someone who has heard neither book. */
private val NOWHERE: List<Long?> = [null, null]

/**
 * One library that two people use in turn, on a device nobody shares: whoever signs out leaves it empty for the next.
 * The player saves in its own time, so its last save can still be under way by then.
 */
class LateSaveE2ETest :
    FunSpec({
        val server = autoClose(ProfileServer())

        beforeSpec {
            server.addBook(HEARD.value, "The Open Road")
            server.addBook(QUEUED.value, "The Long Way")
            ProfileDevice().use { device ->
                device.use(ProfileHome.Original, server.url) {
                    koin.get<AuthRepository>().setup(person("anna")).shouldBeInstanceOf<AppResult.Success<*>>()
                    signIn("anna")
                    koin.get<AuthRepository>().register(person("ben")).shouldBeInstanceOf<AppResult.Success<*>>()
                }
            }
        }

        test("a save that lands once the next person is in is neither theirs here nor sent as theirs") {
            val stuck = StuckSave()
            var here: List<Long?>? = null
            ProfileDevice().use { device ->
                device.use(ProfileHome.Original, server.url, stuck.module) {
                    signIn("anna")
                    awaitBook(HEARD)
                    awaitBook(QUEUED)
                    stuck.holdsTheNext()
                    pausesAt(HEARD, ANNAS_PLACE)
                    stuck.awaitHeld()
                    // Its turn comes after the one that is stuck.
                    pausesAt(QUEUED, ANNAS_PLACE)

                    signsOut()
                    signIn("ben")
                    awaitBook(HEARD)
                    awaitBook(QUEUED)
                    stuck.letGo()
                    savesAreDone()

                    here = places()
                    val _ = koin.get<PendingOperationQueue>().drain(ignoringWaits = true)
                }
            }
            ProfileDevice().use { phone ->
                phone.use(ProfileHome.Original, server.url) {
                    signIn("ben")
                    awaitBook(HEARD)
                    awaitBook(QUEUED)
                    val sent = places()
                    (here to sent) shouldBe (NOWHERE to NOWHERE)
                }
            }
        }

        test("a save that lands with nobody signed in is gone once the next person is in") {
            val stuck = StuckSave()
            ProfileDevice().use { device ->
                device.use(ProfileHome.Original, server.url, stuck.module) {
                    signIn("anna")
                    awaitBook(HEARD)
                    stuck.holdsTheNext()
                    pausesAt(HEARD, ANNAS_PLACE)
                    stuck.awaitHeld()

                    signsOut()
                    stuck.letGo()
                    savesAreDone()
                    signIn("ben")
                    awaitBook(HEARD)

                    place(HEARD) shouldBe null
                }
            }
        }
    })

/** Holds one of the player's saves just before it writes, as a database that is busy elsewhere would. */
private class StuckSave {
    private val held = CompletableDeferred<Unit>()
    private val release = CompletableDeferred<Unit>()

    @Volatile
    private var isArmed = false

    val module =
        module {
            single(named("playbackScope")) {
                CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1) + CoroutineName(PLAYER))
            }
            single<TransactionRunner> {
                val room = RoomTransactionRunner(get())
                object : TransactionRunner {
                    override suspend fun <R> atomically(block: suspend () -> R): R {
                        if (isArmed && currentCoroutineContext()[CoroutineName]?.name == PLAYER) {
                            isArmed = false
                            val _ = held.complete(Unit)
                            release.await()
                        }
                        return room.atomically(block)
                    }
                }
            }
        }

    fun holdsTheNext() {
        isArmed = true
    }

    suspend fun awaitHeld() = withTimeout(15.seconds) { held.await() }

    fun letGo() {
        val _ = release.complete(Unit)
    }
}

private fun KoinApplication.pausesAt(
    book: BookId,
    positionMs: Long,
) = koin.get<ProgressTracker>().onPlaybackPaused(
    bookId = book,
    positionMs = positionMs,
    speed = 1f,
    durationMs = BOOK_MS,
)

private suspend fun KoinApplication.signsOut() {
    withTimeout(15.seconds) { koin.get<LogoutUseCase>()() }
    koin.get<AuthSession>().getUserId() shouldBe null
}

private suspend fun KoinApplication.savesAreDone() = withTimeout(15.seconds) { koin.get<ProgressTracker>().places.awaitWaiting() }

private suspend fun KoinApplication.awaitBook(book: BookId) {
    val arrival = koin.get<ListenUpDatabase>().bookDao().observeIsLive(book)
    val _ = withTimeout(15.seconds) { arrival.first { it } }
}

private suspend fun KoinApplication.place(book: BookId): PlaybackPositionEntity? =
    koin.get<ListenUpDatabase>().playbackPositionDao().get(book)

/** Where they are in [HEARD] and in [QUEUED]. */
private suspend fun KoinApplication.places(): List<Long?> = [place(HEARD)?.positionMs, place(QUEUED)?.positionMs]
