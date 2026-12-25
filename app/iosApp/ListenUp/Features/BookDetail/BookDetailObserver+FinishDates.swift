import Foundation
import Shared

/// The finish-date arithmetic behind `markFinished` — pure, calendar-injected, and split out of
/// `BookDetailObserver.swift` (the `PlayerCoordinator+Chapters` precedent) to keep that file inside
/// the 550-line cap.
extension BookDetailObserver {
    /// Pure: the days the sheet opens on — the recorded start day (today if unknown), and today —
    /// as start-of-day `Date`s in [calendar]. Mirrors `FinishDates.initial` in sharedLogic.
    static func finishDaysOpened(
        startedAtMs: Int64?,
        now: Int64,
        calendar: Calendar
    ) -> (started: Date, finished: Date) {
        (
            started: calendar.startOfDay(for: date(ms: startedAtMs ?? now)),
            finished: calendar.startOfDay(for: date(ms: now))
        )
    }

    /// Pure: why these days can't be saved, or nil — the shared `FinishDatesProblem`, by the rule of
    /// `FinishDates.problem` (whose `LocalDate`s don't cross Swift Export usefully).
    static func finishDatesProblem(
        started: Date,
        finished: Date,
        now: Int64,
        calendar: Calendar
    ) -> FinishDatesProblem? {
        let today = calendar.startOfDay(for: date(ms: now))
        let startDay = calendar.startOfDay(for: started)
        let finishDay = calendar.startOfDay(for: finished)
        if startDay > today || finishDay > today { return .InTheFuture }
        if finishDay < startDay { return .FinishedBeforeStarted }
        return nil
    }

    /// Pure: the epoch milliseconds for the chosen days. An unchanged start day is nil — only a
    /// picked one is sent; a changed day is the start of that day in [calendar]; an unchanged finish
    /// is now; the finish never precedes the start (picked, or the instant the sheet opened with). No start day at
    /// all, on a server that can't keep one, holds nothing back.
    /// Mirrors `FinishDates.toTimestamps`.
    static func markCompleteTimestamps(
        started: Date?,
        finished: Date,
        startedAtMs: Int64?,
        now: Int64,
        calendar: Calendar
    ) -> (start: Int64?, finish: Int64) {
        let finish = calendar.isDate(finished, inSameDayAs: date(ms: now))
            ? now
            : ms(calendar.startOfDay(for: finished))
        guard let started else { return (start: nil, finish: finish) }
        let openedStart = startedAtMs ?? now
        let pickedStart = calendar.isDate(started, inSameDayAs: date(ms: openedStart))
            ? nil
            : ms(calendar.startOfDay(for: started))
        return (start: pickedStart, finish: max(finish, pickedStart ?? openedStart))
    }

    private static func date(ms: Int64) -> Date { Date(timeIntervalSince1970: Double(ms) / 1000) }
    private static func ms(_ date: Date) -> Int64 { Int64((date.timeIntervalSince1970 * 1000).rounded()) }
}

/// The two days of the Mark as Finished sheet, for a server that may not keep both.
struct FinishDays {
    let startedAtMs: Int64?
    let now: Int64
    let calendar: Calendar
    var pickedStart: Date
    var pickedFinish: Date

    init(startedAtMs: Int64?, now: Int64, calendar: Calendar) {
        self.startedAtMs = startedAtMs
        self.now = now
        self.calendar = calendar
        let opened = BookDetailObserver.finishDaysOpened(startedAtMs: startedAtMs, now: now, calendar: calendar)
        pickedStart = opened.started
        pickedFinish = opened.finished
    }

    var today: Date { Date(timeIntervalSince1970: Double(now) / 1000) }

    /// The start day that will stand: the one picked, or where the server can't keep a pick, the one it has. Nil when
    /// it has none.
    func started(_ availability: OptionAvailability) -> Date? {
        if availability.isAvailable { return pickedStart }
        return startedAtMs == nil ? nil : opened.started
    }

    /// The finish day that will stand: the one picked, or where the server can't keep a pick, today.
    func finished(_ availability: OptionAvailability) -> Date {
        availability.isAvailable ? pickedFinish : opened.finished
    }

    /// Why the days that will stand can't be saved, or nil when they can. A start day that isn't there can't be wrong.
    func problem(start: OptionAvailability, finish: OptionAvailability) -> FinishDatesProblem? {
        let finished = self.finished(finish)
        return BookDetailObserver.finishDatesProblem(
            started: started(start) ?? finished, finished: finished, now: now, calendar: calendar
        )
    }

    private var opened: (started: Date, finished: Date) {
        BookDetailObserver.finishDaysOpened(startedAtMs: startedAtMs, now: now, calendar: calendar)
    }
}
