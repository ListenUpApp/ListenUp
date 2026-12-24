import Foundation

/// How the history names days and times, in the reader's own locale.
///
/// Times are written in the zone the days are counted in, so a time never contradicts the day it stands under. The
/// device's locale carries its 12- or 24-hour setting.
struct HistoryClock {
    /// The listener's date now, ISO-8601: what "Today" and "Yesterday" are told by.
    let today: String
    let timeZone: TimeZone
    let locale: Locale

    init(today: String, timeZoneId: String, locale: Locale = .autoupdatingCurrent) {
        self.today = today
        timeZone = TimeZone(identifier: timeZoneId) ?? TimeZone(abbreviation: timeZoneId) ?? .autoupdatingCurrent
        self.locale = locale
    }

    // MARK: - Days

    /// A day card's heading: "Today", "Yesterday", "Tuesday, December 15", with its year when that is not this one.
    func day(_ date: String) -> String {
        if let relative = relative(date) { return relative }
        let style = calendarStyle.weekday(.wide).day().month(.wide)
        return written(date, isThisYear(date) ? style : style.year())
    }

    /// The same day beside other facts: its weekday alone in the last week, "December 10" before that.
    func shortDay(_ date: String) -> String {
        if let relative = relative(date) { return relative }
        if let days = daysAgo(date), (0..<7).contains(days) {
            return written(date, calendarStyle.weekday(.wide))
        }
        let style = calendarStyle.day().month(.wide)
        return written(date, isThisYear(date) ? style : style.year())
    }

    /// "November 2026", for the month holding `date`.
    func month(_ date: String) -> String {
        written(date, calendarStyle.month(.wide).year())
    }

    /// The day a moment falls on, ISO-8601.
    func date(ofMs epochMs: Int64) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        let parts = calendar.dateComponents([.year, .month, .day], from: Self.instant(epochMs))
        return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
    }

    // MARK: - Times

    /// "9:41 PM" or "21:41".
    func time(_ epochMs: Int64) -> String {
        var style = Date.FormatStyle(date: .omitted, time: .shortened)
        style.locale = locale
        style.timeZone = timeZone
        return Self.instant(epochMs).formatted(style)
    }

    /// "9:41–10:38 PM", "11:40 AM–12:25 PM", or "8:12 PM" alone when nobody recorded the end. The start leaves out an
    /// AM or PM it shares with the end.
    func range(_ startMs: Int64, _ endMs: Int64?) -> String {
        let start = time(startMs)
        guard let endMs else { return start }
        let end = time(endMs)
        if start == end { return start }
        let half = Self.dayHalf(end)
        let sharesHalf = !half.isEmpty && half == Self.dayHalf(start)
        return String(localized: .historyTimeRange(sharesHalf ? String(start.dropLast(half.count)) : start, end))
    }

    /// What follows the digits, with the space before it (" PM"); empty in a locale that writes nothing there.
    private static func dayHalf(_ time: String) -> String {
        guard let lastDigit = time.lastIndex(where: { $0.isNumber }) else { return "" }
        return String(time[time.index(after: lastDigit)...])
    }

    private static func instant(_ epochMs: Int64) -> Date {
        Date(timeIntervalSince1970: Double(epochMs) / 1_000)
    }

    // MARK: - Calendar dates

    /// A date names a day, not a moment: it is read and written in UTC, so no zone can move it to its neighbour.
    private static let dateCalendar: Calendar = {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = .gmt
        return calendar
    }()

    private var calendarStyle: Date.FormatStyle {
        Date.FormatStyle(locale: locale, calendar: Self.dateCalendar, timeZone: .gmt)
    }

    private func written(_ date: String, _ style: Date.FormatStyle) -> String {
        Self.parse(date)?.formatted(style) ?? date
    }

    private static func parse(_ date: String) -> Date? {
        let parts = date.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3 else { return nil }
        return dateCalendar.date(from: DateComponents(year: parts[0], month: parts[1], day: parts[2]))
    }

    private func relative(_ date: String) -> String? {
        switch daysAgo(date) {
        case 0: String(localized: "home.today")
        case 1: String(localized: "history.yesterday")
        default: nil
        }
    }

    private func daysAgo(_ date: String) -> Int? {
        guard let from = Self.parse(date), let now = Self.parse(today) else { return nil }
        return Self.dateCalendar.dateComponents([.day], from: from, to: now).day
    }

    private func isThisYear(_ date: String) -> Bool { date.prefix(4) == today.prefix(4) }
}
