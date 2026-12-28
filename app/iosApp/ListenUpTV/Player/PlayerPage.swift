import Foundation
import ListenupContract
@preconcurrency import Shared

/// What the player shows.
enum PlayerPage: Equatable {
    case controls
    case starting
    /// It tries by itself and carries on.
    case reconnecting
    case problem(PlayerCardModel)
    case finished(FinishedModel)
    case partFinished(PartEndedValue)
    /// For a moment, until what comes after a part was read.
    case waiting

    /// - Parameter isSlow: Whether getting ready has taken long enough to mention.
    init(_ player: PlayerSnapshot, part: PartState, isSlow: Bool) {
        if let card = player.card, case .problem = card.kind {
            self = .problem(card)
        } else if player.isFinished, part.part != nil {
            self = if case .ended(let ended) = part { .partFinished(ended) } else { .waiting }
        } else if case .finished(let finished)? = player.card?.kind {
            self = .finished(finished)
        } else if player.isReconnecting {
            self = .reconnecting
        } else {
            self = player.isPreparing && isSlow ? .starting : .controls
        }
    }
}

/// The player's words.
enum PlayerWords {
    private static let minuteMs: Int64 = 60_000

    /// Whole minutes, never fewer than a timer has: "1 min" until the very end. Until the end of a chapter they are
    /// rounded down, like the time left in it that the player shows.
    static func minutes(_ ms: Int64, isEndOfChapter: Bool) -> Int {
        Int(max(1, (isEndOfChapter ? ms : ms + minuteMs - 1) / minuteMs))
    }

    /// Until the running sleep timer pauses the book, or nil without one.
    static func sleepMinutes(_ player: PlayerObserver) -> Int? {
        player.sleepCountdownMs.map { minutes($0, isEndOfChapter: player.sleepTimerIsEndOfChapter) }
    }

    /// Whether the sound is about to fade, or fades already.
    static func isLastMinute(_ player: PlayerObserver) -> Bool {
        player.snapshot.isSleepFading || (player.sleepCountdownMs.map { $0 <= minuteMs } ?? false)
    }

    /// "Chapter 35 · A Ghost of a Chance", or as much of it as there is. Nil for a book without chapters.
    static func chapter(_ player: PlayerObserver) -> String? {
        guard !player.isWholeBook else { return nil }
        let number = player.chapterNumber.map { String(localized: .playerChapterNumber(Int32($0))) }
        guard let title = player.chapterTitle, !title.isEmpty else { return number }
        return player.showsChapterCounter ? [number, title].compactMap(\.self).joined(separator: " · ") : title
    }

    /// Under the name: the chapter, or who wrote the book. A part says which book it is from.
    static func underName(_ player: TelevisionPlayer) -> String {
        let from = player.part.part.map { from(part: $0.name, book: player.observer.bookTitle) }
        let words = [from, chapter(player.observer)].compactMap(\.self)
        return words.isEmpty ? player.observer.authorName : words.joined(separator: " · ")
    }

    /// "from Low Water and Other Stories", which would say nothing under a part called the same as its book.
    static func from(part: String, book: String) -> String {
        part == book ? String(localized: "part.of_the_book") : String(localized: .partFrom(book))
    }

    /// What is left of the book, or of the part of it that plays.
    static func left(_ player: TelevisionPlayer) -> String {
        guard let part = player.part.part else {
            return DurationFormatting.timeLeft(ms: player.observer.progress.bookRemainingMs)
        }
        let left = part.leftMs(at: player.observer.displayBookPositionMs)
        return String(localized: .partLeft(DurationFormatting.abbreviated(ms: left)))
    }
}

extension PlayerObserver {
    /// The loaded book, for its cover.
    var loadedBook: BookRow {
        BookRow(
            id: currentBookId ?? "", title: bookTitle, authorNames: authorName, hasDocuments: false,
            coverPath: coverPath, coverHash: coverHash
        )
    }

    var chapterSpan: ChapterSpan { ChapterSpan(startMs: chapterStartMs, endMs: chapterStartMs + chapterDurationMs) }
}
