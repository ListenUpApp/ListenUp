import Foundation
import Testing
@testable import ListenUp

/// How the history writes days and times: in the zone its days are counted in, and the reader's locale.
@Suite("History clock")
struct HistoryClockTests {
    private typealias Fixture = HistoryFixture

    @Test func theLastTwoDaysAreNamedAndTheRestAreWritten() {
        let clock = Fixture.clock()
        #expect(clock.day("2026-12-22") == "Today")
        #expect(clock.day("2026-12-21") == "Yesterday")
        #expect(clock.day("2026-12-15") == "Tuesday, December 15")
        #expect(clock.day("2025-12-15") == "Monday, December 15, 2025")
        #expect(clock.month("2026-11-01") == "November 2026")
    }

    @Test func besideOtherFactsADayIsShort() {
        let clock = Fixture.clock()
        #expect(clock.shortDay("2026-12-21") == "Yesterday")
        #expect(clock.shortDay("2026-12-16") == "Wednesday")
        #expect(clock.shortDay("2026-12-15") == "December 15")
        #expect(clock.shortDay("2025-12-10") == "December 10, 2025")
    }

    @Test func aRangeWritesASharedHalfOfTheDayOnce() {
        let clock = Fixture.clock()
        let evening = clock.range(Fixture.ms(day: 22, 21, 41), Fixture.ms(day: 22, 22, 38))
        #expect(Fixture.plain(evening) == "9:41–10:38 PM")
        let acrossNoon = clock.range(Fixture.ms(day: 22, 11, 40), Fixture.ms(day: 22, 12, 25))
        #expect(Fixture.plain(acrossNoon) == "11:40 AM–12:25 PM")
    }

    @Test func aRangeWithoutAnEndIsOneTime() {
        let clock = Fixture.clock()
        let start = Fixture.ms(day: 22, 20, 12)
        #expect(Fixture.plain(clock.range(start, nil)) == "8:12 PM")
        #expect(Fixture.plain(clock.range(start, start + 20_000)) == "8:12 PM")
    }

    /// The 24-hour clock comes with the locale, as the device's own setting does.
    @Test func aTwentyFourHourLocaleIsFollowed() {
        let clock = Fixture.clock("en_GB")
        #expect(clock.range(Fixture.ms(day: 22, 21, 41), Fixture.ms(day: 22, 22, 38)) == "21:41–22:38")
        let forced = Fixture.clock("en_US@hours=h23")
        #expect(forced.time(Fixture.ms(day: 22, 21, 41)) == "21:41")
    }

    /// 02:30 UTC on the 22nd is the evening of the 21st in New York: day and time agree with each other.
    @Test func daysAndTimesAreInTheListenersZone() {
        let clock = Fixture.clock(timeZone: "America/New_York")
        let moment = Fixture.ms(day: 22, 2, 30)
        #expect(clock.date(ofMs: moment) == "2026-12-21")
        #expect(Fixture.plain(clock.time(moment)) == "9:30 PM")
        #expect(Fixture.clock(timeZone: "Pacific/Auckland").date(ofMs: moment) == "2026-12-22")
    }
}

/// The history's words, drawn and spoken.
@Suite("History text")
struct HistoryTextTests {
    private typealias Fixture = HistoryFixture

    private func sitting(speed: Float?, devices: [String], isImported: Bool = false) -> Sitting {
        Sitting(from: Fixture.sitting(speed: speed, devices: devices, isImported: isImported))
    }

    @Test func lengthsDropThePartsThatAreZero() {
        #expect(HistoryText.length(14_000) == "14s")
        #expect(HistoryText.length(2_820_000) == "47m")
        #expect(HistoryText.length(7_200_000) == "2h")
        #expect(HistoryText.length(4_560_000) == "1h 16m")
        #expect(HistoryText.length(-5) == "0s")
    }

    @Test func totalsAndBriefPlaysCount() {
        #expect(HistoryText.totals(ListenedTotals(sittings: 14, listenedMs: 28_500_000)) == "14 sittings · 7h 55m")
        #expect(HistoryText.totals(ListenedTotals(sittings: 1, listenedMs: 60_000)) == "1 sitting · 1m")
        #expect(HistoryText.briefPlays(1) == "1 brief play")
        #expect(HistoryText.briefPlays(3) == "3 brief plays")
    }

