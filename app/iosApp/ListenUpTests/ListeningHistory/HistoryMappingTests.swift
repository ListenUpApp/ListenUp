import Foundation
import Shared
import Testing
@testable import ListenUp

/// The shared history as Swift values.
@Suite("History mapping")
struct HistoryMappingTests {
    @Test func aSittingKeepsEverything() {
        let sitting = Sitting(from: HistoryFixture.sitting())
        #expect(sitting.id == "s1")
        #expect(sitting.book.library?.title == "The Long Orbit")
        #expect(sitting.book.library?.author == "Mara Voss")
        #expect(sitting.book.library?.coverHash == "h1")
        #expect(sitting.startedAtMs == HistoryFixture.ms(day: 22, 21, 41))
        #expect(sitting.endedAtMs == HistoryFixture.ms(day: 22, 22, 38))
        #expect(sitting.listenedMs == 2_820_000)
        #expect(sitting.from.chapterNumber == 12)
        #expect(sitting.to.inChapterMs == 31_000)
        #expect(sitting.speed == 1.5)
        #expect(sitting.devices == ["iPad"])
        #expect(!sitting.isImported)
    }

    @Test func onlyABookInTheLibraryAndReleasedCanPlay() {
        #expect(SittingBook(from: HistoryFixture.book()).canPlay)
        #expect(!SittingBook(from: HistoryFixture.book(isHeld: true)).canPlay)
        let removed = SittingBook(from: HistoryBookRemoved(bookId: "gone"))
        #expect(!removed.canPlay)
        #expect(removed.library == nil)
        #expect(removed.bookId == "gone")
    }

    /// A place goes back to the shared ViewModel exactly as it came, with or without a chapter.
    @Test func aPlaceSurvivesTheRoundTrip() {
        for chapter in [Int32(12), nil] {
            let spot = HistorySpot(from: HistoryFixture.place(chapter, 242_000))
            #expect(HistorySpot(from: spot.place) == spot)
            #expect(spot.chapterNumber == chapter.map { Int($0) })
        }
    }

    @Test func theTimelineKeepsItsOrderAndKinds() {
        let detail = SittingDetail(from: HistoryFixture.detail())
        #expect(detail.moments.map(\.id) == [0, 1, 2, 3])
        #expect(detail.moments.map(\.kind) == [
            .started,
            .paused(lengthMs: 360_000),
            .skipped(from: HistorySpot(from: HistoryFixture.place(12, 2_132_000))),
            .stopped
        ])
        #expect(detail.moments.last?.atMs == nil)
        #expect(detail.moments[2].spot.chapterNumber == 13)
    }

    /// The current month needs no name; the ones before it do.
    @Test func daysAreGroupedByMonth() {
        let months = HistoryMonth.months(
            of: ["2026-12-22", "2026-12-01", "2026-11-30", "2025-11-30"], today: HistoryFixture.today
        )
        #expect(months.map(\.id) == ["2026-12", "2026-11", "2025-11"])
        #expect(months.map(\.isHeaded) == [false, true, true])
        #expect(months[0].rows.map(\.id) == ["day-2026-12-22", "card-2026-12-22", "day-2026-12-01", "card-2026-12-01"])
        #expect(months[2].rows.first == .heading(HistoryDaySlot(date: "2025-11-30", index: 3)))
    }

    /// A day's sittings are read when the day is drawn, and once.
    @Test func aDayIsReadOnceAndOnlyWhenAskedFor() {
        var reads: [Int] = []
        let days = ListenedDays { index in
            reads.append(index)
            return ListenedDay(date: "\(index)", listenedMs: 0, sittings: [], brief: [])
        }
        #expect(reads.isEmpty)
        #expect(days[4].date == "4")
        #expect(days[4].date == "4")
        #expect(reads == [4])
    }

    @Test func aReadyStateBecomesTheListsContent() {
        let content = HistoryContent(from: HistoryFixture.ready(openDay: "2026-11-03"))
        #expect(content.totals == ListenedTotals(sittings: 14, listenedMs: 28_500_000))
        #expect(content.openDay == "2026-11-03")
        #expect(content.clock.today == HistoryFixture.today)
        #expect(content.days[0].sittings.map(\.id) == ["s1"])
        #expect(content.days[0].brief.map(\.id) == ["b1"])
        #expect(content.days[1].anySitting?.book == .removed(bookId: "gone"))
    }
}
