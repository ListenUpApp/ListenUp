import Foundation
import Shared

/// A place in a book, as the history shows it and plays from it.
struct HistorySpot: Hashable {
    let bookId: String
    /// The number the chapter is shown with; nil where the book has no chapter, or has one shown as its part's
    /// heading, which goes by `chapterTitle`.
    let chapterNumber: Int?
    let chapterTitle: String?
    /// How far into the chapter, or into the book when there is none.
    let inChapterMs: Int64
    let bookMs: Int64
}

extension HistorySpot {
    init(from place: HistoryPlace) {
        self.init(
            bookId: place.bookId,
            chapterNumber: place.chapterNumber.map { Int($0) },
            chapterTitle: place.chapterTitle,
            inChapterMs: place.inChapterMs,
            bookMs: place.bookMs
        )
    }

    /// The same place, for the shared ViewModel.
    var place: HistoryPlace {
        HistoryPlace(
            bookId: bookId,
            chapterNumber: chapterNumber.map { Int32($0) },
            chapterTitle: chapterTitle,
            inChapterMs: inChapterMs,
            bookMs: bookMs
        )
    }
}

/// The book a sitting was with.
enum SittingBook: Hashable {
    case inLibrary(LibraryBook)
    /// Deleted, or no longer the listener's to see. History never kept its title.
    case removed(bookId: String)

    struct LibraryBook: Hashable {
        let bookId: String
        let title: String
        let author: String?
        let coverPath: String?
        let coverHash: String?
        /// Waiting for an admin's review, and so not playable.
        let isHeld: Bool
    }

    init(from book: any HistoryBook) {
        switch book.sealedType() {
        case .inLibrary(let inLibrary):
            let value = inLibrary.value
            self = .inLibrary(LibraryBook(
                bookId: value.bookId,
                title: value.title,
                author: value.authorName,
                coverPath: value.coverPath,
                coverHash: value.coverHash,
                isHeld: value.isHeld
            ))
        case .removed(let removed):
            self = .removed(bookId: removed.value.bookId)
        }
    }

    var bookId: String {
        switch self {
        case .inLibrary(let book): book.bookId
        case .removed(let bookId): bookId
        }
    }

    /// The library's book, or nil for one that is gone.
    var library: LibraryBook? {
        if case .inLibrary(let book) = self { book } else { nil }
    }

    var canPlay: Bool { library.map { !$0.isHeld } ?? false }
}

/// One unbroken stretch of time with one book.
struct Sitting: Identifiable, Hashable {
    let id: String
    let book: SittingBook
    let startedAtMs: Int64
    /// Nil for an imported one, whose end was never recorded.
    let endedAtMs: Int64?
    let listenedMs: Int64
    let from: HistorySpot
    let to: HistorySpot
    /// Nil at 1×.
    let speed: Float?
    /// In order of first use; empty when that was only this device.
    let devices: [String]
    let isImported: Bool
}

extension Sitting {
    init(from sitting: HistorySitting) {
        self.init(
            id: sitting.key,
            book: SittingBook(from: sitting.book),
            startedAtMs: sitting.startedAtMs,
            endedAtMs: sitting.endedAtMs,
            listenedMs: sitting.listenedMs,
            from: HistorySpot(from: sitting.from),
            to: HistorySpot(from: sitting.to),
            speed: sitting.speed,
            devices: sitting.devices,
            isImported: sitting.isImported
        )
    }
}

/// One day's listening, newest sitting first.
struct ListenedDay: Hashable {
    /// ISO-8601, in the zone the listener's days are counted in.
    let date: String
    /// Everything heard that day, brief plays included.
    let listenedMs: Int64
    let sittings: [Sitting]
    /// Plays of under a minute.
    let brief: [Sitting]
}

extension ListenedDay {
    init(from day: HistoryDay) {
        self.init(
            date: day.date,
            listenedMs: day.listenedMs,
            sittings: day.sittings.map { Sitting(from: $0) },
            brief: day.brief.map { Sitting(from: $0) }
        )
    }
}

/// One place in an opened sitting.
struct SittingMoment: Identifiable, Hashable {
    enum Kind: Hashable {
        case started
        case paused(lengthMs: Int64)
        case skipped(from: HistorySpot)
        case stopped
    }

    /// Its place in the timeline: two pauses can share every other value.
    let id: Int
    let kind: Kind
    /// Where playing from this moment starts.
    let spot: HistorySpot
    /// Nil where an import did not record it.
    let atMs: Int64?
}

extension SittingMoment {
    init(id: Int, from point: any TimelinePoint) {
        let kind: Kind = switch point.sealedType() {
        case .started: .started
        case .paused(let paused): .paused(lengthMs: paused.value.lengthMs)
        case .skipped(let skipped): .skipped(from: HistorySpot(from: skipped.value.from))
        case .stopped: .stopped
        }
        self.init(id: id, kind: kind, spot: HistorySpot(from: point.place), atMs: point.atMs)
    }
}

/// A sitting opened up.
struct SittingDetail: Hashable {
    let sitting: Sitting
    let moments: [SittingMoment]
}

extension SittingDetail {
    init(from detail: HistoryDetail) {
        self.init(
            sitting: Sitting(from: detail.sitting),
            moments: detail.timeline.enumerated().map { SittingMoment(id: $0.offset, from: $0.element) }
        )
    }
}

/// Listening added up.
struct ListenedTotals: Equatable {
    let sittings: Int
    let listenedMs: Int64
}

extension ListenedTotals {
    init(from totals: ListeningTotals) {
        self.init(sittings: Int(totals.sittings), listenedMs: totals.listenedMs)
    }
}
