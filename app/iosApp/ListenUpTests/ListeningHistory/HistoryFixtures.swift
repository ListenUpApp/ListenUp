import Foundation
import Shared
@testable import ListenUp

/// Days of listening as the shared ViewModel sends them. Moments are in UTC, and "today" is Tuesday 22 December 2026.
enum HistoryFixture {
    static let today = "2026-12-22"

    static func ms(_ year: Int = 2026, _ month: Int = 12, day: Int, _ hour: Int, _ minute: Int) -> Int64 {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        let parts = DateComponents(year: year, month: month, day: day, hour: hour, minute: minute)
        return Int64((calendar.date(from: parts)?.timeIntervalSince1970 ?? 0) * 1_000)
    }

    // MARK: - Shared types

    static func place(
        _ chapter: Int32?, _ inChapterMs: Int64, title: String? = nil, bookId: String = "orbit"
    ) -> HistoryPlace {
        HistoryPlace(
            bookId: bookId,
            chapterNumber: chapter,
            chapterTitle: title,
            inChapterMs: inChapterMs,
            bookMs: Int64(chapter ?? 0) * 3_600_000 + inChapterMs
        )
    }

    static func book(
        _ id: String = "orbit", title: String = "The Long Orbit", isHeld: Bool = false
    ) -> HistoryBookInLibrary {
        HistoryBookInLibrary(
            bookId: id, title: title, authorName: "Mara Voss", coverPath: nil, coverHash: "h1", isHeld: isHeld
        )
    }

    /// 9:41–10:38 PM on 22 December, 47 minutes of it heard at 1.5× on an iPad.
    static func sitting(
        key: String = "s1",
        book: any HistoryBook = HistoryFixture.book(),
        startedAtMs: Int64 = HistoryFixture.ms(day: 22, 21, 41),
        endedAtMs: Int64? = HistoryFixture.ms(day: 22, 22, 38),
        listenedMs: Int64 = 47 * 60_000,
        speed: Float? = 1.5,
        devices: [String] = ["iPad"],
        isImported: Bool = false
    ) -> HistorySitting {
        HistorySitting(
            key: key,
            book: book,
            startedAtMs: startedAtMs,
            endedAtMs: endedAtMs,
            listenedMs: listenedMs,
            from: place(12, 242_000),
            to: place(14, 31_000),
            speed: speed,
            devices: devices,
            isImported: isImported
        )
    }

    static func detail(of sitting: HistorySitting = HistoryFixture.sitting()) -> HistoryDetail {
        HistoryDetail(sitting: sitting, timeline: [
            TimelinePointStarted(place: place(12, 242_000), atMs: ms(day: 22, 21, 41)),
            TimelinePointPaused(place: place(12, 1_800_000), atMs: ms(day: 22, 22, 7), lengthMs: 6 * 60_000),
            TimelinePointSkipped(place: place(13, 0), atMs: ms(day: 22, 22, 18), from: place(12, 2_132_000)),
            TimelinePointStopped(place: place(14, 31_000), atMs: nil)
        ])
    }

    static func day(_ date: String, sittings: [HistorySitting], brief: [HistorySitting] = []) -> HistoryDay {
        HistoryDay(
            date: date,
            listenedMs: (sittings + brief).reduce(0) { $0 + $1.listenedMs },
            sittings: sittings,
            brief: brief
        )
    }

    /// Today with a sitting and a brief play, a removed book in November.
    static var days: [HistoryDay] {
        let brief = sitting(
            key: "b1", book: book("signal", title: "Winter Signal"), startedAtMs: ms(day: 22, 20, 58),
            endedAtMs: ms(day: 22, 20, 58), listenedMs: 14_000, speed: nil, devices: []
        )
        let gone = sitting(
            key: "g1", book: HistoryBookRemoved(bookId: "gone"), startedAtMs: ms(2026, 11, day: 3, 8, 5),
            endedAtMs: ms(2026, 11, day: 3, 8, 44), listenedMs: 39 * 60_000, speed: nil, devices: []
        )
        return [day(today, sittings: [sitting()], brief: [brief]), day("2026-11-03", sittings: [gone])]
    }

    static func ready(
        days: [HistoryDay] = HistoryFixture.days,
        openDay: String? = nil,
        opened: HistoryDetail? = nil,
        timeZone: String = "UTC"
    ) -> ListeningHistoryUiStateReady {
        ListeningHistoryUiStateReady(
            today: today,
            timeZone: timeZone,
            days: days,
            totals: ListeningTotals(sittings: 14, listenedMs: 28_500_000),
            openDay: openDay,
            opened: opened
        )
    }

    // MARK: - Words

    static func clock(_ locale: String = "en_US", timeZone: String = "UTC") -> HistoryClock {
        HistoryClock(today: today, timeZoneId: timeZone, locale: Locale(identifier: locale))
    }

    /// A time with ordinary spaces: Foundation puts a narrow no-break one before AM and PM.
    static func plain(_ text: String) -> String {
        text.replacingOccurrences(of: "\u{202F}", with: " ").replacingOccurrences(of: "\u{00A0}", with: " ")
    }
}

/// Records what the history asks of its shared ViewModel, and builds an observer that asks it.
final class RecordedHistoryCommands {
    struct Play: Equatable {
        let spot: HistorySpot
        let asksFirst: Bool
    }

    private(set) var opened: [String] = []
    private(set) var closeCount = 0
    private(set) var retryCount = 0
    private(set) var plays: [Play] = []

    func observer(bookId: String? = nil) -> ListeningHistoryObserver {
        ListeningHistoryObserver(bookId: bookId, commands: HistoryCommands(
            open: { self.opened.append($0) },
            close: { self.closeCount += 1 },
            retry: { self.retryCount += 1 },
            play: { self.plays.append(Play(spot: $0, asksFirst: $1)) }
        ))
    }
}
