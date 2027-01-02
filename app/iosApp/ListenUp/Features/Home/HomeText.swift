import Foundation

/// What a Home card says.
enum HomeCardText {
    static func timeLeft(remainingMs: Int64) -> String { DurationFormatting.timeLeft(ms: remainingMs) }

    /// "Babel, by R. F. Kuang, 11 percent listened, 18 hr, 40 min left"; wide cards add who reads it. The time left is
    /// one wording whatever its length (no "Almost done").
    /// A story says the book it is `from` in the author's place.
    /// A card that needs a connection it does not have ends "not downloaded, needs a connection" instead.
    static func label(
        title: String,
        author: String,
        from: String? = nil,
        narratorLine: String?,
        percent: Int,
        remainingMs: Int64,
        needsConnection: Bool = false
    ) -> String {
        [
            title,
            from ?? (author.isEmpty ? nil : String(localized: .homeCardByAuthor(author))),
            narratorLine,
            String(format: String(localized: "library.card_progress_a11y"), percent),
            needsConnection ? String(localized: "home.needs_connection_a11y") : timeLeft(remainingMs: remainingMs)
        ]
        .compactMap { $0 }
        .joined(separator: ", ")
    }

    /// The card's last line: the time left, or "Needs a connection" when it cannot play here.
    static func caption(remainingMs: Int64, needsConnection: Bool) -> String {
        needsConnection ? String(localized: "home.needs_connection") : timeLeft(remainingMs: remainingMs)
    }
}

/// What an Up Next card, and a card offering the next book, say.
enum UpNextText {
    /// "Up Next · 8 of 12"
    static func place(number: Int, total: Int) -> String {
        String(format: String(localized: "home.up_next_place_ios"), Int32(number), Int32(total))
    }

    /// "Up next in Ultimate Read Order: The Alloy of Law, book 8 of 12", with ", not downloaded, needs a connection"
    /// at the end when it can't play here. A part says which book it is from after its name, and one left halfway how
    /// far it was heard: "…, 45 percent listened, 1 hr, 39 min left".
    static func label(_ item: UpNextItem) -> String {
        let name = [item.title, item.from].compactMap(\.self).joined(separator: ", ")
        let card = String(
            format: String(localized: "home.up_next_a11y"),
            item.orderName, name, Int32(item.number), Int32(item.total)
        )
        return [
            card,
            item.heard.map { String(format: String(localized: "library.card_progress_a11y"), $0.percent) },
            item.needsConnection
                ? String(localized: "home.needs_connection_a11y")
                : item.heard.map { HomeCardText.timeLeft(remainingMs: $0.remainingMs) }
        ]
        .compactMap(\.self)
        .joined(separator: ", ")
    }

    /// "Next in Ultimate Read Order", or "Next in the Series" for a book from no order.
    static func nextInSeries(_ next: NextBookItem) -> String {
        next.orderName.map(nextInOrder) ?? String(localized: "home.next_in_series_ios")
    }

    /// The same with nothing in progress, where the series isn't on screen: "Next in a series you're reading".
    static func nextInASeries(_ next: NextBookItem) -> String {
        next.orderName.map(nextInOrder) ?? String(localized: "home.next_in_a_series")
    }

    private static func nextInOrder(_ name: String) -> String { String(localized: .homeNextInOrderIos(name)) }
}

/// What the just-finished card says.
enum FinishedCardText {
    /// "Finished Today", "Finished Yesterday", "Finished 3 Days Ago" — title case throughout, as Home's "Up Next"
    /// eyebrow is — by calendar day in [calendar]'s time zone.
    static func eyebrow(finishedAt: Date, now: Date, calendar: Calendar = .current) -> String {
        let days = calendar.dateComponents(
            [.day],
            from: calendar.startOfDay(for: finishedAt),
            to: calendar.startOfDay(for: now)
        ).day ?? 0
        switch max(0, days) {
        case 0: return String(localized: "home.finished_today_ios")
        case 1: return String(localized: "home.finished_yesterday_ios")
        default: return String(format: String(localized: "home.finished_days_ago_ios"), days)
        }
    }

    /// "45 hr, 30 min · Sep 6 – Oct 10", "14 min · Oct 10" within a day, or the length alone when the start is unknown.
    static func meta(
        durationMs: Int64,
        startedAt: Date?,
        finishedAt: Date,
        locale: Locale = .current,
        calendar: Calendar = .current
    ) -> String {
        let length = DurationFormatting.abbreviated(ms: durationMs)
        guard let startedAt else { return length }
        var style = Date.FormatStyle.dateTime.month(.abbreviated).day()
        style.locale = locale
        style.calendar = calendar
        style.timeZone = calendar.timeZone
        let started = startedAt.formatted(style), finished = finishedAt.formatted(style)
        let days = started == finished ? finished : String(localized: .homeDateRange(started, finished))
        return String(localized: .homeFinishedLineNoRange(length, days))
    }

    /// "Maya, Tom and 3 more finished it too", or nil when nobody is named.
    static func alsoFinished(names: [String], more: Int) -> String? {
        let named = names.filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }
        switch (named.count, more) {
        case (0, _): return nil
        case (1, 0): return String(localized: .homeAlsoFinishedOne(named[0]))
        case (1, _): return String(format: String(localized: "home.also_finished_one_more"), named[0], more)
        case (_, 0): return String(localized: .homeAlsoFinishedTwo(named[0], named[1]))
        default: return String(format: String(localized: "home.also_finished_two_more"), named[0], named[1], more)
        }
    }
}

/// What Nothing in Progress says.
enum QuietSlotText {
    /// "Stormlight Archive, Book 2 · 48 hr, 15 min", or "Stormlight Archive · 48 hr, 15 min" without a number.
    static func seriesLine(series: String, sequence: String?, durationMs: Int64) -> String {
        let length = DurationFormatting.abbreviated(ms: durationMs)
        guard let sequence else { return String(localized: .homeSeriesLength(series, length)) }
        return String(localized: .homeSeriesBookLength(series, sequence, length))
    }
}

/// What the first-sync strip says.
enum FirstSyncText {
    /// "Building your library", with " · 412 of 1,280 books" while a scan knows both numbers.
    static func title(count: ArrivalCount?) -> String {
        let building = String(localized: "library_setup.building_title")
        guard let count else { return building }
        let books = String(localized: .homeArrivingCount(count.done.formatted(), count.total.formatted()))
        return String(localized: .homeArrivingTitle(building, books))
    }
}

/// What the stats card says.
enum HomeStatsText {
    static func streakChip(days: Int) -> String { String(format: String(localized: "home.streak_chip"), days) }

    static func bestStreak(days: Int) -> String {
        days == 1
            ? String(localized: "home.best_streak_one_day")
            : String(format: String(localized: "home.best_streak_days"), days)
    }
}

/// "6 books · 74 hr".
enum HomeShelfText {
    static func meta(bookCount: Int, totalSeconds: Int) -> String {
        let length = totalSeconds > 0
            ? Duration.seconds(totalSeconds).formatted(
                .units(allowed: [.hours, .minutes], width: .abbreviated, maximumUnitCount: 1)
            )
            : nil
        switch (bookCount, length) {
        case (1, let length?): return String(localized: .homeShelfOneBookDuration(length))
        case (1, nil): return String(localized: "home.shelf_one_book")
        case (_, let length?):
            return String(format: String(localized: "home.shelf_books_count_duration"), bookCount, length)
        case (_, nil): return String(format: String(localized: "home.shelf_books_count"), bookCount)
        }
    }
}
