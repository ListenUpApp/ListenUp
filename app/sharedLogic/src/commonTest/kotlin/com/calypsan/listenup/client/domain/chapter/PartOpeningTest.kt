package com.calypsan.listenup.client.domain.chapter

import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.client.domain.model.Chapter
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

private infix fun String.isTheSameAs(other: String) {
    withClue("[$this] and [$other]") {
        isSameName(this, other) shouldBe true
        isSameName(other, this) shouldBe true
    }
}

private infix fun String.isNot(other: String) {
    withClue("[$this] and [$other]") {
        isSameName(this, other) shouldBe false
        isSameName(other, this) shouldBe false
    }
}

/** Which chapters are shown as their part's header: those with the part's own name, compared as [isSameName] does. */
class PartOpeningTest :
    FunSpec({

        test("capitals don't count") {
            "PART ONE: The Harbour" isTheSameAs "Part One: the harbour"
            "ÉPILOGUE" isTheSameAs "épilogue"
        }

        test("spaces around a name, and how many there are inside it, don't count") {
            "  Part One " isTheSameAs "Part One"
            "Part   One" isTheSameAs "Part One"
            withClue("no-break space, thin space, tab and line break") {
                "Part\u00A0One" isTheSameAs "Part One"
                "Part\u2009One" isTheSameAs "Part One"
                "Part\t\nOne" isTheSameAs "Part One"
            }
        }

        test("a space that is missing altogether does count") {
            "PartOne" isNot "Part One"
        }

        test("every kind of dash is one dash") {
            for (dash in ["\u2010", "\u2011", "\u2012", "\u2013", "\u2014", "\u2015", "\u2212"]) {
                "Part One $dash The Harbour" isTheSameAs "Part One - The Harbour"
            }
        }

        test("curly quotes are their straight ones, and single ones are not double ones") {
            "The Pilot\u2019s \u201CDebt\u201D" isTheSameAs "The Pilot's \"Debt\""
            "\u2018Salt\u2019" isTheSameAs "'Salt'"
            "'Salt'" isNot "\"Salt\""
        }

        test("all of it together") {
            "PART ONE \u2014 The Harbour" isTheSameAs "Part One \u2013  The Harbour"
        }

        test("nothing else is ignored") {
            "Part 1" isNot "Part I"
            "Part 1" isNot "Part One"
            "Part 1: Salt" isNot "Part 1 - Salt"
            "Part 1 2" isNot "Part 12"
            "Part One." isNot "Part One"
            "Part One" isNot "Part One: The Harbour"
            "Cafe" isNot "Café"
        }

        test("a blank name is the same as nothing, itself included") {
            "" isNot ""
            " " isNot ""
            "" isNot "Part One"
        }

        test("a chapter merges only into a part it opens itself") {
            val opener = Chapter(id = "a", title = "Part One", duration = 1, startTime = 0, partTitle = "part one")

            opener.mergesIntoItsPart() shouldBe true
            opener.copy(partTitle = null).mergesIntoItsPart() shouldBe false
            opener.copy(partTitle = null, bookTitle = "Part One").mergesIntoItsPart() shouldBe false
            opener.copy(partTitle = "The Harbour").mergesIntoItsPart() shouldBe false
        }

        test("a choice made by hand wins over the names, both ways, and only on a chapter that opens a part") {
            val opener = Chapter(id = "a", title = "Part One", duration = 1, startTime = 0, partTitle = "Part One")
            val other = opener.copy(title = "Harbour")

            opener.copy(partOpening = PartOpening.SEPARATE).mergesIntoItsPart() shouldBe false
            other.copy(partOpening = PartOpening.MERGED).mergesIntoItsPart() shouldBe true
            [opener.mergesIntoItsPart(), other.mergesIntoItsPart()] shouldBe [true, false]
            other.copy(partTitle = null, partOpening = PartOpening.MERGED).mergesIntoItsPart() shouldBe false
        }
    })
