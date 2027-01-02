package com.calypsan.listenup.client.domain.model

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

/** What a card in Continue Listening shows: the story the reader is in, or else the book. */
class ContinueListeningBookTest :
    FunSpec({
        fun lowWater(part: BookPartInProgress? = null) =
            ContinueListeningBook(
                bookId = "low-water",
                title = "Low Water and Other Stories",
                authorNames = "Ines Calloway",
                narratorNames = null,
                coverPath = null,
                currentPositionMs = 2 * HOUR,
                totalDurationMs = 10 * HOUR,
                lastPlayedAtMs = 0L,
                isDownloaded = true,
                part = part,
            )

        test("a book shows its own title, progress and time left") {
            val book = lowWater()

            book.shownTitle shouldBe "Low Water and Other Stories"
            book.shownProgress shouldBe book.progress
            book.shownPercent shouldBe 20
            book.shownRemainingMs shouldBe 8 * HOUR
            book.shownTimeLeft shouldBe "8h 0m left"
        }

        test("a book left in a story shows the story's name, progress and time left") {
            val story = BookPart(entryId = "bell", name = "The Ferryman's Bell")
            val book = lowWater(BookPartInProgress(story, percent = 45, remainingMs = 99 * MINUTE))

            book.shownTitle shouldBe "The Ferryman's Bell"
            book.shownProgress shouldBe 0.45f
            book.shownPercent shouldBe 45
            book.shownRemainingMs shouldBe 99 * MINUTE
            book.shownTimeLeft shouldBe "1 hr 39 min left"
        }
    })
