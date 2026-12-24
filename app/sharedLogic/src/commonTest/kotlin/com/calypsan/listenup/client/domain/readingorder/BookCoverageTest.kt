package com.calypsan.listenup.client.domain.readingorder

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** Whether finished parts make up the whole book, but for its preface, essays and credits. */
class BookCoverageTest :
    FunSpec({
        test("nine stories among postscripts and essays cover their book, eight don't, whichever is missing") {
            covers(NINE_LANTERNS) shouldBe true
            for (missing in 0..8) covers(NINE_LANTERNS) { it != missing } shouldBe false
        }

        test("fourteen stories cover their book, two or thirteen don't") {
            covers(FOURTEEN_DOORS) shouldBe true
            covers(FOURTEEN_DOORS) { it in 5..6 } shouldBe false
            for (missing in 0..13) covers(FOURTEEN_DOORS) { it != missing } shouldBe false
        }

        test("five stories that run to the very end cover their book") {
            covers(PAPER_KITES) shouldBe true
            covers(PAPER_KITES) { it != 4 } shouldBe false
        }

        test("fifteen minutes outside the parts are fine, at the start, between them and at the end; a moment more is not") {
            fun covered(vararg parts: BookStretch) = partsCoverBook(parts.toList(), bookDurationMs = 100 * MINUTE)

            covered(minutes(15, 40), minutes(55, 85)) shouldBe true
            covered(BookStretch(15 * MINUTE + 1, 40 * MINUTE), minutes(55, 85)) shouldBe false
            covered(minutes(15, 40), BookStretch(55 * MINUTE + 1, 85 * MINUTE)) shouldBe false
            covered(minutes(15, 40), BookStretch(55 * MINUTE, 85 * MINUTE - 1)) shouldBe false
        }

        test("parts may overlap, repeat, hold one another and come in any order") {
            partsCoverBook([minutes(40, 100), minutes(0, 90), minutes(50, 60), minutes(0, 90)], 100 * MINUTE) shouldBe true
            partsCoverBook([minutes(50, 100), minutes(0, 30), minutes(10, 20)], 100 * MINUTE) shouldBe false
        }

        test("a book no part of which is finished, or whose length is unknown, isn't covered") {
            partsCoverBook([], 10 * MINUTE) shouldBe false
            partsCoverBook([minutes(0, 10)], 0) shouldBe false
        }
    })

/** Whether [book]'s stories cover it when those at the indexes [finished] are finished. */
private fun covers(
    book: String,
    finished: (Int) -> Boolean = { true },
): Boolean {
    val chapters = chaptersOf(book)
    val parts =
        findStories(chapters).filterIndexed { index, _ -> finished(index) }.map { story ->
            val start = chapters[story.firstChapter - 1].startTime
            BookStretch(start, start + story.durationMs)
        }
    return partsCoverBook(parts, chapters.sumOf { it.duration })
}

internal const val MINUTE = 60_000L

internal fun minutes(
    start: Int,
    end: Int,
) = BookStretch(start * MINUTE, end * MINUTE)
