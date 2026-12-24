package com.calypsan.listenup.client.features.listeninghistory

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeUnique
import io.kotest.matchers.shouldBe

/** How days become the items of the list, and where a day or a month is found among them. */
class HistoryMonthsTest :
    FunSpec({
        fun keys(months: List<HistoryMonth>) = months.map { month -> month.entries.map { it.key } }

        test("each past month has a marker, and this month has none") {
            val months = historyMonths(TODAY, manyDays(60), expandedDays = emptySet())
            months.map { it.month to it.hasMarker } shouldBe
                ["2026-12" to false, "2026-11" to true, "2026-10" to true]
        }

        test("a day is its heading, its sittings, then its brief plays in one line") {
            val [december] = historyMonths(TODAY, oddDays.take(1), expandedDays = emptySet())
            december.entries.map { it.key } shouldBe
                ["day-2026-12-12", "sitting-sat-1", "sitting-sat-2", "brief-2026-12-12"]
            (december.entries.last() as HistoryEntry.BriefPlays).position shouldBe SegmentPosition(2, 3)
        }

        test("unfolded, the brief plays follow their line and the last of them ends the group") {
            val [december] = historyMonths(TODAY, oddDays.take(1), expandedDays = setOf("2026-12-12"))
            december.entries.takeLast(3).map { it.key } shouldBe
                ["brief-play-brief-1", "brief-play-brief-2", "brief-play-brief-3"]
            (december.entries.last() as HistoryEntry.BriefPlay).position shouldBe SegmentPosition(5, 6)
        }

        test("no two items share a key") {
            keys(historyMonths(TODAY, week + oddDays, oddDays.map { it.date }.toSet())).flatten().shouldBeUnique()
        }

        test("a day is found at its heading, past the markers above it") {
            val months = historyMonths(TODAY, manyDays(60), expandedDays = emptySet())
            // December's 17 days of 3 items, November's marker, then 2 days of 3.
            months.indexOfDay("2026-11-28") shouldBe 17 * 3 + 1 + 2 * 3
        }

        test("a month's first day is found at the month's marker, so both are seen") {
            historyMonths(TODAY, manyDays(60), emptySet()).indexOfDay("2026-11-30") shouldBe 17 * 3
        }

        test("a day that is not there is not found") {
            historyMonths(TODAY, week, emptySet()).indexOfDay("2020-01-01") shouldBe null
        }

        test("each month starts where the one above it ends") {
            historyMonths(TODAY, manyDays(60), emptySet()).startIndexes() shouldBe [0, 51, 51 + 1 + 90]
        }
    })

/** "9:41–10:38 pm": a marker both times share is written once. */
class SharedMarkerTest :
    FunSpec({
        test("the same half of the day is said once, after the second time") {
            withSharedMarkerOnce("9:41 pm", "10:38 pm") shouldBe ("9:41" to "10:38 pm")
        }

        test("a sitting past noon or midnight says both") {
            withSharedMarkerOnce("11:48 pm", "12:14 am") shouldBe ("11:48 pm" to "12:14 am")
        }

        test("a 24-hour clock is left alone") {
            withSharedMarkerOnce("21:41", "22:38") shouldBe ("21:41" to "22:38")
        }

        test("a marker written first stays on the first time") {
            withSharedMarkerOnce("下午9:41", "下午10:38") shouldBe ("下午9:41" to "10:38")
        }
    })
