package com.calypsan.listenup.client.domain.chapter

import com.calypsan.listenup.client.domain.model.Chapter
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** Chapters named by their titles: `Part x` opens a part of that name, and `{Book}Title` a book called `Book`. */
private fun audiobook(vararg names: String): List<Chapter> =
    names.mapIndexed { index, name ->
        val title = name.substringAfter('}')
        Chapter(
            id = name,
            title = title,
            duration = 100L,
            startTime = index * 100L,
            partTitle = title.takeIf { it.startsWith("Part") },
            bookTitle = if ('}' in name) name.substringBefore('}').removePrefix("{") else null,
        )
    }

private fun ChapterNumbering.numbers(chapters: List<Chapter>): List<Int?> = chapters.indices.map(::numberAt)

/** [ChapterNumbers]: the one place a surface gets the number and the total it shows. */
class ChapterNumbersTest :
    FunSpec({

        test("a book without parts counts every chapter") {
            val chapters = audiobook("Credits", "One", "Two")
            val numbers = ChapterNumbers.of(chapters)

            numbers.numbers(chapters) shouldBe [1, 2, 3]
            numbers.count shouldBe 3
            numbers.countAt(1) shouldBe 3
        }

        test("credits and a prologue come first in the count, and a merged track takes no number") {
            val chapters = audiobook("Credits", "Prologue", "Part One", "Chapter 1", "Chapter 2", "Part Two", "Chapter 3")
            val numbers = ChapterNumbers.of(chapters)

            numbers.numbers(chapters) shouldBe [1, 2, null, 3, 4, null, 5]
            numbers.count shouldBe 5
        }

        test("the total is there in a merged track too, for a surface that shows only that") {
            ChapterNumbers.of(audiobook("Part One", "Chapter 1")).countAt(0) shouldBe 1
        }

        test("each book of several counts from one, and has its own total") {
            val chapters =
                audiobook("Credits", "{Harbour}Part One", "Chapter 1", "Chapter 2", "{Shore}Part One", "Chapter 1", "End")
            val numbers = ChapterNumbers.of(chapters)

            numbers.numbers(chapters) shouldBe [1, null, 1, 2, null, 1, 2]
            numbers.count shouldBe 5
            chapters.indices.map(numbers::countAt) shouldBe [1, 2, 2, 2, 2, 2, 2]
        }

        test("a number leads back to its place, in the book asked about") {
            val chapters = audiobook("{Harbour}Part One", "Chapter 1", "{Shore}Part One", "Chapter 1", "Chapter 2")
            val numbers = ChapterNumbers.of(chapters)

            numbers.indexOf(number = 1, index = 0) shouldBe 1
            numbers.indexOf(number = 1, index = 4) shouldBe 3
            numbers.indexOf(number = 2, index = 1) shouldBe null
            numbers.indexOf(number = 0, index = 1) shouldBe null
        }

        test("a book of nothing but merged tracks has no numbers") {
            val numbers = ChapterNumbers.of(audiobook("Part One", "Part Two"))

            numbers.count shouldBe 0
            numbers.countAt(0) shouldBe 0
            numbers.numberAt(1) shouldBe null
        }

        test("no chapter, no number") {
            val none = ChapterNumbers.of([])

            none.count shouldBe 0
            none.numberAt(0) shouldBe null
            none.numberAt(-1) shouldBe null
            none.countAt(-1) shouldBe 0
        }
    })
