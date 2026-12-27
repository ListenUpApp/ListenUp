package com.calypsan.listenup.client.presentation.bookdetail

import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow.BookHeader
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow.ChapterRow
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow.PartHeader
import com.calypsan.listenup.client.domain.model.Chapter
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

private const val SPAN_MS = 100L

/** Chapters named by id; a `Part x` id both titles the chapter and opens a part of that name. */
private fun book(vararg ids: String): List<Chapter> =
    ids.mapIndexed { i, id ->
        Chapter(
            id = id,
            title = id,
            duration = SPAN_MS,
            startTime = i * SPAN_MS,
            partTitle = id.takeIf { it.startsWith("Part") },
        )
    }

private fun List<Chapter>.opensBook(
    index: Int,
    title: String,
): List<Chapter> = mapIndexed { i, chapter -> if (i == index) chapter.copy(bookTitle = title) else chapter }

private fun List<ChapterOutlineRow>.names(): List<String> =
    map { row ->
        when (row) {
            is ChapterRow -> row.chapter.id
            is PartHeader -> "[${row.title}]"
            is BookHeader -> "{${row.title}}"
        }
    }

private fun List<Chapter>.previewWith(currentIndex: Int?): List<String> =
    groupedChapters(currentIndex).shouldNotBeNull().previewRows.names()

/**
 * The collapsed list of a marked book: five numbered chapters around the current one, seen through the outline. What
 * these pin is that a header never takes one of the five places, that the header of the part the window starts inside
 * heads it, and that the chapter being played is always there, as a row or as its part's header.
 */
class GroupedChaptersTest :
    FunSpec({

        test("a book with no markers has no grouped chapters") {
            book("a", "b", "c").groupedChapters(currentIndex = 1) shouldBe null
        }

        test("a window starting inside a part is headed by that part's header") {
            book("Part I", "1", "2", "3", "4", "5", "6", "7").previewWith(currentIndex = 4) shouldBe
                ["[Part I]", "2", "3", "4", "5", "6"]
        }

        test("crossing into the next part puts its header between the two parts' rows") {
            book("Part I", "1", "2", "3", "4", "Part II", "5", "6").previewWith(currentIndex = 3) shouldBe
                ["[Part I]", "1", "2", "3", "4", "[Part II]", "5"]
        }

        test("a book not begun shows its first five numbered chapters, with the header above them") {
            book("Part I", "1", "2", "3", "4", "5", "6").previewWith(currentIndex = null) shouldBe
                ["[Part I]", "1", "2", "3", "4", "5"]
        }

        test("chapters before the first part have no header above them") {
            book("intro", "a", "b", "Part I", "1", "2", "3").previewWith(currentIndex = 1) shouldBe
                ["intro", "a", "b", "[Part I]", "1", "2"]
        }

        test("in a merged track the window is centred on the chapter after it, with its header there") {
            book("Part I", "1", "2", "3", "4", "Part II", "5", "6", "7", "8").previewWith(currentIndex = 5) shouldBe
                ["[Part I]", "3", "4", "[Part II]", "5", "6", "7"]
        }

        test("in the book's very first track, its header heads the first five") {
            book("Part I", "1", "2", "3", "4", "5", "6").previewWith(currentIndex = 0) shouldBe
                ["[Part I]", "1", "2", "3", "4", "5"]
        }

        test("in a merged track with nothing after it, its header follows the last five") {
            book("Part I", "1", "2", "3", "4", "5", "6", "Part II").previewWith(currentIndex = 7) shouldBe
                ["[Part I]", "2", "3", "4", "5", "6", "[Part II]"]
        }

        test("in one of several merged tracks in a row, its own header is there, wherever the row to centre on is") {
            book("1", "2", "3", "4", "5", "6", "Part I", "Part II", "Part III", "7", "8", "9", "10", "11")
                .previewWith(currentIndex = 7) shouldBe
                ["5", "6", "[Part I]", "[Part II]", "[Part III]", "7", "8", "9"]
            book("Part A", "1", "2", "3", "4", "5", "6", "7", "Part I", "Part II").previewWith(currentIndex = 9) shouldBe
                ["[Part A]", "3", "4", "5", "6", "7", "[Part I]", "[Part II]"]
        }

        test("a window inside a book with no parts is headed by the book") {
            book("a", "b", "c", "d", "e", "f", "g", "h")
                .opensBook(0, "Book One")
                .previewWith(currentIndex = 5) shouldBe
                ["{Book One}", "d", "e", "f", "g", "h"]
        }

        test("a window inside a part of a book is headed by the book, then the part") {
            book("a", "Part I", "c", "d", "e", "f", "g", "h")
                .opensBook(0, "Book One")
                .previewWith(currentIndex = 5) shouldBe
                ["{Book One}", "[Part I]", "d", "e", "f", "g", "h"]
        }

        test("a window crossing into the next book shows its heading, and the old part's header stays behind") {
            book("Part I", "1", "2", "3", "Part II", "4", "5", "6")
                .opensBook(0, "Book One")
                .opensBook(4, "Book Two")
                .previewWith(currentIndex = 4) shouldBe
                ["{Book One}", "[Part I]", "2", "3", "{Book Two}", "[Part II]", "4", "5", "6"]
        }

        test("a header never takes a chapter's place: there are five numbered rows wherever the reader is") {
            val chapters = book("Part I", "1", "2", "3", "4", "Part II", "5", "6", "7", "8", "Part III")

            chapters.indices.forEach { index ->
                val rows = chapters.groupedChapters(index).shouldNotBeNull().previewRows
                withClue("reading ${chapters[index].id}") {
                    rows.count { it is ChapterRow } shouldBe 5
                    rows.names().map { it.trim('[', ']') } shouldContain chapters[index].id
                }
            }
        }

        test("a book of five numbered chapters or fewer is shown whole, so there is nothing more to open") {
            val short = book("Part I", "1", "2", "3", "Part II", "4", "5", "Part III").groupedChapters(0).shouldNotBeNull()
            short.previewRows shouldBe short.rows
            short.hasMore shouldBe false

            book("Part I", "1", "2", "3", "4", "5", "6").groupedChapters(0).shouldNotBeNull().hasMore shouldBe true
        }

        test("the chapters it shows include the ones shown as headers") {
            book("Part I", "1", "2", "3", "4", "Part II", "5", "6", "7", "8")
                .groupedChapters(currentIndex = 5)
                .shouldNotBeNull()
                .previewChapterIds shouldBe ["Part I", "3", "4", "Part II", "5", "6", "7"]
        }

        test("the whole outline lists every chapter under its header") {
            val grouped = book("Part I", "1", "Part II", "2").groupedChapters(currentIndex = 2).shouldNotBeNull()

            grouped.rows.names() shouldBe ["[Part I]", "1", "[Part II]", "2"]
        }
    })
