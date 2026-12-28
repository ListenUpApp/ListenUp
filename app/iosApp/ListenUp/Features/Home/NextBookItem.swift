import Foundation
@preconcurrency import Shared

/// The next book in a reading order or a series — the card's Play next book, NothingInProgress's candidate.
struct NextBookItem: Equatable {
    let id: String
    let title: String
    let coverPath: String?
    let coverHash: String?
    let narrators: String?
    /// An AI voice reads it.
    let narratedByAi: Bool
    let seriesName: String
    let sequenceLabel: String?
    let durationMs: Int64
    /// The reading order it comes from, or nil when it is simply the next in the series.
    let orderName: String?

    init(from next: NextInSeries) {
        self.id = next.bookId
        self.title = next.title
        self.coverPath = next.coverPath
        self.coverHash = next.coverHash
        self.narrators = next.narratorNames
        self.narratedByAi = next.narratedByAi
        self.seriesName = next.seriesName
        self.sequenceLabel = next.sequenceLabel
        self.durationMs = next.durationMs
        self.orderName = next.order?.name
    }

    /// "Read by …" or "Narrated by AI".
    var narratorLine: String? { NarratorLine.text(names: narrators, narratedByAi: narratedByAi) }
}
