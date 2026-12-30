import Foundation
@preconcurrency import Shared

/// A part of a book to start: its place in the reading order, and the book it is from.
struct PartToPlay: Equatable {
    let entryId: String
    let bookTitle: String
}

/// The next book in a reading order or a series — the card's Play next book, NothingInProgress's candidate. The order may
/// go on with a part of a book, say a story of a collection.
struct NextBookItem: Equatable {
    /// The book's, also for a part of it.
    let id: String
    /// A part goes by its own name.
    let title: String
    /// Nil for a whole book.
    let part: PartToPlay?
    /// "from Low Water and Other Stories": the book a part is from. Nil for a whole book.
    let from: String?
    let coverPath: String?
    let coverHash: String?
    let narrators: String?
    /// An AI voice reads it.
    let narratedByAi: Bool
    let seriesName: String
    /// Nil for a part: the number is the collection's.
    let sequenceLabel: String?
    let durationMs: Int64
    /// The reading order it comes from, or nil when it is simply the next in the series.
    let orderName: String?

    init(from next: NextInSeries) {
        self.id = next.bookId
        self.title = next.name
        self.part = next.part.map { PartToPlay(entryId: $0.entryId, bookTitle: next.title) }
        self.from = next.note.flatMap { PartLine.from($0) }
        self.coverPath = next.coverPath
        self.coverHash = next.coverHash
        self.narrators = next.narratorNames
        self.narratedByAi = next.narratedByAi
        self.seriesName = next.seriesName
        self.sequenceLabel = next.part == nil ? next.sequenceLabel : nil
        self.durationMs = next.durationMs
        self.orderName = next.order?.name
    }

    /// The button that plays it: "Play Next Book", or "Play Next" for a part.
    var playTitle: String {
        part == nil ? String(localized: "home.play_next_book_ios") : PartEndedAction.playNext.title
    }

    /// The same button to VoiceOver, with what it plays: "Play Next: The Ferryman's Bell".
    var spokenPlayTitle: String {
        part == nil ? String(localized: .homePlayNextBookA11YIos(title)) : String(localized: .partPlayNextA11YIos(title))
    }

    /// "Read by …" or "Narrated by AI".
    var narratorLine: String? { NarratorLine.text(names: narrators, narratedByAi: narratedByAi) }
}
