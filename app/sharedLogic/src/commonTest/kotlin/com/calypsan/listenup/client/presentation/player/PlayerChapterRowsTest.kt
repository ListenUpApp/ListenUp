package com.calypsan.listenup.client.presentation.player

import com.calypsan.listenup.client.domain.model.Chapter
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

private const val SPAN_MS = 60_000L

private fun chapters(vararg chapters: Chapter): List<Chapter> =
    chapters.mapIndexed { i, chapter -> chapter.copy(startTime = i * SPAN_MS, duration = SPAN_MS) }

private fun chapter(
    title: String,
    part: String? = null,
    book: String? = null,
) = Chapter(id = title, title = title, duration = 0L, startTime = 0L, partTitle = part, bookTitle = book)

/** What the player's chapter list says over each row: the book and the part that begin there. */
class PlayerChapterRowsTest :
    FunSpec({
        test("a book without markers has a plain, numbered row for each chapter") {
            val rows = chapters(chapter("One"), chapter("Two")).toPlayerChapterRows()

            rows.map { it.number } shouldBe [1, 2]
            rows.all { it.book == null && it.part == null } shouldBe true
        }

        test("a book and a part stand over the chapter they begin with, and over no other") {
            val rows =
                chapters(
                    chapter("Return", book = "The Time Machine"),
                    chapter("The Eve of the War", part = "Part One", book = "The War of the Worlds"),
                    chapter("The Falling Star"),
                    chapter("Under Foot", part = "Part Two"),
                ).toPlayerChapterRows()

            rows.map { it.book?.title } shouldBe ["The Time Machine", "The War of the Worlds", null, null]
            rows.map { it.part?.title } shouldBe [null, "Part One", null, "Part Two"]
            rows.map { it.part?.chapterCount } shouldBe [null, 2, null, 1]
            rows.map { it.number } shouldBe [1, 1, 2, 3]
        }

        test("a part's own track keeps its row, which is the part's heading") {
            val rows =
                chapters(
                    chapter("Prologue"),
                    chapter("Part One", part = "Part One", book = "The Book"),
                    chapter("Lamplight"),
                ).toPlayerChapterRows()

            rows.map { it.index } shouldBe [0, 1, 2]
            rows.map { it.number } shouldBe [1, null, 1]
            rows[1].book?.title shouldBe "The Book"
            rows[1].part?.mergedTrack?.index shouldBe 1
            rows[2].part shouldBe null
        }

        test("exactly the chapter being played is current, and none when there is none") {
            val rows = chapters(chapter("One"), chapter("Two")).toPlayerChapterRows()

            rows.withCurrent(1).map { it.isCurrent } shouldBe [false, true]
            rows.withCurrent(null).none { it.isCurrent } shouldBe true
        }
    })