    @Test func aPlaceNamesItsChapterWhenThereIsOne() {
        #expect(HistoryText.places(sitting(speed: nil, devices: [])) == "Ch\u{00A0}12 · 4:02 → Ch\u{00A0}14 · 0:31")
        #expect(HistoryText.place(HistorySpot(from: Fixture.place(nil, 8_045_000))) == "2:14:05")
        let spot = HistorySpot(from: Fixture.place(nil, 724_000, title: "Part One"))
        #expect(HistoryText.place(spot) == "Part One · 12:04")
    }

    @Test func circumstancesSayOnlyWhatIsWorthSaying() {
        #expect(HistoryText.circumstances(sitting(speed: nil, devices: [])).isEmpty)
        #expect(HistoryText.circumstances(sitting(speed: 1.5, devices: ["iPad"])) == ["1.5×", "on iPad"])
        #expect(HistoryText.circumstances(sitting(speed: nil, devices: ["iPhone", "iPad"])) == ["iPhone, then iPad"])
        #expect(HistoryText.circumstances(sitting(speed: nil, devices: [], isImported: true)) == ["Imported"])
        #expect(HistoryText.summary(sitting(speed: 1.5, devices: ["iPad"])) == "47m listened · 1.5× · on iPad")
    }

    @Test func theTimelineSaysWhatHappenedAndWhen() {
        let moments = SittingDetail(from: Fixture.detail()).moments
        let clock = Fixture.clock()
        #expect(moments.map(HistoryText.heading) == [
            "Started here", "Paused 6 min", "Skipped to Ch\u{00A0}13 · 0:00", "Stopped here"
        ])
        #expect(moments.map { Fixture.plain(HistoryText.supporting($0, clock: clock)) } == [
            "Ch 12 · 4:02 · 9:41 PM", "Ch 12 · 30:00 · 10:07 PM", "from Ch 12 · 35:32 · 10:18 PM", "Ch 14 · 0:31"
        ])
    }

    @Test func aLongPauseIsALength() {
        let spot = HistorySpot(from: Fixture.place(1, 0))
        let moment = SittingMoment(id: 0, kind: .paused(lengthMs: 3_900_000), spot: spot, atMs: nil)
        #expect(HistoryText.heading(moment) == "Paused 1h 5m")
    }

    @Test func figuresAreSpokenInWords() {
        #expect(SpokenHistory.length(1_000) == "1 second")
        #expect(SpokenHistory.length(60_000) == "1 minute")
        #expect(SpokenHistory.length(4_560_000) == "1 hour 16 minutes")
    }

    @Test func aPlayButtonNamesItsPlace() {
        func spoken(_ chapter: Int32?, _ inChapterMs: Int64) -> String {
            SpokenHistory.playFrom(HistorySpot(from: Fixture.place(chapter, inChapterMs)))
        }
        #expect(spoken(12, 242_000) == "Play from chapter 12, 4 minutes 2 seconds")
        #expect(spoken(12, 240_000) == "Play from chapter 12, 4 minutes")
        #expect(spoken(13, 0) == "Play from chapter 13, the beginning")
        #expect(spoken(nil, 3_605_000) == "Play from 1 hour 5 seconds")
        #expect(spoken(nil, 0) == "Play from the beginning")
    }

    /// A chapter shown as its part's heading has no number, so it goes by its name.
    @Test func aPlayButtonNamesAPartsOwnTrack() {
        func spoken(_ inChapterMs: Int64) -> String {
            SpokenHistory.playFrom(HistorySpot(from: Fixture.place(nil, inChapterMs, title: "Part One")))
        }
        #expect(spoken(242_000) == "Play from Part One, 4 minutes 2 seconds")
        #expect(spoken(0) == "Play from the beginning of Part One")
    }

    @Test func aRowSaysItsBookTimeAndLength() {
        let label = SpokenHistory.open(Sitting(from: Fixture.sitting()), clock: Fixture.clock())
        #expect(Fixture.plain(label) == "The Long Orbit, 9:41–10:38 PM, 47 minutes listened. Open details")
    }

    @Test func aWholePieceHoldsNoPlaceToBreak() {
        #expect(!HistoryText.unbroken("9:41–10:38 PM · 1.5×").contains(" "))
    }
}
