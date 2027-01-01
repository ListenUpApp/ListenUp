package com.calypsan.listenup.client.di

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.test.fake.FakeDownloadRepository
import com.calypsan.listenup.client.test.fake.FakePlaybackPositionRepository
import com.calypsan.listenup.client.test.fake.FakePlayerEngine
import com.calypsan.listenup.client.test.ownDispatcher
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.koin.dsl.koinApplication
import org.koin.dsl.module

private val BOOK = BookId("persuasion")
private const val HOUR_MS = 3_600_000L

/** What a closing library and a sign-out save first: where the listener is, as well as what they marked. */
class SaveWhatIsHeldTest :
    FunSpec({
        test("a book that plays has its place saved as it is now, and plays on") {
            withPlayer { player ->
                player.plays(fromMs = 10_000)
                player.engine.positionMs.value = 17_000

                saveWhatIsHeld(player.koin)

                player.savedPlace() shouldBe 17_000
                player.tracker.isListeningTo(BOOK) shouldBe true
                player.engine.calls.shouldBeEmpty()
            }
        }

        test("a book that plays its end credits isn't finished by it") {
            withPlayer { player ->
                player.plays(fromMs = 10_000)
                player.engine.positionMs.value = HOUR_MS - 1_000

                saveWhatIsHeld(player.koin)

                player.saved()?.isFinished shouldBe false
            }
        }

        test("a paused book keeps the place it was paused at") {
            withPlayer { player ->
                player.plays(fromMs = 10_000)
                player.tracker.onPlaybackPaused(BOOK, positionMs = 15_000, speed = 1f, durationMs = HOUR_MS)
                player.engine.positionMs.value = 99_000

                saveWhatIsHeld(player.koin)

                player.savedPlace() shouldBe 15_000
            }
        }

        test("the place of the book that is coming next isn't saved for the one that still plays") {
            withPlayer { player ->
                player.plays(fromMs = 10_000)
                player.engine.loadedBookId.value = BookId("emma")
                player.engine.positionMs.value = 99_000

                saveWhatIsHeld(player.koin)

                player.savedPlace() shouldBe 10_000
            }
        }
    })

private class Player(
    scope: CoroutineScope,
) {
    val engine = FakePlayerEngine()
    private val positions = FakePlaybackPositionRepository()
    val tracker =
        ProgressTracker(
            downloadRepository = FakeDownloadRepository(),
            positionRepository = positions,
            scope = scope,
            errorBus = ErrorBus(),
            nowMillis = { 0L },
            saveDispatcher = scope.ownDispatcher,
        )
    val koin =
        koinApplication {
            modules(
                module {
                    single { tracker }
                    single<PlayerEngine> { engine }
                },
            )
        }.koin

    fun plays(fromMs: Long) {
        engine.loadedBookId.value = BOOK
        engine.positionMs.value = fromMs
        tracker.onPlaybackStarted(BOOK, positionMs = fromMs, speed = 1f, durationMs = HOUR_MS)
    }

    suspend fun saved() = (positions.get(BOOK) as AppResult.Success).data

    suspend fun savedPlace() = saved()?.positionMs
}

private fun withPlayer(block: suspend (Player) -> Unit) =
    runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
        try {
            block(Player(scope))
        } finally {
            scope.cancel()
        }
    }
