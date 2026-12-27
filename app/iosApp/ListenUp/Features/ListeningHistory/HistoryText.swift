import Foundation
import Shared

/// The history's words, as they are drawn.
enum HistoryText {
    /// "47m", "1h 16m", "2h", or "14s" under a minute.
    static func length(_ ms: Int64) -> String {
        let seconds = wholeSeconds(ms)
        guard seconds >= 60 else {
            return String(format: String(localized: "history.duration_seconds"), seconds)
        }
        let hours = seconds / 3_600
        let minutes = seconds % 3_600 / 60
        switch (hours, minutes) {
        case (0, _): return String(format: String(localized: "home.minutes"), minutes)
        case (_, 0): return String(format: String(localized: "history.duration_hours"), hours)
        default: return String(format: String(localized: "home.hours_minutes"), hours, minutes)
        }
    }

    /// "14 sittings · 7h 55m".
    static func totals(_ totals: ListenedTotals) -> String {
        let listened = length(totals.listenedMs)
        return totals.sittings == 1
            ? String(localized: .historyTotalsOne(listened))
            : String(format: String(localized: "history.totals"), totals.sittings, listened)
    }

    /// "3 brief plays".
    static func briefPlays(_ count: Int) -> String {
        count == 1
            ? String(localized: "history.brief_plays_one")
            : String(format: String(localized: "history.brief_plays"), count)
    }

    /// A book's title, or the line a removed one gets.
    static func title(_ book: SittingBook) -> String {
        book.library?.title ?? String(localized: "history.book_removed")
    }

    /// "Ch 12 · 4:02", "Part One · 4:02" in a chapter without a number, or "2:14:05" in a book without chapters there.
    static func place(_ spot: HistorySpot) -> String {
        let position = DurationFormatting.clock(ms: spot.inChapterMs)
        if let chapter = spot.chapterNumber {
            return String(format: String(localized: "history.place"), chapter, position)
        }
        guard let title = spot.chapterTitle else { return position }
        return String(format: String(localized: "history.place_named"), title, position)
    }

    /// "Ch 12 · 4:02 → Ch 14 · 0:31".
    static func places(_ sitting: Sitting) -> String {
        String(localized: .historyPlaceRange(place(sitting.from), place(sitting.to)))
    }

    /// What is worth saying of how a sitting was heard: "1.5×", "on iPad", "iPhone, then iPad", "Imported". Often
    /// nothing.
    static func circumstances(_ sitting: Sitting) -> [String] {
        [
            sitting.speed.map { PlaybackPresets.shared.speedLabel(speed: $0) },
            devices(sitting.devices),
            sitting.isImported ? String(localized: "history.imported") : nil
        ].compactMap { $0 }
    }

    /// "47m listened · 1.5× · on iPad": the detail's second line.
    static func summary(_ sitting: Sitting) -> String {
        ([String(localized: .historyListened(length(sitting.listenedMs)))] + circumstances(sitting))
            .joined(separator: separator)
    }

    private static func devices(_ names: [String]) -> String? {
        guard let first = names.first else { return nil }
        guard names.count > 1 else { return String(localized: .historyOnDevice(first)) }
        return names.dropFirst().reduce(first) { String(localized: .historyDevicesThen($0, $1)) }
    }

    // MARK: - The timeline

    /// "Started here", "Paused 6 min", "Skipped to Ch 13 · 0:00" or "Stopped here".
    static func heading(_ moment: SittingMoment) -> String {
        switch moment.kind {
        case .started: String(localized: "history.started_here")
        case .paused(let lengthMs): String(localized: .historyPaused(pause(lengthMs)))
        case .skipped: String(localized: .historySkippedTo(place(moment.spot)))
        case .stopped: String(localized: "history.stopped_here")
        }
    }

    /// Under the heading: the place, or where a skip left from, then the time when it is known.
    static func supporting(_ moment: SittingMoment, clock: HistoryClock) -> String {
        let whereabouts: String = if case .skipped(let from) = moment.kind {
            String(localized: .historySkippedFrom(place(from)))
        } else {
            place(moment.spot)
        }
        return [whereabouts, moment.atMs.map { clock.time($0) }].compactMap { $0 }.joined(separator: separator)
    }

    /// "6 min", or "1h 5m" for a pause that long.
    private static func pause(_ ms: Int64) -> String {
        let minutes = wholeSeconds(ms) / 60
        return minutes < 60 ? String(format: String(localized: "history.paused_minutes"), minutes) : length(ms)
    }

