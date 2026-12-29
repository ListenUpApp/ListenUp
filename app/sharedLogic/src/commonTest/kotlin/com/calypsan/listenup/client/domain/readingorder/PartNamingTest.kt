package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.domain.model.Chapter
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

/** What an entry's row calls a part or a guest, and says about where it is from. */
class PartNamingTest :
    FunSpec({
        test("a part names its book, unless it has the book's own name") {
            partNote("Lucky Tom", "Winter Tales") shouldBe EntryNote.FromBook("Winter Tales")
            partNote("tom’s  winter tale", "Tom's Winter Tale") shouldBe EntryNote.PartOfTheBook
        }

        test("a guest names the series it is in, with its number when it has one") {
            guestNote([BookSeries("d", "Harbour Tales", 4.0), BookSeries("x", "Lucky Tom", 1.0)]) shouldBe
                EntryNote.OtherSeries("Harbour Tales", "4")
            guestNote([BookSeries("d", "Harbour Tales")]) shouldBe EntryNote.OtherSeries("Harbour Tales", null)
            guestNote([]) shouldBe EntryNote.OutsideThisSeries
        }

        test("chapter numbers are a range, or one number, as the book page shows them") {
            val chapters = List(4) { chapter("Tale $it") }

            chapters.shownChapterNumbers(first = 1, last = 3) shouldBe ShownChapters(2, 4)
            chapters.shownChapterNumbers(first = 2, last = 2) shouldBe ShownChapters(3, 3)
        }

        test("a range reads as one, and a single chapter as its number") {
            ShownChapters(first = 2, last = 4).label shouldBe "2–4"
            ShownChapters(first = 3, last = 3).label shouldBe "3"
        }

        test("a merged track at the start is passed over, and one on its own has no number") {
            val chapters = [chapter("Credits"), chapter("Lucky Tom", part = "Lucky Tom"), chapter("Smoke"), chapter("Ash")]

            chapters.shownChapterNumbers(first = 1, last = 3) shouldBe ShownChapters(2, 3)
            chapters.shownChapterNumbers(first = 1, last = 1).shouldBeNull()
        }

        test("a range over two books in one, each with its own numbers, is none") {
            val chapters = [chapter("One"), chapter("Two"), chapter("One again", book = "Winter Tales"), chapter("Two again")]

            chapters.shownChapterNumbers(first = 1, last = 3).shouldBeNull()
            chapters.shownChapterNumbers(first = 2, last = 3) shouldBe ShownChapters(1, 2)
        }

        test("the suggested name is the first chapter's, without a part number and year before it") {
            suggestedPartName(" Lucky\u00a0Tom ") shouldBe "Lucky Tom"
            suggestedPartName("Part 2: 1956: Kites over Avalon") shouldBe "Kites over Avalon"
            suggestedPartName("Part One - The Ferry") shouldBe "The Ferry"
            suggestedPartName("Part One") shouldBe "Part One"
            suggestedPartName("Chapter 5: Smoke") shouldBe "Chapter 5: Smoke"
        }

        test("a chapter without a name suggests none") {
            suggestedPartName(" ").shouldBeNull()
        }
    })

private fun chapter(
    title: String,
    part: String? = null,
    book: String? = null,
) = Chapter(id = title, title = title, duration = 1L, startTime = 0L, partTitle = part, bookTitle = book)
