package com.calypsan.listenup.client.domain.readers

import com.calypsan.listenup.client.domain.model.ListenerRating
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class ReaderLineTest :
    FunSpec({

        test("flattenToLines: reading lines first, then finishes newest-first across readers") {
            val readers =
                [
                    Reader("u2", "Jake", isYou = false, currentProgressPct = 43, finishes = []),
                    Reader("me", "You", isYou = true, currentProgressPct = null, finishes = [1_777_000_000_000L, 1_610_000_000_000L]),
                    Reader("u3", "Mary", isYou = false, currentProgressPct = null, finishes = [1_600_000_000_000L]),
                ]
            flattenToLines(readers).map { it.kind } shouldBe
                [
                    ReaderLineKind.Reading(43),
                    ReaderLineKind.Finished(1_777_000_000_000L),
                    ReaderLineKind.Finished(1_610_000_000_000L),
                    ReaderLineKind.Finished(1_600_000_000_000L),
                ]
        }

        test("a reader who is both reading now and has past finishes yields a reading line AND finished lines") {
            val readers = [Reader("me", "You", true, currentProgressPct = 10, finishes = [500L, 200L])]
            flattenToLines(readers).map { it.kind } shouldBe
                [
                    ReaderLineKind.Reading(10),
                    ReaderLineKind.Finished(500L),
                    ReaderLineKind.Finished(200L),
                ]
        }

        test("flattenToLines: empty readers yields empty lines") {
            flattenToLines([]) shouldBe []
        }

        test("flattenToLines: reader ids and names are preserved in lines") {
            val readers =
                [
                    Reader("u1", "Alice", isYou = false, currentProgressPct = 75, finishes = []),
                ]
            val lines = flattenToLines(readers)
            lines.size shouldBe 1
            lines[0].userId shouldBe "u1"
            lines[0].name shouldBe "Alice"
            lines[0].isYou shouldBe false
        }

        test("a reader's rating rides on their first line only") {
            val rating = ListenerRating(bookId = "b", userId = "u1", halfStars = 8, note = "Superb.", ratedAtMs = 1L)
            val reader = Reader("u1", "Ann", isYou = false, currentProgressPct = 40, finishes = [5L, 3L], rating = rating)

            val lines = flattenToLines([reader])

            lines.map { it.rating } shouldBe [rating, null, null]
        }

        test("someone who rated without reading gets a Rated line, after every other line") {
            val rating = ListenerRating(bookId = "b", userId = "u2", halfStars = 6, note = null, ratedAtMs = 1L)
            val lines =
                flattenToLines(
                    [
                        Reader("u1", "Ann", false, currentProgressPct = null, finishes = [5L]),
                        Reader("u2", "Bo", false, currentProgressPct = null, finishes = [], rating = rating),
                    ],
                )

            lines.map { it.kind::class } shouldBe [ReaderLineKind.Finished::class, ReaderLineKind.Rated::class]
            lines.last().rating shouldBe rating
        }

        test("Hardcover reads are their own finished lines, newest-first among ListenUp's") {
            val readers =
                [
                    Reader(
                        "u1",
                        "Ann",
                        isYou = false,
                        currentProgressPct = null,
                        finishes = [300L],
                        hardcoverFinishes = [500L, 100L],
                    ),
                ]
            flattenToLines(readers).map { it.kind } shouldBe
                [
                    ReaderLineKind.FinishedOnHardcover(500L),
                    ReaderLineKind.Finished(300L),
                    ReaderLineKind.FinishedOnHardcover(100L),
                ]
        }

        test("someone whose only reads are on Hardcover is a reader, not rated-only") {
            val rating = ListenerRating(bookId = "b", userId = "u1", halfStars = 8, note = null, ratedAtMs = 1L)
            val reader =
                Reader(
                    "u1",
                    "Ann",
                    isYou = false,
                    currentProgressPct = null,
                    finishes = [],
                    rating = rating,
                    hardcoverFinishes = [5L],
                )
            flattenToLines([reader]).map { it.kind } shouldBe [ReaderLineKind.FinishedOnHardcover(5L)]
        }

        test("a finish also logged on Hardcover is one Finished line that says so") {
            val reader =
                Reader(
                    "u1",
                    "Simon",
                    isYou = false,
                    currentProgressPct = null,
                    finishes = [900L, 300L],
                    finishesAlsoOnHardcover = [900L],
                )
            flattenToLines([reader]).map { it.kind } shouldBe
                [
                    ReaderLineKind.Finished(900L, alsoOnHardcover = true),
                    ReaderLineKind.Finished(300L),
                ]
        }

        test("another reader's line is live only while presence says they are listening to this book") {
            val readers =
                [
                    Reader("me", "You", isYou = true, currentProgressPct = 40, finishes = []),
                    Reader("u2", "Jake", isYou = false, currentProgressPct = 43, finishes = []),
                    Reader("u3", "Done", isYou = false, currentProgressPct = null, finishes = [5L]),
                ]
            // Presence naming you changes nothing: only the player knows whether you are listening.
            flattenToLines(readers, liveUserIds = setOf("u2", "u3", "me")).map { it.kind } shouldBe
                [
                    ReaderLineKind.Reading(40, isLive = false),
                    ReaderLineKind.Reading(43, isLive = true),
                    ReaderLineKind.Finished(5L),
                ]
        }

        test("your own reading line is live only when the player is playing this book") {
            val readers =
                [
                    Reader("me", "You", isYou = true, currentProgressPct = 40, finishes = []),
                    Reader("u2", "Jake", isYou = false, currentProgressPct = 43, finishes = []),
                ]
            flattenToLines(readers, youAreLive = true).map { it.kind } shouldBe
                [ReaderLineKind.Reading(40, isLive = true), ReaderLineKind.Reading(43, isLive = false)]
            // Progress alone never claims anyone is live.
            flattenToLines(readers).map { it.kind } shouldBe
                [ReaderLineKind.Reading(40, isLive = false), ReaderLineKind.Reading(43, isLive = false)]
        }
    })
