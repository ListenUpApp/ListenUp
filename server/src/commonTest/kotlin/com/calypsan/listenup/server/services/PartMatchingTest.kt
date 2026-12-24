package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

private const val MINUTE = 60_000L

/** Chapters given as name and start; each ends where the next one starts, the last one at [endMs]. */
private fun book(
    vararg chapters: Pair<String, Long>,
    endMs: Long = chapters.last().second + 10 * MINUTE,
) = PartMatching.of(chapters.map { [title, start] -> StoredChapter(title, start, durationMs = 1) }, endMs)

private fun chapter(
    number: Int,
    title: String,
    startMs: Long,
) = ReadingOrderPartChapter(number, title, startMs)

/** Finding a part's first and last chapter again after the chapters of its book changed. */
class PartMatchingTest :
    FunSpec({
        val first = chapter(2, "Glass Harbour", 10 * MINUTE)
        val last = chapter(3, "Epilogue", 20 * MINUTE)

        test("nothing changed: the same chapters, up to where the next one starts") {
            book("The Clockmaker" to 0, "Glass Harbour" to 10 * MINUTE, "Epilogue" to 20 * MINUTE, "Winter Bees" to 30 * MINUTE)
                .again(first, last) shouldBe PartEnds(first, last, 30 * MINUTE)
        }

        test("a part up to the last chapter ends where the book does, or after that chapter when the length is unknown") {
            book("A" to 0, "Glass Harbour" to 10 * MINUTE, "Epilogue" to 20 * MINUTE, endMs = 27 * MINUTE)
                .again(first, last)
                .shouldNotBeNull()
                .endMs shouldBe 27 * MINUTE
            val only = chapter(1, "Glass Harbour", 0)
            PartMatching
                .of([StoredChapter("Glass Harbour", 0, durationMs = 5_000)], bookDurationMs = 0)
                .again(only, only)
                .shouldNotBeNull()
                .endMs shouldBe 5_000
        }

        test("case, spaces and punctuation don't make another name") {
            book("A" to 0, "  GLASS-HARBOUR." to 14 * MINUTE, "Epilogue" to 24 * MINUTE)
                .again(first, last)
                .shouldNotBeNull()
                .first shouldBe chapter(2, "  GLASS-HARBOUR.", 14 * MINUTE)
        }

        test("a renamed chapter is found by its start, and its new name is taken") {
            book("A" to 0, "Chapter 2" to 10 * MINUTE + 1_500, "Epilogue" to 20 * MINUTE).again(first, last) shouldBe
                PartEnds(chapter(2, "Chapter 2", 10 * MINUTE + 1_500), last, 30 * MINUTE)
        }

        test("a start more than two seconds away under another name is another chapter") {
            book("A" to 0, "Chapter 2" to 10 * MINUTE + 2_001, "Epilogue" to 20 * MINUTE).again(first, last).shouldBeNull()
        }

        test("an intro added in front moves every chapter, and both ends with them") {
            val intro = 20_000L
            book(
                "Intro" to 0,
                "A" to intro,
                "Glass Harbour" to 10 * MINUTE + intro,
                "Epilogue" to 20 * MINUTE + intro,
                "Winter Bees" to 30 * MINUTE + intro,
            ).again(first, last) shouldBe
                PartEnds(
                    chapter(3, "Glass Harbour", 10 * MINUTE + intro),
                    chapter(4, "Epilogue", 20 * MINUTE + intro),
                    30 * MINUTE + intro,
                )
        }

        test("a unique name is found however far it moved") {
            book("A" to 0, "Epilogue" to 200 * MINUTE, "B" to 210 * MINUTE)
                .again(chapter(1, "A", 0), last)
                .shouldNotBeNull()
                .last shouldBe chapter(2, "Epilogue", 200 * MINUTE)
        }

        test("the first chapter split in two keeps its start; the last one split in two ends at its first half") {
            book(
                "A" to 0,
                "Glass Harbour" to 10 * MINUTE,
                "Glass Harbour, continued" to 15 * MINUTE,
                "Epilogue" to 20 * MINUTE,
                "Epilogue, continued" to 25 * MINUTE,
                "Winter Bees" to 30 * MINUTE,
            ).again(first, last) shouldBe PartEnds(first, chapter(4, "Epilogue", 20 * MINUTE), 25 * MINUTE)
        }

        test("a repeated name counts at its old start, or alone within a minute of it") {
            val third = chapter(3, "Chapter 1", 20 * MINUTE)
            book("Chapter 1" to 0, "Chapter 1" to 10 * MINUTE, "Chapter 1" to 20 * MINUTE + 50_000, "Chapter 1" to 30 * MINUTE)
                .again(third, third)
                .shouldNotBeNull()
                .first shouldBe chapter(3, "Chapter 1", 20 * MINUTE + 50_000)
            book("Chapter 1" to 0, "Chapter 1" to 10 * MINUTE, "Chapter 1" to 22 * MINUTE, "Chapter 1" to 30 * MINUTE)
                .again(third, third)
                .shouldBeNull()
            book("Chapter 1" to 0, "Chapter 1" to 19 * MINUTE + 30_000, "Chapter 1" to 20 * MINUTE + 30_000)
                .again(third, third)
                .shouldBeNull()
        }

        test("the same name nearby wins over another chapter that is nearer") {
            book("A" to 0, "Trailer" to 10 * MINUTE + 100, "Glass Harbour" to 10 * MINUTE + 1_900, "Epilogue" to 20 * MINUTE)
                .again(first, last)
                .shouldNotBeNull()
                .first.number shouldBe 3
        }

        test("a chapter without a name is found by its start only") {
            val nameless = chapter(2, "", 10 * MINUTE)
            book("" to 0, "" to 10 * MINUTE + 500)
                .again(nameless, nameless)
                .shouldNotBeNull()
                .first.number shouldBe 2
            book("..." to 0, "" to 12 * MINUTE).again(nameless, nameless).shouldBeNull()
        }

        test("one end lost, the ends in the wrong order, or no chapters at all: lost") {
            book("A" to 0, "Glass Harbour" to 10 * MINUTE).again(first, last).shouldBeNull()
            book("Epilogue" to 0, "Glass Harbour" to 40 * MINUTE).again(first, last).shouldBeNull()
            PartMatching.of([], bookDurationMs = 10 * MINUTE).again(first, last).shouldBeNull()
        }

        test("a part is made from chapters exactly as the book has them, first to last") {
            val now = book("The Clockmaker" to 0, "Glass Harbour" to 10 * MINUTE, "Epilogue" to 20 * MINUTE)
            now.exactly(first, last) shouldBe PartEnds(first, last, 30 * MINUTE)
            now.exactly(first, first) shouldBe PartEnds(first, first, 20 * MINUTE)
            now.exactly(last, first).shouldBeNull()
            now.exactly(first.copy(title = "glass harbour"), last).shouldBeNull()
            now.exactly(first.copy(startMs = 1), last).shouldBeNull()
            now.exactly(first.copy(number = 1), last).shouldBeNull()
        }
    })
