package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.test.fake.FakePlaybackPositionRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration.Companion.seconds

private val LIMIT = 2.seconds

/** What a listener who is leaving waits for: their last saves, and no longer than a stuck one is worth. */
class PlaceGuardSettleTest :
    FunSpec({
        test("a slow save has landed before it goes on") {
            runTest {
                val positions = PositionsSavedAfter { delay(1.seconds) }
                val guard = guard(positions)
                guard.pausedAt("slow")

                guard.settle(LIMIT)

                positions.saved shouldContainExactly ["slow"]
                currentTime shouldBe 1_000L
            }
        }

        test("a stuck save holds it up no longer than the limit, and what waited behind it never lands") {
            runTest {
                val stuck = CompletableDeferred<Unit>()
                val positions = PositionsSavedAfter { stuck.await() }
                val guard = guard(positions)
                guard.pausedAt("stuck")
                guard.pausedAt("behind it")
                // Asked for by the player itself as it stops for an error, and waited for there.
                val stopping = launch { val _ = guard.save(BookId("stopping"), paused) }
                runCurrent()

                guard.settle(LIMIT)
                currentTime shouldBe LIMIT.inWholeMilliseconds
                stuck.complete(Unit)
                runCurrent()

                stopping.isCompleted shouldBe true
                // Begun, so it goes on: whether it is still theirs to write is the repository's to say.
                positions.saved shouldContainExactly ["stuck"]
            }
        }

        test("the next person's saves land") {
            runTest {
                val stuck = CompletableDeferred<Unit>()
                val positions = PositionsSavedAfter { stuck.await() }
                val guard = guard(positions)
                guard.pausedAt("stuck")
                guard.settle(LIMIT)
                stuck.complete(Unit)

                guard.pausedAt("theirs")
                runCurrent()

                positions.saved shouldContainExactly ["stuck", "theirs"]
            }
        }
    })

private val paused = PlaybackUpdate.PlaybackPaused(positionMs = 1_000L, speed = 1f)

private fun PlaceGuard.pausedAt(book: String) = later(BookId(book)) { val _ = save(BookId(book), paused) }

private fun TestScope.guard(positions: PlaybackPositionRepository) =
    PlaceGuard(
        positionRepository = positions,
        scope = backgroundScope,
        errorBus = ErrorBus(),
        turns = StandardTestDispatcher(testScheduler),
    )

/** Positions that take as long to save as [write] does. */
private class PositionsSavedAfter(
    private val write: suspend () -> Unit,
) : PlaybackPositionRepository by FakePlaybackPositionRepository() {
    val saved = mutableListOf<String>()

    override suspend fun savePlaybackState(
        bookId: BookId,
        update: PlaybackUpdate,
    ): AppResult<Unit> {
        write()
        saved += bookId.value
        return AppResult.Success(Unit)
    }
}
