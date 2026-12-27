package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.domain.FinishedPolicy
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

private const val HOUR = 3_600_000L

/** The credits of a two-hour book are its last minute. */
private const val BEFORE_CREDITS = 2 * HOUR - 60_000L

/** Where a part keeps the listener's place, and what it takes for its own. */
class PlayingPartTest :
    FunSpec({
        val middle = part(startMs = HOUR / 2, endMs = HOUR)
        val last = part(startMs = HOUR, endMs = 2 * HOUR)

        test("the end credits begin where a place would finish the book") {
            FinishedPolicy.creditsStartMs(2 * HOUR) shouldBe BEFORE_CREDITS
            FinishedPolicy.isFinished(BEFORE_CREDITS, 2 * HOUR, flag = false) shouldBe true
            FinishedPolicy.isFinished(BEFORE_CREDITS - 1, 2 * HOUR, flag = false) shouldBe false
            FinishedPolicy.creditsStartMs(0).shouldBeNull()
        }

        test("a part stops a moment before the next one begins") {
            middle.stopMs shouldBe HOUR - 1
            middle.isAtEnd(HOUR - 2) shouldBe false
            middle.isAtEnd(HOUR - 1) shouldBe true
            middle.isAtEnd(HOUR + 300) shouldBe true
        }

        test("moves stay inside the part") {
            middle.clamp(0) shouldBe HOUR / 2
            middle.clamp(HOUR / 2 + 5) shouldBe HOUR / 2 + 5
            middle.clamp(HOUR + 5) shouldBe HOUR - 1
        }

        test("a place just before the start is still the part's, as an engine is not exact, and one further off isn't") {
            middle.isBefore(HOUR / 2 - 200) shouldBe false
            middle.isBefore(HOUR / 2 - 20_000) shouldBe true
        }

        test("a Play that knows of no parts starts over at the end, or once the audio ended, and else goes on") {
            middle.startsOverAt(HOUR - 1, hasEnded = false) shouldBe HOUR / 2
            middle.startsOverAt(HOUR - 5_000, hasEnded = true) shouldBe HOUR / 2
            middle.startsOverAt(HOUR - 5_000, hasEnded = false) shouldBe null
        }

        context("the place to save") {
            test("is the listener's, and never past the end") {
                middle.placeToSave(HOUR - 5_000) shouldBe HOUR - 5_000
                middle.placeToSave(HOUR + 700) shouldBe HOUR - 1
            }

            test("stays just before the end credits of the book, so that it finishes the book nowhere") {
                val place = last.placeToSave(2 * HOUR - 10_000)
                FinishedPolicy.isFinished(place, 2 * HOUR, flag = false) shouldBe false
                place shouldBe BEFORE_CREDITS - 1_000
            }

            test("is the start of the part when it ended in the credits") {
                last.placeToSave(2 * HOUR - 1) shouldBe HOUR
                last.placeToSave(2 * HOUR) shouldBe HOUR
            }

            test("is before the credits even when the whole part is in them") {
                val credits = part(startMs = 2 * HOUR - 30_000, endMs = 2 * HOUR)
                credits.placeToSave(2 * HOUR - 20_000) shouldBe BEFORE_CREDITS - 1_000
                credits.placeToSave(2 * HOUR) shouldBe BEFORE_CREDITS - 1_000
            }

            test("knows no credits in a book of unknown length") {
                last.copy(bookDurationMs = 0).placeToSave(2 * HOUR - 10_000) shouldBe 2 * HOUR - 10_000
            }
        }

        test("playing goes on from a place inside, and not from the end or from outside") {
            middle.goingOnFrom(HOUR / 2) shouldBe HOUR / 2
            middle.goingOnFrom(HOUR - 5_000) shouldBe HOUR - 5_000
            middle.goingOnFrom(HOUR - 1).shouldBeNull()
            middle.goingOnFrom(HOUR - 900).shouldBeNull()
            middle.goingOnFrom(HOUR / 2 - 1).shouldBeNull()
            middle.goingOnFrom(HOUR + 60_000).shouldBeNull()
        }
    })

private fun part(
    startMs: Long,
    endMs: Long,
) = playingPart(BookId("winter-tales"), startMs = startMs, endMs = endMs, bookDurationMs = 2 * HOUR)
