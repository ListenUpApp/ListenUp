package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.test.fake.FakePlaybackPositionRepository
import com.calypsan.listenup.core.BookId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private val BOOK = BookId("book-a")
private val OTHER_BOOK = BookId("book-b")
private const val SAVED_MS = 7_200_000L
private const val REWOUND_START_MS = SAVED_MS - 15_000L
private const val DURATION_MS = 36_000_000L

/**
 * The auto-rewind is a start offset, never a saved position. The preparer tells [ProgressTracker] where it
 * started a book and the saved place it backed up from ([ProgressTracker.noteStartOffset]); a save made while
 * the player still sits at that start stores the saved place. Anything else is a place the listener chose and
 * is saved as it is.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProgressTrackerStartOffsetTest :
    FunSpec({
        class Rig(
            val positions: FakePlaybackPositionRepository,
            val tracker: ProgressTracker,
            val testScope: TestScope,
        ) {
            fun start(
                bookId: BookId = BOOK,
                positionMs: Long,
            ) {
                tracker.onPlaybackStarted(bookId, positionMs, speed = 1.0f, durationMs = DURATION_MS)
                testScope.advanceUntilIdle()
            }

            suspend fun stored(bookId: BookId = BOOK): Long =
                when (val row = positions.get(bookId)) {
                    is AppResult.Success -> row.data.shouldNotBeNull().positionMs
                    is AppResult.Failure -> error("no stored position for ${bookId.value}")
                }
        }

        fun TestScope.rewoundRig(): Rig {
            val positions = FakePlaybackPositionRepository()
            val tracker = buildProgressTracker(scope = this, positionRepository = positions)
            tracker.noteStartOffset(BOOK, startMs = REWOUND_START_MS, resumedFromMs = SAVED_MS)
            return Rig(positions, tracker, this)
        }

        test("a start at the rewound start saves the place it was rewound from") {
            runTest {
                val rig = rewoundRig()
                rig.start(positionMs = REWOUND_START_MS)
                rig.stored() shouldBe SAVED_MS
            }
        }

        test("another book's start in between leaves the note alone") {
            runTest {
                val rig = rewoundRig()
                rig.start(bookId = OTHER_BOOK, positionMs = 1_000L)
                rig.start(positionMs = REWOUND_START_MS)
                rig.stored() shouldBe SAVED_MS
            }
        }

        test("a later prepare of another book does not replace the note") {
            runTest {
                val rig = rewoundRig()
                rig.tracker.noteStartOffset(OTHER_BOOK, startMs = 85_000L, resumedFromMs = 100_000L)
                rig.start(positionMs = REWOUND_START_MS)
                rig.stored() shouldBe SAVED_MS
            }
        }

        test("a start reported a millisecond early, as the web player's truncation does, is still the rewound start") {
            runTest {
                val rig = rewoundRig()
                rig.start(positionMs = REWOUND_START_MS - 1L)
                rig.stored() shouldBe SAVED_MS
            }
        }

        test("a start reported a few milliseconds late is still the rewound start") {
            runTest {
                val rig = rewoundRig()
                rig.start(positionMs = REWOUND_START_MS + 4L)
                rig.stored() shouldBe SAVED_MS
            }
        }

        test("a 10 s skip forward before Play, still behind the saved place, is saved as it is") {
            runTest {
                val rig = rewoundRig()
                rig.start(positionMs = REWOUND_START_MS + 10_000L)
                rig.stored() shouldBe REWOUND_START_MS + 10_000L
            }
        }

        test("the note is spent by its start: a second start there saves that start") {
            runTest {
                val rig = rewoundRig()
                rig.start(positionMs = REWOUND_START_MS)
                rig.start(positionMs = REWOUND_START_MS)
                rig.stored() shouldBe REWOUND_START_MS
            }
        }

        test("a periodic save spends the note") {
            runTest {
                val rig = rewoundRig()
                rig.tracker.onPositionUpdate(BOOK, positionMs = REWOUND_START_MS + 10_000L, speed = 1.0f)
                advanceUntilIdle()
                rig.start(positionMs = REWOUND_START_MS)
                rig.stored() shouldBe REWOUND_START_MS
            }
        }

        test("a pause somewhere else spends the note") {
            runTest {
                val rig = rewoundRig()
                rig.tracker.onPlaybackPaused(
                    BOOK,
                    positionMs = REWOUND_START_MS + 10_000L,
                    speed = 1.0f,
                    durationMs = DURATION_MS,
                )
                advanceUntilIdle()
                rig.stored() shouldBe REWOUND_START_MS + 10_000L
                rig.start(positionMs = REWOUND_START_MS)
                rig.stored() shouldBe REWOUND_START_MS
            }
        }

        test("a book loaded paused at its rewound start saves the place it was rewound from, and its first play too") {
            runTest {
                // Web and desktop report a book loaded without playing as a pause, at the rewound start.
                val rig = rewoundRig()
                rig.tracker.onPlaybackPaused(
                    BOOK,
                    positionMs = REWOUND_START_MS,
                    speed = 1.0f,
                    durationMs = DURATION_MS,
                )
                advanceUntilIdle()
                rig.stored() shouldBe SAVED_MS
                rig.start(positionMs = REWOUND_START_MS)
                rig.stored() shouldBe SAVED_MS
            }
        }

        test("a save-now at the rewound start keeps the note for the first play") {
            runTest {
                // The web saves now on every hidden tab, even with the book still paused at its start.
                val rig = rewoundRig()
                rig.tracker.savePositionNow(BOOK, positionMs = REWOUND_START_MS, durationMs = DURATION_MS)
                rig.stored() shouldBe SAVED_MS
                rig.start(positionMs = REWOUND_START_MS)
                rig.stored() shouldBe SAVED_MS
            }
        }

        test("a tick at the rewound start keeps the note for the first play") {
            runTest {
                val rig = rewoundRig()
                rig.tracker.onPositionUpdate(BOOK, positionMs = REWOUND_START_MS, speed = 1.0f)
                advanceUntilIdle()
                rig.stored() shouldBe SAVED_MS
                rig.start(positionMs = REWOUND_START_MS)
                rig.stored() shouldBe SAVED_MS
            }
        }

        test("a seek away from the rewound start spends the note") {
            runTest {
                val rig = rewoundRig()
                rig.tracker.onSeek(BOOK, positionMs = 3_000_000L, speed = 1.0f, durationMs = DURATION_MS)
                advanceUntilIdle()
                rig.start(positionMs = REWOUND_START_MS)
                rig.stored() shouldBe REWOUND_START_MS
            }
        }

        test("a save on Close at the rewound start saves the place it was rewound from") {
            runTest {
                val rig = rewoundRig()
                rig.tracker.savePositionNow(BOOK, positionMs = REWOUND_START_MS, durationMs = DURATION_MS)
                rig.stored() shouldBe SAVED_MS
            }
        }

        test("a teardown forgets every note") {
            runTest {
                val rig = rewoundRig()
                rig.tracker.forgetStartOffsets()
                rig.start(positionMs = REWOUND_START_MS)
                rig.stored() shouldBe REWOUND_START_MS
            }
        }

        test("a prepare with no rewind forgets the book's earlier note") {
            runTest {
                val rig = rewoundRig()
                rig.tracker.noteStartOffset(BOOK, startMs = REWOUND_START_MS, resumedFromMs = REWOUND_START_MS)
                rig.start(positionMs = REWOUND_START_MS)
                rig.stored() shouldBe REWOUND_START_MS
            }
        }
    })
