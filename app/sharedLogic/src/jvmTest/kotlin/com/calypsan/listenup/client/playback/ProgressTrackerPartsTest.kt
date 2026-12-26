package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.test.fake.FakePlaybackPositionRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.domain.FinishedPolicy
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private val WINTER_TALES = BookId("winter-tales")
private const val HOUR = 3_600_000L
private const val BOOK_MS = 2 * HOUR
private const val LAST_MINUTE = BOOK_MS - 60_000L

private val first = playingPart(WINTER_TALES, startMs = 0, endMs = HOUR, bookDurationMs = BOOK_MS, entryId = "first")
private val last = playingPart(WINTER_TALES, startMs = HOUR, endMs = BOOK_MS, bookDurationMs = BOOK_MS, entryId = "last")

/** What is kept of someone listening to a part of a book: their place in it, and never a finish of the book. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProgressTrackerPartsTest :
    FunSpec({
        test("every place names the part, from the start on, and the book itself takes it away again") {
            partsSpec {
                plays(first, at = 5_000)
                stored().readingOrderEntryId shouldBe "first"

                tracker.onPositionUpdate(WINTER_TALES, 20_000, speed = 1f)
                advanceUntilIdle()
                stored().positionMs shouldBe 20_000
                stored().readingOrderEntryId shouldBe "first"

                pauses(at = 25_000)
                stored().readingOrderEntryId shouldBe "first"

                tracker.parts.chooseBook(WINTER_TALES, atMs = 1)
                playerGets(null)
                starts(at = 25_000)
                stored().readingOrderEntryId.shouldBeNull()
            }
        }

        context("the last story of a book") {
            test("paused in the end credits keeps a place before them, and finishes nothing") {
                partsSpec {
                    plays(last, at = HOUR)
                    pauses(at = BOOK_MS - 10_000)

                    stored().isFinished shouldBe false
                    stored().isInCredits() shouldBe false
                    stored().positionMs shouldBe LAST_MINUTE - 1_000
                }
            }

            test("moved into the end credits while paused, or closed there, finishes nothing") {
                partsSpec {
                    plays(last, at = HOUR)
                    pauses(at = HOUR + 5_000)
                    tracker.onSeek(WINTER_TALES, BOOK_MS - 5_000, speed = 1f, durationMs = BOOK_MS)
                    advanceUntilIdle()
                    stored().isFinished shouldBe false
                    stored().isInCredits() shouldBe false

                    tracker.onClosed(WINTER_TALES, BOOK_MS - 4_000, speed = 1f, durationMs = BOOK_MS, wasPlaying = false)
                    advanceUntilIdle()
                    stored().isFinished shouldBe false
                    stored().isInCredits() shouldBe false

                    starts(at = BOOK_MS - 4_000)
                    tracker.savePositionNow(WINTER_TALES, BOOK_MS - 3_000, durationMs = BOOK_MS)
                    stored().isFinished shouldBe false
                    stored().isInCredits() shouldBe false
                }
            }

            test("a change of speed in the end credits keeps the place before them") {
                partsSpec {
                    plays(last, at = HOUR)
                    tracker.onSpeedChanged(WINTER_TALES, BOOK_MS - 10_000, newSpeed = 1.5f)
                    advanceUntilIdle()

                    stored().playbackSpeed shouldBe 1.5f
                    stored().isInCredits() shouldBe false
                    stored().readingOrderEntryId shouldBe "last"
                }
            }

            test("ending with the audio of the book goes back to its start, and finishes nothing") {
                partsSpec {
                    plays(last, at = HOUR)

                    tracker.onBookFinished(WINTER_TALES, positionMs = BOOK_MS - 400, durationMs = BOOK_MS) shouldBe true
                    advanceUntilIdle()

                    stored().isFinished shouldBe false
                    stored().positionMs shouldBe HOUR
                    stored().readingOrderEntryId shouldBe "last"
                    tracker.isListeningTo(WINTER_TALES) shouldBe false
                }
            }

            test("ending once a failure has paused it goes back to its start, and is told only once") {
                partsSpec {
                    plays(last, at = HOUR)
                    pauses(at = BOOK_MS - 500)

                    tracker.onPartEnded(last)
                    advanceUntilIdle()
                    stored().positionMs shouldBe HOUR
                    stored().isFinished shouldBe false

                    // Another device moves on; the player here is let go of, and says once more that the audio is over.
                    val elsewhere = PlaybackUpdate.PeriodicUpdate(HOUR + 90_000, speed = 1f, readingOrderEntryId = "last")
                    positions.savePlaybackState(WINTER_TALES, elsewhere) shouldBe AppResult.Success(Unit)
                    tracker.onBookFinished(WINTER_TALES, positionMs = BOOK_MS - 1, durationMs = BOOK_MS)
                    advanceUntilIdle()
                    stored().positionMs shouldBe HOUR + 90_000
                }
            }

            test("a signal that the audio ended in the middle of it is not its end") {
                partsSpec {
                    plays(last, at = HOUR)

                    tracker.onBookFinished(WINTER_TALES, positionMs = HOUR + 60_000, durationMs = BOOK_MS) shouldBe false
                    advanceUntilIdle()

                    stored().positionMs shouldBe HOUR
                    tracker.isListeningTo(WINTER_TALES) shouldBe true
                }
            }

            test("closed in the end credits by a player that reports its last place only then, finishes nothing") {
                partsSpec {
                    plays(last, at = HOUR)
                    tracker.parts.clear()

                    pauses(at = BOOK_MS - 10_000)

                    stored().isFinished shouldBe false
                    stored().readingOrderEntryId shouldBe "last"
                }
            }

            test("reported late, once the listener has chosen the book itself, still finishes nothing") {
                partsSpec {
                    plays(last, at = HOUR)
                    tracker.parts.chooseBook(WINTER_TALES, atMs = 1)

                    pauses(at = BOOK_MS - 10_000)

                    stored().isFinished shouldBe false
                    stored().readingOrderEntryId shouldBe "last"
                }
            }
        }

        test("a book left in its end credits as itself is finished, as ever") {
            partsSpec {
                plays(last, at = HOUR)
                pauses(at = BOOK_MS - 20_000)
                tracker.parts.goOnAs(WINTER_TALES, part = null, atMs = 1)
                starts(at = BOOK_MS - 20_000)

                pauses(at = BOOK_MS - 10_000)

                stored().isFinished shouldBe true
            }
        }

        test("a part of a finished book leaves it finished, however it is played") {
            partsSpec {
                positions.savePlaybackState(WINTER_TALES, PlaybackUpdate.BookFinished(BOOK_MS)) shouldBe
                    AppResult.Success(Unit)
                val finishedAt = stored().finishedAtMs

                plays(first, at = 5_000)
                tracker.onPositionUpdate(WINTER_TALES, 20_000, speed = 1f)
                pauses(at = 25_000)
                tracker.onPlaybackWentOn(WINTER_TALES, 25_000, speed = 1f, durationMs = BOOK_MS)
                tracker.noteJump(WINTER_TALES, 60_000)
                tracker.onSeek(WINTER_TALES, 60_000, speed = 1f, durationMs = BOOK_MS)
                advanceUntilIdle()

                stored().isFinished shouldBe true
                stored().finishedAtMs shouldBe finishedAt
                stored().positionMs shouldBe 60_000
                stored().readingOrderEntryId shouldBe "first"
            }
        }

        test("the last report of one part stays with it once the next is chosen") {
            partsSpec {
                plays(first, at = 5_000)
                tracker.parts.choose(last)

                pauses(at = 40_000)
                stored().positionMs shouldBe 40_000
                stored().readingOrderEntryId shouldBe "first"

                // What the player still holds is started again before the player is given the next part.
                starts(at = 41_000)
                stored().positionMs shouldBe 41_000
                stored().readingOrderEntryId shouldBe "first"

                playerGets(last)
                starts(at = HOUR)
                stored().readingOrderEntryId shouldBe "last"
            }
        }

        test("a part that is loaded and not played yet finishes nothing either when it is moved into the end credits") {
            partsSpec {
                plays(first, at = 5_000)
                pauses(at = 40_000)
                tracker.parts.choose(last)
                playerGets(last)
                tracker.noteStartOffset(WINTER_TALES, startMs = HOUR, resumedFromMs = HOUR)

                tracker.onSeek(WINTER_TALES, BOOK_MS - 5_000, speed = 1f, durationMs = BOOK_MS)
                advanceUntilIdle()

                stored().isFinished shouldBe false
                stored().isInCredits() shouldBe false
            }
        }

        test("a rewound start in a part keeps the place it backed up from") {
            partsSpec {
                tracker.parts.choose(last)
                playerGets(last)
                tracker.noteStartOffset(WINTER_TALES, startMs = HOUR + 20_000, resumedFromMs = HOUR + 50_000)
                starts(at = HOUR + 20_000)

                stored().positionMs shouldBe HOUR + 50_000
                stored().readingOrderEntryId shouldBe "last"
            }
        }

        test("a place before the part is not kept, but a pause there still ends the listen") {
            partsSpec {
                plays(last, at = HOUR + 30_000)
                tracker.onPositionUpdate(WINTER_TALES, 60_000, speed = 1f)
                tracker.onSpeedChanged(WINTER_TALES, 60_000, newSpeed = 1.5f)
                pauses(at = 60_000)

                stored().positionMs shouldBe HOUR + 30_000
                stored().readingOrderEntryId shouldBe "last"
                tracker.isListeningTo(WINTER_TALES) shouldBe false
            }
        }

        test("a report from long after the end of the part is a place at its end") {
            partsSpec {
                plays(first, at = 5_000)
                pauses(at = HOUR + 60_000)

                stored().positionMs shouldBe HOUR - 1
                stored().readingOrderEntryId shouldBe "first"
            }
        }
    })

private fun partsSpec(block: suspend PartsSpec.() -> Unit) = runTest { PartsSpec(this).block() }

@OptIn(ExperimentalCoroutinesApi::class)
private class PartsSpec(
    private val scope: TestScope,
) {
    val positions = FakePlaybackPositionRepository(nowMs = { 1_000L })
    val tracker = buildProgressTracker(scope = scope, positionRepository = positions, nowMillis = { 1_000L })

    fun advanceUntilIdle() = scope.advanceUntilIdle()

    fun plays(
        part: PlayingPart,
        at: Long,
    ) {
        tracker.parts.choose(part)
        playerGets(part)
        starts(at)
    }

    /** The player gets audio of the book that plays as [part], or as the book itself with null. */
    fun playerGets(part: PlayingPart?) = tracker.parts.handOver(tracker.parts.prepared(WINTER_TALES, part))

    fun starts(at: Long) {
        tracker.onPlaybackStarted(WINTER_TALES, at, speed = 1f, durationMs = BOOK_MS)
        advanceUntilIdle()
    }

    fun pauses(at: Long) {
        tracker.onPlaybackPaused(WINTER_TALES, at, speed = 1f, durationMs = BOOK_MS)
        advanceUntilIdle()
    }

    suspend fun stored(): PlaybackPosition = (positions.get(WINTER_TALES) as AppResult.Success).data.shouldNotBeNull()
}

private fun PlaybackPosition.isInCredits(): Boolean = FinishedPolicy.isFinished(positionMs, BOOK_MS, flag = false)
