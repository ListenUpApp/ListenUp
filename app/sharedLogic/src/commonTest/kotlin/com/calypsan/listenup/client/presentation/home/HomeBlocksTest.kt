package com.calypsan.listenup.client.presentation.home

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/** Spec §2.1 (the order never changes), §3.1/§3.3 (notices) and §3.4 (wide arrangements), in one place. */
class HomeBlocksTest :
    FunSpec({
        val finished =
            HomeSlot.JustFinished(
                FinishedCard(
                    book = FinishedBook("wok", "The Way of Kings", "Brandon Sanderson", null, null, 163_800_000L),
                    startedAtMs = null,
                    finishedAtMs = 0L,
                    yourHalfStars = null,
                    next = null,
                    alsoFinished = AlsoFinished(names = [], othersCount = 0),
                ),
            )
        val nothing = HomeSlot.NothingInProgress(candidate = null)
        val welcome = HomeSlot.NewListener(covers = [])

        fun blocks(
            slot: HomeSlot,
            hasInProgressRow: Boolean,
            isWide: Boolean = false,
            isOffline: Boolean = false,
            continueListeningFailed: Boolean = false,
            showsStrip: Boolean = false,
        ) = homeBlocks(
            slot = slot,
            isOffline = isOffline,
            continueListeningFailed = continueListeningFailed,
            showsStrip = showsStrip,
            hasInProgressRow = hasInProgressRow,
            isWide = isWide,
        )

        test("a loaded book on a phone: continue listening, stats, shelves — no slot") {
            blocks(HomeSlot.Absent, hasInProgressRow = true) shouldBe
                [HomeBlock.ContinueListening, HomeBlock.Stats, HomeBlock.Shelves]
        }

        test("an empty list: no Continue listening section at all") {
            blocks(HomeSlot.Absent, hasInProgressRow = false) shouldBe [HomeBlock.Stats, HomeBlock.Shelves]
        }

        test("a loaded book on a wide window: continue listening, then stats beside shelves") {
            blocks(HomeSlot.Absent, hasInProgressRow = true, isWide = true) shouldBe
                [HomeBlock.ContinueListening, HomeBlock.StatsBesideShelves]
        }

        test("a slot on a wide window: beside stats, then continue listening, then shelves") {
            blocks(finished, hasInProgressRow = true, isWide = true) shouldBe
                [HomeBlock.SlotBesideStats, HomeBlock.ContinueListening, HomeBlock.Shelves]
        }

        test("every slot kind leads, in the slot position") {
            blocks(finished, hasInProgressRow = true) shouldBe
                [HomeBlock.Finished, HomeBlock.ContinueListening, HomeBlock.Stats, HomeBlock.Shelves]
            blocks(nothing, hasInProgressRow = false) shouldBe
                [HomeBlock.NothingInProgress, HomeBlock.Stats, HomeBlock.Shelves]
            blocks(welcome, hasInProgressRow = false) shouldBe
                [HomeBlock.Welcome, HomeBlock.Stats, HomeBlock.Shelves]
        }

        test("first sync puts the strip above a skeleton slot and keeps the rest in order") {
            blocks(HomeSlot.FirstSync, hasInProgressRow = true, showsStrip = true) shouldBe
                [
                    HomeBlock.FirstSyncStrip,
                    HomeBlock.FirstSync,
                    HomeBlock.ContinueListening,
                    HomeBlock.Stats,
                    HomeBlock.Shelves,
                ]
        }

        test("a scan or an arriving library shows the strip above any slot, and with no slot at all (H5)") {
            blocks(finished, hasInProgressRow = false, showsStrip = true) shouldBe
                [HomeBlock.FirstSyncStrip, HomeBlock.Finished, HomeBlock.Stats, HomeBlock.Shelves]
            blocks(HomeSlot.Absent, hasInProgressRow = true, showsStrip = true) shouldBe
                [HomeBlock.FirstSyncStrip, HomeBlock.ContinueListening, HomeBlock.Stats, HomeBlock.Shelves]
        }

        test("the offline pill sits under the greeting, above the strip, and never reorders the rest") {
            blocks(HomeSlot.Absent, hasInProgressRow = true, isOffline = true) shouldBe
                [HomeBlock.Offline, HomeBlock.ContinueListening, HomeBlock.Stats, HomeBlock.Shelves]
            blocks(finished, hasInProgressRow = false, isOffline = true, showsStrip = true) shouldBe
                [HomeBlock.Offline, HomeBlock.FirstSyncStrip, HomeBlock.Finished, HomeBlock.Stats, HomeBlock.Shelves]
        }

        test("a failed Continue Listening takes the slot position as one line") {
            blocks(HomeSlot.Absent, hasInProgressRow = false, continueListeningFailed = true) shouldBe
                [HomeBlock.ContinueListeningFailed, HomeBlock.Stats, HomeBlock.Shelves]
        }

        test("offline and a failed Continue Listening both show: they are separate signals") {
            blocks(HomeSlot.Absent, hasInProgressRow = false, isOffline = true, continueListeningFailed = true) shouldBe
                [HomeBlock.Offline, HomeBlock.ContinueListeningFailed, HomeBlock.Stats, HomeBlock.Shelves]
        }

        test("on a wide window every slot sits beside the stats") {
            [finished, nothing, welcome, HomeSlot.FirstSync].forEach { slot ->
                blocks(slot, hasInProgressRow = true, isWide = true).first() shouldBe HomeBlock.SlotBesideStats
            }
        }
    })
