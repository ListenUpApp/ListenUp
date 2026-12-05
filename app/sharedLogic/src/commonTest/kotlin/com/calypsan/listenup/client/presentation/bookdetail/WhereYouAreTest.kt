package com.calypsan.listenup.client.presentation.bookdetail

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** The current chapter's row says where the listener is: one rule, which every platform maps to its own words. */
class WhereYouAreTest :
    FunSpec({
        fun current(
            elapsedMs: Long,
            isInPlayer: Boolean,
        ) = CurrentChapter(
            index = 5,
            number = 6,
            title = "Bridge Four",
            startMs = 3_000_000L,
            elapsedInChapterMs = elapsedMs,
            isInPlayer = isInPlayer,
        )

        test("the player's own book is Now playing, with how far in") {
            current(elapsedMs = 720_000L, isInPlayer = true).whereYouAre shouldBe
                WhereYouAre(WhereYouAreKind.NowPlaying, elapsedMs = 720_000L)
        }

        test("while another book is in the player, it is You're here, with how far in") {
            current(elapsedMs = 720_000L, isInPlayer = false).whereYouAre shouldBe
                WhereYouAre(WhereYouAreKind.YoureHere, elapsedMs = 720_000L)
        }

        test("under a minute in there is nothing to count yet") {
            current(elapsedMs = 59_999L, isInPlayer = true).whereYouAre.elapsedMs shouldBe null
            current(elapsedMs = 0L, isInPlayer = false).whereYouAre.elapsedMs shouldBe null
        }

        test("a minute in exactly, the count starts") {
            current(elapsedMs = 60_000L, isInPlayer = false).whereYouAre.elapsedMs shouldBe 60_000L
        }
    })
