import Foundation
import Shared

/// Everything the list draws: the days as light slots, whose sittings are read when a row first appears.
struct HistoryContent {
    let clock: HistoryClock
    let totals: ListenedTotals
    let months: [HistoryMonth]
    /// The day to open at, or nil for the top.
    let openDay: String?
    let days: ListenedDays

    init(from ready: ListeningHistoryUiStateReady) {
        let source = ready.days
        self.init(
            clock: HistoryClock(today: ready.today, timeZoneId: ready.timeZone),
            totals: ListenedTotals(from: ready.totals),
            dates: source.map { $0.date },
            openDay: ready.openDay,
            days: ListenedDays { ListenedDay(from: source[$0]) }
        )
    }

    init(clock: HistoryClock, totals: ListenedTotals, dates: [String], openDay: String?, days: ListenedDays) {
        self.clock = clock
        self.totals = totals
        self.months = HistoryMonth.months(of: dates, today: clock.today)
        self.openDay = openDay
        self.days = days
    }
}

/// The days' sittings, each day read from the shared history once, when it is first drawn.
///
/// Years of listening are thousands of sittings, and the shared state arrives whole each time one opens or closes.
/// Reading them all across the bridge then would hold up the main thread; only the days on screen are read.
final class ListenedDays {
    private let read: (Int) -> ListenedDay
    private var drawn: [Int: ListenedDay] = [:]

    init(read: @escaping (Int) -> ListenedDay) {
        self.read = read
    }

    subscript(index: Int) -> ListenedDay {
        if let day = drawn[index] { return day }
        let day = read(index)
        drawn[index] = day
        return day
    }
}

/// A run of days in one calendar month.
struct HistoryMonth: Identifiable, Equatable {
    /// "2026-11".
    let id: String
    /// Whether it stands under its name; the current month needs none.
    let isHeaded: Bool
    var rows: [HistoryListRow]

    /// `dates` (newest first) by month.
    static func months(of dates: [String], today: String) -> [HistoryMonth] {
        let current = today.prefix(7)
        return dates.enumerated().reduce(into: []) { months, day in
            let month = String(day.element.prefix(7))
            if months.last?.id != month {
                months.append(HistoryMonth(id: month, isHeaded: month != current, rows: []))
            }
            let slot = HistoryDaySlot(date: day.element, index: day.offset)
            months[months.count - 1].rows += [.heading(slot), .card(slot)]
        }
    }
}

/// A day's place in the history.
struct HistoryDaySlot: Hashable {
    let date: String
    let index: Int
}

/// A day is two rows, so the list can scroll to its heading before the day has ever been drawn: a lazy stack finds
/// only its own rows by id, not views inside them.
enum HistoryListRow: Identifiable, Hashable {
    case heading(HistoryDaySlot)
    case card(HistoryDaySlot)

    var id: String {
        switch self {
        case .heading(let slot): Self.headingID(slot.date)
        case .card(let slot): "card-\(slot.date)"
        }
    }

    static func headingID(_ date: String) -> String { "day-\(date)" }
}
