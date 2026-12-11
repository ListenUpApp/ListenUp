package com.calypsan.listenup.client.presentation.bookdetail

import com.calypsan.listenup.client.domain.readers.BookReaders
import com.calypsan.listenup.client.domain.readers.Reader
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

private fun reader(
    id: String,
    you: Boolean = false,
    pct: Int? = null,
    finishes: List<Long> = [],
) = Reader(userId = id, displayName = id.replaceFirstChar { it.uppercase() }, isYou = you, currentProgressPct = pct, finishes = finishes)

class ReadersSummaryTest :
    FunSpec({
        test("you are never in it") {
            val summary = BookReaders([reader("me", you = true, pct = 40), reader("maya", pct = 10)]).summary()
            summary.listening.map { it.userId } shouldBe ["maya"]
            summary.avatars.map { it.userId } shouldBe ["maya"]
        }

        test("listening comes before finished, and someone listening again is listening, not finished") {
            val summary =
                BookReaders(
                    [reader("tom", finishes = [5L]), reader("maya", pct = 30, finishes = [2L])],
                ).summary()
            summary.listening.map { it.userId } shouldBe ["maya"]
            summary.finished.map { it.userId } shouldBe ["tom"]
            summary.avatars.map { it.userId } shouldBe ["maya", "tom"]
        }

        test("at most three avatars; the sentence names two a clause and counts the rest") {
            val summary =
                BookReaders(
                    ["a", "b", "c", "d", "e"].map { reader(it, pct = 10) } + reader("f", finishes = [1L]),
                ).summary()
            summary.avatars.map { it.userId } shouldBe ["a", "b", "c"]
            summary.othersCount shouldBe 3
        }

        test("only you: empty, so the line hides") {
            BookReaders([reader("me", you = true, pct = 40)]).summary() shouldBe
                ReadersSummary(listening = [], finished = [], avatars = [], othersCount = 0)
        }

        test("a reader with neither progress nor a finish is in neither clause") {
            BookReaders([reader("idle")]).summary().avatars shouldBe []
        }

        test("the sentence's names are first names, as the boards write them") {
            ReaderRef("p", "Priya Nair").firstName shouldBe "Priya"
            ReaderRef("m", "Maya").firstName shouldBe "Maya"
            ReaderRef("j", "  Jean-Luc   Picard ").firstName shouldBe "Jean-Luc"
            ReaderRef("x", "").firstName shouldBe ""
        }
    })
