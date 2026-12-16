import Foundation

/// A time of day held as minutes after midnight (0...1439), the shape bedtime stores, and the `Date` a time picker or
/// a clock label needs for it.
enum MinuteOfDay {
    /// [minute] on [day]'s date in [calendar], so a picker opens at it. A time the clocks skip that night (a
    /// spring-forward gap) falls back to the same distance from midnight.
    static func date(_ minute: Int, on day: Date = .now, calendar: Calendar = .autoupdatingCurrent) -> Date {
        let hour = minute / 60
        let minuteOfHour = minute % 60
        return calendar.date(bySettingHour: hour, minute: minuteOfHour, second: 0, of: day)
            ?? calendar.startOfDay(for: day).addingTimeInterval(TimeInterval(minute * 60))
    }

    /// The minute of the day [date] falls on in [calendar], as a picker's pick is stored.
    static func minute(of date: Date, calendar: Calendar = .autoupdatingCurrent) -> Int {
        let parts = calendar.dateComponents([.hour, .minute], from: date)
        return (parts.hour ?? 0) * 60 + (parts.minute ?? 0)
    }

    /// "10:00 PM", or "22:00" where the reader's clock is 24-hour: the system's short time, as every other clock
    /// time in the app reads.
    static func label(
        _ minute: Int,
        now: Date = .now,
        locale: Locale = .autoupdatingCurrent,
        timeZone: TimeZone = .autoupdatingCurrent
    ) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = timeZone
        var style = Date.FormatStyle(date: .omitted, time: .shortened)
        style.locale = locale
        style.timeZone = timeZone
        return date(minute, on: now, calendar: calendar).formatted(style)
    }
}
