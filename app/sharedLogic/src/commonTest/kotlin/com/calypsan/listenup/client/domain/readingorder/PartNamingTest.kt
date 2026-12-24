package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.client.domain.model.BookSeries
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

        test("chapter numbers are a range, or one number") {
            chapterNumbers(73, 89) shouldBe "73–89"
            chapterNumbers(62, 62) shouldBe "62"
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
