import Foundation
import ListenUpActivityKit
@preconcurrency import Shared

// The shared snapshot in the widgets' own values: the words are chosen here, because the extension that draws them has
// neither the shared code nor the app's string catalog.

extension WidgetContent {
    init(_ nowListening: any NowListening) {
        switch nowListening.sealedType() {
        case .signedOut: self = .signedOut
        case .nothingPlayed: self = .nothingPlayed
        case .listening(let listening):
            let shown = listening.value
            self = .listening(WidgetListening(
                book: WidgetBook(shown.book),
                chapter: shown.chapter.map { NowPlayingInfo.chapterName($0) },
                isPlaying: shown.isPlaying,
                upNext: shown.upNext.map { WidgetBook($0) }
            ))
        }
    }
}

extension WidgetBook {
    init(_ book: NowListeningBook) {
        let shortest = DurationFormatting.hoursMinutes(ms: book.timeLeftMs)
        self.init(
            id: book.bookId,
            title: book.shownTitle,
            authors: book.note.flatMap { PartLine.from($0) } ?? book.authorNames,
            cover: WidgetCover(book)?.name,
            progress: Double(book.progress),
            timeLeft: WidgetTimeLeft(
                full: DurationFormatting.timeLeft(ms: book.timeLeftMs),
                short: String(localized: .bookTimeLeft(shortest)),
                shortest: shortest,
                milliseconds: book.timeLeftMs
            )
        )
    }
}

/// A shown book's cover: the file the widgets look for, and where the app finds the picture.
struct WidgetCover: Equatable {
    let name: String
    let bookId: String
    let path: String?
    let hash: String?

    /// `book`'s cover, or nil for a book without one.
    init?(_ book: NowListeningBook) {
        guard book.coverPath != nil || book.coverHash != nil else { return nil }
        name = WidgetSnapshotStore.coverName(bookId: book.bookId, version: book.coverHash)
        bookId = book.bookId
        path = book.coverPath
        hash = book.coverHash
    }

    /// The covers of every book `nowListening` shows.
    static func all(in nowListening: any NowListening) -> [WidgetCover] {
        guard case .listening(let listening) = nowListening.sealedType() else { return [] }
        return ([listening.value.book] + listening.value.upNext).compactMap { WidgetCover($0) }
    }
}
