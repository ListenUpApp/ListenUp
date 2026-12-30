import Foundation

/// The sentences about one part of a book. Pure over native values, so each is unit-tested.
enum PartText {
    private static let separator = " · "

    static func status(
        _ progress: EntryProgress?, durationMs: Int64, finishedAtMs: Int64?, finishedWith bookTitle: String?,
        now: Date = .now
    ) -> String {
        switch progress {
        case nil:
            return [String(localized: "series.not_started"), DurationFormatting.abbreviated(ms: durationMs)]
                .joined(separator: separator)
        case .inProgress(let progress):
            let percent = String(format: String(localized: "common.percent"), Int32(progress.percent))
            return [percent, DurationFormatting.timeLeft(ms: progress.remainingMs)].joined(separator: separator)
        case .finished:
            if let bookTitle { return String(localized: .partFinishedWith(bookTitle)) }
            guard let finishedAtMs else { return String(localized: "series.book_finished") }
            return String(localized: .bookDetailFinishedOn(day(ms: finishedAtMs, now: now)))
        }
    }

    /// "23 Dec", with the year when it is another one.
    private static func day(ms: Int64, now: Date) -> String {
        let date = Date(timeIntervalSince1970: Double(ms) / 1000)
        let style = Date.FormatStyle.dateTime.day().month(.abbreviated)
        let isThisYear = Calendar.current.isDate(date, equalTo: now, toGranularity: .year)
        return date.formatted(isThisYear ? style : style.year())
    }

    /// What the main button says.
    static func play(_ offer: PartOffer) -> String {
        switch offer {
        case .play: String(localized: "common.play")
        case .continue, .continueOrStartOver: String(localized: "series.continue")
        case .listenAgain: String(localized: "book.detail_listen_again_ios")
        }
    }

    /// "Mark as Finished", or "Mark as Not Finished" once it is.
    static func mark(isFinished: Bool) -> String {
        String(localized: isFinished ? "part.mark_not_finished_ios" : "part.mark_finished_ios")
    }

    /// "Play Low Water?"
    static func title(_ question: LostPlaceQuestion) -> String {
        String(localized: .partPlayTitleIos(question.name))
    }

    /// "You’re at Ch 31 · 12:40 in Winter Tales now."
    static func message(_ question: LostPlaceQuestion) -> String {
        let place = HistoryText.place(question.lost)
        guard let book = question.bookTitle else { return String(localized: .historyGoBackMessageIos(place)) }
        return String(localized: .partPlayMessageIos(place, book))
    }

    /// "Playing Low Water. You were at Ch 31 · 12:40"
    static func playing(_ name: String, left: HistorySpot) -> String {
        String(localized: .partPlaying(name, HistoryText.place(left)))
    }
}