    // MARK: - Pieces

    static let separator = " · "

    /// `text` in one piece, so a line breaks between facts and never inside one ("9:41–" / "10:38 PM").
    static func unbroken(_ text: String) -> String {
        text.replacingOccurrences(of: " ", with: "\u{00A0}")
            .replacingOccurrences(of: "–", with: "\u{2060}–\u{2060}")
    }

    /// Never negative: a clock put back can end a stretch before it began.
    static func wholeSeconds(_ ms: Int64) -> Int { Int(max(0, ms) / 1_000) }
}

/// What VoiceOver says of the history where the screen draws figures or a symbol.
enum SpokenHistory {
    /// `HistoryText.length` in words: "1 hour 16 minutes", "14 seconds".
    static func length(_ ms: Int64) -> String {
        let seconds = HistoryText.wholeSeconds(ms)
        return seconds < 60 ? self.seconds(seconds) : joined([hours(seconds / 3_600), minutes(seconds % 3_600 / 60)])
    }

    /// "Play from chapter 12, 4 minutes 2 seconds": a timeline button, which draws only the play symbol.
    static func playFrom(_ spot: HistorySpot) -> String {
        let seconds = HistoryText.wholeSeconds(spot.inChapterMs)
        let position = joined([
            hours(seconds / 3_600),
            minutes(seconds % 3_600 / 60),
            seconds % 60 > 0 ? self.seconds(seconds % 60) : nil
        ])
        switch (spot.chapterNumber, seconds) {
        case (let chapter?, 0): return String(format: String(localized: "history.play_chapter_start_a11y"), chapter)
        case (let chapter?, _): return String(format: String(localized: "history.play_place_a11y"), chapter, position)
        case (nil, _) where spot.chapterTitle != nil:
            return playFrom(named: spot.chapterTitle ?? "", position: seconds == 0 ? nil : position)
        case (nil, 0): return String(localized: "history.play_book_start_a11y")
        case (nil, _): return String(localized: .historyPlayBookPlaceA11Y(position))
        }
    }

    /// "Play from Part One, 4 minutes 2 seconds", or "Play from the beginning of Part One" with no `position`.
    private static func playFrom(named title: String, position: String?) -> String {
        guard let position else {
            return String(format: String(localized: "history.play_named_start_a11y"), title)
        }
        return String(format: String(localized: "history.play_named_place_a11y"), title, position)
    }

    /// "The Salt Road, 8:05–8:44 AM, 39 minutes listened. Open details".
    static func open(_ sitting: Sitting, clock: HistoryClock) -> String {
        String(localized: .historyRowA11Y(
            HistoryText.title(sitting.book),
            clock.range(sitting.startedAtMs, sitting.endedAtMs),
            length(sitting.listenedMs)
        ))
    }

    /// "Winter Signal, 5:50 PM, 21 seconds. Open details".
    static func openBrief(_ sitting: Sitting, clock: HistoryClock) -> String {
        String(localized: .historyBriefRowA11Y(
            HistoryText.title(sitting.book), clock.time(sitting.startedAtMs), length(sitting.listenedMs)
        ))
    }

    /// A bar of Home's week: "Tuesday, 1 hour 46 minutes. Open this day", or "Friday, nothing", which opens nothing.
    static func bar(day: String, seconds: Int) -> String {
        seconds > 0
            ? String(localized: .historyDayA11Y(day, length(Int64(seconds) * 1_000)))
            : String(localized: .historyDayNothingA11Y(day))
    }

    private static func hours(_ count: Int) -> String? {
        guard count > 0 else { return nil }
        return count == 1
            ? String(localized: "player.spoken_hours_one")
            : String(format: String(localized: "player.spoken_hours"), count)
    }

    private static func minutes(_ count: Int) -> String? {
        guard count > 0 else { return nil }
        return count == 1
            ? String(localized: "player.spoken_minutes_one")
            : String(format: String(localized: "player.spoken_minutes"), count)
    }

    private static func seconds(_ count: Int) -> String {
        count == 1
            ? String(localized: "history.spoken_seconds_one")
            : String(format: String(localized: "history.spoken_seconds"), count)
    }

    /// The parts that are there, in one phrase.
    private static func joined(_ parts: [String?]) -> String {
        let said = parts.compactMap { $0 }
        return said.dropFirst().reduce(said.first ?? "") { String(localized: .playerSpokenHoursMinutes($0, $1)) }
    }
}
