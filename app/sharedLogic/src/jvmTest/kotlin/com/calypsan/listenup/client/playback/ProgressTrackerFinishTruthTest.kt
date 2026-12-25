package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.test.fake.FakePlaybackPositionRepository
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private val BOOK = BookId("book-1")
private const val DURATION = 100_000L

/**
 * What "finished" means at the one seam every platform reaches. Android's STATE_ENDED, iOS's
 * book-ended handler and the shared player's Ended all land in [ProgressTracker.onBookFinished],
 * and every platform's pause lands in [ProgressTracker.onPlaybackPaused] — so the guard and the
 * stopped-in-the-credits rule live here, once, rather than in three call sites that disagreed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProgressTrackerFinishTruthTest :
    FunSpec({
        test("an end-of-book signal near the end marks the book finished at its full duration") {
            runTest {
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)

                tracker.onBookFinished(BOOK, positionMs = 95_000L, durationMs = DURATION) shouldBe true
                advanceUntilIdle()

                val stored = positions.stored(BOOK)
                stored.isFinished shouldBe true
                stored.positionMs shouldBe DURATION
            }
        }

        test("a spurious end-of-book signal mid-book is ignored and writes nothing") {
            runTest {
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)

                tracker.onBookFinished(BOOK, positionMs = 40_000L, durationMs = DURATION) shouldBe false
                advanceUntilIdle()

                positions.storedOrNull(BOOK).shouldBeNull()
            }
        }

        test("an end-of-book signal with an unknown duration is ignored") {
            runTest {
                val tracker = buildProgressTracker(scope = this)

                tracker.onBookFinished(BOOK, positionMs = 40_000L, durationMs = 0L) shouldBe false
            }
        }

        test("pausing in the end credits finishes the book") {
            runTest {
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                tracker.onPlaybackStarted(BOOK, positionMs = 90_000L, speed = 1.0f, durationMs = DURATION)

                tracker.onPlaybackPaused(BOOK, positionMs = 99_500L, speed = 1.0f, durationMs = DURATION)
                advanceUntilIdle()

                positions.stored(BOOK).isFinished shouldBe true
            }
        }

        test("pausing mid-book saves the position and does not finish the book") {
            runTest {
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                tracker.onPlaybackStarted(BOOK, positionMs = 10_000L, speed = 1.0f, durationMs = DURATION)

                tracker.onPlaybackPaused(BOOK, positionMs = 50_000L, speed = 1.0f, durationMs = DURATION)
                advanceUntilIdle()

                val stored = positions.stored(BOOK)
                stored.isFinished shouldBe false
                stored.positionMs shouldBe 50_000L
            }
        }

        test("starting a re-listen clears the finished flag so the new listen-through can resume") {
            runTest {
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                tracker.onBookFinished(BOOK, positionMs = DURATION, durationMs = DURATION)
                advanceUntilIdle()

                tracker.startRelisten(BOOK, positionMs = 0L)

                val stored = positions.stored(BOOK)
                stored.isFinished shouldBe false
                stored.positionMs shouldBe 0L
            }
        }

        test("playing a finished book again outside the end credits starts a re-listen from where it plays") {
            runTest {
                // A chapter tap, a scrub or a skip back on a book that has just finished plays on
                // without a prepare — and every platform reports that start here.
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                tracker.onBookFinished(BOOK, positionMs = DURATION, durationMs = DURATION)
                advanceUntilIdle()

                tracker.onPlaybackStarted(BOOK, positionMs = 20_000L, speed = 1.0f, durationMs = DURATION)
                advanceUntilIdle()

                val stored = positions.stored(BOOK)
                stored.isFinished shouldBe false
                stored.positionMs shouldBe 20_000L
            }
        }

        test("a re-listen that begins elsewhere is there from its first write, never at the start") {
            runTest {
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                tracker.onBookFinished(BOOK, positionMs = DURATION, durationMs = DURATION)
                advanceUntilIdle()
                val written = mutableListOf<Pair<Long, Boolean>>()
                backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                    positions.observe(BOOK).filterNotNull().collect { written += it.positionMs to it.isFinished }
                }

                tracker.onPlaybackStarted(BOOK, positionMs = 20_000L, speed = 1.0f, durationMs = DURATION)
                advanceUntilIdle()

                written.filterNot { [_, isFinished] -> isFinished }.map { it.first }.distinct() shouldBe [20_000L]
            }
        }

        test("playing a finished book on inside the end credits leaves it finished") {
            runTest {
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                tracker.onBookFinished(BOOK, positionMs = DURATION, durationMs = DURATION)
                advanceUntilIdle()

                tracker.onPlaybackStarted(BOOK, positionMs = 99_500L, speed = 1.0f, durationMs = DURATION)
                advanceUntilIdle()

                positions.stored(BOOK).isFinished shouldBe true
            }
        }

        test("a jump from the history into a finished book that plays is a re-listen, also when skipped on at once") {
            runTest {
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                tracker.onBookFinished(BOOK, positionMs = DURATION, durationMs = DURATION)
                advanceUntilIdle()

                // The player was sent to 20 s, and on to 50 s before anything sounded.
                tracker.noteJump(BOOK, toMs = 20_000L)
                tracker.onPlaybackWentOn(BOOK, positionMs = 50_000L, speed = 1.0f, durationMs = DURATION)
                advanceUntilIdle()

                positions.stored(BOOK).isFinished shouldBe false
            }
        }

        test("a save-now inside the end credits finishes the book, and the write has landed when it returns") {
            runTest {
                // The app killed during the credits, a Close, a tab hidden: no pause will ever come.
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)

                tracker.savePositionNow(BOOK, positionMs = 99_500L, durationMs = DURATION)

                val stored = positions.stored(BOOK)
                stored.isFinished shouldBe true
                stored.positionMs shouldBe DURATION
            }
        }

        test("a save-now outside the end credits saves the place and does not finish the book") {
            runTest {
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)

                tracker.savePositionNow(BOOK, positionMs = 50_000L, durationMs = DURATION)

                val stored = positions.stored(BOOK)
                stored.isFinished shouldBe false
                stored.positionMs shouldBe 50_000L
            }
        }

        test("a save-now of a paused book finishes it when the pause could not tell it was in the end credits") {
            runTest {
                // The pause came before the player knew the book's duration.
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                tracker.onPlaybackStarted(BOOK, positionMs = 90_000L, speed = 1.0f, durationMs = 0L)
                tracker.onPlaybackPaused(BOOK, positionMs = 99_500L, speed = 1.0f, durationMs = 0L)
                advanceUntilIdle()
                positions.stored(BOOK).isFinished shouldBe false

                tracker.savePositionNow(BOOK, positionMs = 99_500L, durationMs = DURATION)

                val stored = positions.stored(BOOK)
                stored.isFinished shouldBe true
                stored.positionMs shouldBe DURATION
            }
        }

        test("a seek while paused into the end credits finishes the book") {
            runTest {
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                tracker.onPlaybackStarted(BOOK, positionMs = 10_000L, speed = 1.0f, durationMs = DURATION)
                tracker.onPlaybackPaused(BOOK, positionMs = 50_000L, speed = 1.0f, durationMs = DURATION)
                advanceUntilIdle()

                tracker.onSeek(BOOK, positionMs = 99_500L, speed = 1.0f, durationMs = DURATION)
                advanceUntilIdle()

                positions.stored(BOOK).isFinished shouldBe true
            }
        }

        test("a seek while playing into the end credits does not finish the book: the listener is still listening") {
            runTest {
                val positions = FakePlaybackPositionRepository()
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                tracker.onPlaybackStarted(BOOK, positionMs = 10_000L, speed = 1.0f, durationMs = DURATION)
                advanceUntilIdle()

                tracker.onSeek(BOOK, positionMs = 99_500L, speed = 1.0f, durationMs = DURATION)
                advanceUntilIdle()

                val stored = positions.stored(BOOK)
                stored.isFinished shouldBe false
                stored.positionMs shouldBe 99_500L
            }
        }
    })

private suspend fun FakePlaybackPositionRepository.storedOrNull(bookId: BookId) =
    (get(bookId) as com.calypsan.listenup.api.result.AppResult.Success).data

private suspend fun FakePlaybackPositionRepository.stored(bookId: BookId) =
    storedOrNull(bookId) ?: error("no stored position for ${bookId.value}")
