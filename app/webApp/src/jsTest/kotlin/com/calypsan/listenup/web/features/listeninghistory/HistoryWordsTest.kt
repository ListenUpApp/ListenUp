package com.calypsan.listenup.web.features.listeninghistory

import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.domain.history.TimelinePoint
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The history's words, drawn and spoken. The runner's browser speaks American English. */
class HistoryWordsTest :
    FunSpec({
        val clock = HistoryClock(TODAY, ZONE)

        test("a length is seconds under a minute, then hours and minutes without a zero part") {
            HistoryWords.length(14.seconds.inWholeMilliseconds) shouldBe "14s"
            HistoryWords.length(47.minutes.inWholeMilliseconds) shouldBe "47m"
            HistoryWords.length(2.hours.inWholeMilliseconds) shouldBe "2h"
            HistoryWords.length((1.hours + 16.minutes).inWholeMilliseconds) shouldBe "1h 16m"
            SpokenHistory.length(1_000) shouldBe "1 second"
            SpokenHistory.length((1.hours + 16.minutes).inWholeMilliseconds) shouldBe "1 hour 16 minutes"
        }

        test("totals and brief plays agree with their count") {
            HistoryWords.totals(ListeningTotals(14, (7.hours + 55.minutes).inWholeMilliseconds)) shouldBe "14 sittings · 7h 55m"
            HistoryWords.totals(ListeningTotals(1, 5.minutes.inWholeMilliseconds)) shouldBe "1 sitting · 5m"
            HistoryWords.briefPlays(1) shouldBe "1 brief play"
            HistoryWords.briefPlays(3) shouldBe "3 brief plays"
        }

        test("today and yesterday are named, other days are dated, and another year says so") {
            clock.day(TODAY) shouldBe "Today"
            clock.day("2026-12-17") shouldBe "Yesterday"
            clock.day("2026-12-15") shouldBe "Tuesday, December 15"
            clock.day("2025-12-30") shouldBe "Tuesday, December 30, 2025"
            clock.month("2026-11-28") shouldBe "November 2026"
        }

        test("beside other facts a day of the last week is its weekday, and an older one its date") {
            clock.shortDay("2026-12-15") shouldBe "Tuesday"
            clock.shortDay("2026-12-12") shouldBe "Saturday"
            clock.shortDay("2026-12-11") shouldBe "December 11"
            clock.shortDay("2025-12-11") shouldBe "December 11, 2025"
        }

        test("a range says AM or PM once when both ends share it") {
            clock.range(at("2026-12-15", "21:41"), at("2026-12-15", "22:38")) shouldBe "9:41–10:38 PM"
            clock.range(at("2026-12-15", "11:40"), at("2026-12-15", "12:25")) shouldBe "11:40 AM–12:25 PM"
            clock.range(at("2026-12-15", "20:12"), null) shouldBe "8:12 PM"
            clock.range(at("2026-12-15", "20:12"), at("2026-12-15", "20:12") + 40_000) shouldBe "8:12 PM"
        }

        test("times are told in the zone the days are counted in") {
            HistoryClock(TODAY, "Asia/Tokyo").time(at("2026-12-15", "21:41")) shouldBe "6:41 AM"
            HistoryClock(TODAY, "America/New_York").time(at("2026-12-15", "21:41")) shouldBe "4:41 PM"
        }

        test("a place is its chapter and position, or its position in a book without chapters") {
            HistoryWords.place(place(12, "4:02")) shouldBe "Ch\u00A012 · 4:02"
            HistoryWords.place(place(null, "2:14:05")) shouldBe "2:14:05"
            HistoryWords.playingFrom(place(13, "0:00")) shouldBe "Playing from Ch\u00A013 · 0:00"
        }

        test("a place in a chapter shown as its part's header goes by the part's name") {
            val part = HistoryPlace("orbit", null, "Part One: The Harbour", inChapterMs = 246_000, bookMs = 956_000)
            HistoryWords.place(part) shouldBe "Part One: The Harbour · 4:06"
            SpokenHistory.playFrom(part) shouldBe "Play from Part One: The Harbour, 4 minutes 6 seconds"
            SpokenHistory.playFrom(part.copy(inChapterMs = 0)) shouldBe "Play from the beginning of Part One: The Harbour"
        }

        test("a play button says its place in words") {
            SpokenHistory.playFrom(place(12, "4:02")) shouldBe "Play from chapter 12, 4 minutes 2 seconds"
            SpokenHistory.playFrom(place(13, "0:00")) shouldBe "Play from chapter 13, the beginning"
            SpokenHistory.playFrom(place(null, "1:00:01")) shouldBe "Play from 1 hour 1 second"
            SpokenHistory.playFrom(place(null, "0:00")) shouldBe "Play from the beginning"
        }

        test("a sitting says its speed, its devices and that it was imported, and nothing when there is nothing") {
            HistoryWords.circumstances(sitting("a")) shouldBe []
            HistoryWords.circumstances(EVENING) shouldBe ["1.5×", "on iPad"]
            HistoryWords.circumstances(sitting("a", devices = ["iPad", "iPhone"])) shouldBe ["on iPad, then iPhone"]
            HistoryWords.circumstances(sitting("a", isImported = true)) shouldBe ["Imported"]
            HistoryWords.source(sitting("a")) shouldBe null
            HistoryWords.source(EVENING) shouldBe "On iPad"
        }

        test("each point of a timeline says what happened and where") {
            val here = place(12, "31:02")
            HistoryWords.point(TimelinePoint.Started(here, null)) shouldBe "Started here"
            HistoryWords.point(TimelinePoint.Paused(here, null, 6.minutes.inWholeMilliseconds)) shouldBe "Paused 6 min"
            HistoryWords.point(TimelinePoint.Paused(here, null, 65.minutes.inWholeMilliseconds)) shouldBe "Paused 1h 5m"
            HistoryWords.point(TimelinePoint.Stopped(here, null)) shouldBe "Stopped here"
            val skip = TimelinePoint.Skipped(place(13, "0:00"), null, from = here)
            HistoryWords.point(skip) shouldBe "Skipped to Ch\u00A013 · 0:00"
            HistoryWords.pointPlace(skip) shouldBe "from Ch\u00A012 · 31:02"
        }

        test("a row's name carries what the row shows, in words") {
            SpokenHistory.openSitting(EVENING, "9:41–10:38 PM") shouldBe
                "The Long Orbit, 9:41–10:38 PM, 47 minutes listened. Open details"
            SpokenHistory.openBrief(brief("b"), "8:58 PM") shouldBe "The Long Orbit, 8:58 PM, 14 seconds. Open details"
            HistoryWords.title(HistoryBook.Removed("gone")) shouldBe "A book no longer in your library"
        }
    })
