package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.model.Chapter
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

private fun infoAt(
    positionMs: Long,
    chapters: List<Chapter>,
    totalDurationMs: Long?,
) = chapterInfoAt(
    positionMs = positionMs,
    chapters = chapters,
    numbers = ChapterNumbers.of(chapters),
    totalDurationMs = totalDurationMs,
)

class ChapterInfoAtTest :
    FunSpec({
        val chapters =
            [
                Chapter(id = "c0", title = "Prologue", duration = 60_000, startTime = 0),
                Chapter(id = "c1", title = "Chapter 1", duration = 60_000, startTime = 60_000),
                Chapter(id = "c2", title = "Bridge Four", duration = 80_000, startTime = 120_000),
            ]

        test("no chapters means no chapter") {
            infoAt(positionMs = 5_000, chapters = [], totalDurationMs = 200_000).shouldBeNull()
        }
        test("the chapter that contains the playhead, with its end and the time left") {
            val info = infoAt(positionMs = 130_000, chapters = chapters, totalDurationMs = 200_000)!!
            info.index shouldBe 2
            info.startMs shouldBe 120_000
            info.endMs shouldBe 200_000
            info.remainingMs shouldBe 70_000
            info.number shouldBe 3
            info.totalChapters shouldBe 3
            info.isGenericTitle shouldBe false
        }
        test("a boundary belongs to the chapter that starts there") {
            infoAt(positionMs = 60_000, chapters = chapters, totalDurationMs = 200_000)!!.index shouldBe 1
        }
        test("before the first start reads as the first chapter") {
            val late = [Chapter(id = "a", title = "A", duration = 10, startTime = 500)]
            infoAt(positionMs = 0, chapters = late, totalDurationMs = 1_000)!!.index shouldBe 0
        }
        test("generic titles are recognised") {
            infoAt(positionMs = 61_000, chapters = chapters, totalDurationMs = 200_000)!!.isGenericTitle shouldBe true
        }
        test("a chapter shown as its part's header has no number, and the ones after it count past it") {
            val marked = chapters.mapIndexed { i, c -> if (i == 1) c.copy(partTitle = "CHAPTER 1") else c }

            val merged = infoAt(positionMs = 61_000, chapters = marked, totalDurationMs = 200_000)!!
            merged.index shouldBe 1
            merged.number shouldBe null
            merged.totalChapters shouldBe 2

            val next = infoAt(positionMs = 130_000, chapters = marked, totalDurationMs = 200_000)!!
            next.index shouldBe 2
            next.number shouldBe 2
        }
        test("in several books in one, the number and the total are the current book's") {
            val books = chapters.mapIndexed { i, c -> if (i == 1) c.copy(bookTitle = "The Second Tale") else c }

            val info = infoAt(positionMs = 130_000, chapters = books, totalDurationMs = 200_000)!!
            info.index shouldBe 2
            info.number shouldBe 2
            info.totalChapters shouldBe 2
        }
        test("an unknown duration ends the last chapter at its own start") {
            infoAt(positionMs = 130_000, chapters = chapters, totalDurationMs = null)!!.endMs shouldBe 120_000
        }
    })
