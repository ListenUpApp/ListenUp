import Foundation
import Testing
@testable import ListenUp

/// Bedtime's minutes after midnight, to and from the `Date` a time picker and a clock label need.
@Suite("A minute of the day")
struct MinuteOfDayTests {
    static let utc = TimeZone(identifier: "UTC")!
    /// 11:18 PM UTC on 2026-10-23.
    static let day = Date(timeIntervalSince1970: 1_792_797_499)

    static var calendar: Calendar {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = utc
        return calendar
    }

    /// The system's own spaces (a narrow no-break space before "PM") read as plain ones.
    static func plain(_ text: String) -> String {
        text.replacingOccurrences(of: "\u{202F}", with: " ").replacingOccurrences(of: "\u{00A0}", with: " ")
    }

    @Test("a minute survives the trip through a picker's date", arguments: [0, 7 * 60, 22 * 60 + 30, 1_439])
    func roundTrip(minute: Int) {
        let date = MinuteOfDay.date(minute, on: Self.day, calendar: Self.calendar)
        #expect(MinuteOfDay.minute(of: date, calendar: Self.calendar) == minute)
    }

    @Test("the label follows the reader's clock: 12-hour in the US, 24-hour in Germany")
    func labelFollowsTheLocale() {
        let label = { (locale: String) in
            Self.plain(MinuteOfDay.label(1_320, now: Self.day, locale: Locale(identifier: locale), timeZone: Self.utc))
        }
        #expect(label("en_US") == "10:00 PM")
        #expect(label("de_DE") == "22:00")
    }
}
