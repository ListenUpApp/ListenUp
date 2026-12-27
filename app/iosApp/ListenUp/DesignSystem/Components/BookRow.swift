import Foundation
import Shared

/// A native, value-typed projection of `BookListItem` for SwiftUI lists.
///
/// **Why this exists (performance, not cosmetics).** `BookListItem` is a Swift Export-bridged
/// Kotlin object. Handing thousands of them straight to a `ForEach` means every
/// SwiftUI diff, layout, and `ScrollViewReader.scrollTo` pass re-reads each item's
/// properties — and each read crosses the Kotlin boundary, converting a Kotlin UTF-16
/// string to a Swift one (`toKStringFromUtf16`). On a large library that re-bridging
/// saturated the main thread for tens of seconds: dragging the alphabet scrubber to an
/// off-screen section forced SwiftUI to realize every section above it, re-bridging
/// thousands of strings, and the app froze (Severe Hang in Instruments).
///
/// `BookRow` copies just the fields the grid renders into plain Swift values **once**,
/// at the observer boundary. SwiftUI then diffs cheap value types; realization and
/// sync-flood re-diffs never touch Kotlin again.
struct BookRow: Identifiable, Equatable, Hashable {
    let id: String
    let title: String
    let authorNames: String
    /// "Kate Reading, Michael Kramer" — the Library card's "Read by …" line. Empty when unknown.
    let narratorNames: String
    /// An AI voice reads the book.
    let narratedByAi: Bool
    let hasDocuments: Bool
    let coverPath: String?
    /// Content hash of the cover, threaded into `BookCoverImage` so a cover change busts the stale
    /// image cache (mirrors Android). Nil when unknown.
    let coverHash: String?
    /// Total duration in ms — for cards that show it (e.g. the contributor/series book rows).
    let duration: Int64
    /// The book's sequence within a series, when shown in a series context (e.g. Series detail).
    /// Nil in non-series contexts (Library grid, search), so it doesn't bloat those projections.
    let sequence: String?

    /// "Read by …" or "Narrated by AI", on cards wide enough to say it.
    var narratorLine: String? { NarratorLine.text(names: narratorNames, narratedByAi: narratedByAi) }

    init(
        id: String,
        title: String,
        authorNames: String,
        narratorNames: String = "",
        narratedByAi: Bool = false,
        hasDocuments: Bool,
        coverPath: String?,
        coverHash: String? = nil,
        duration: Int64 = 0,
        sequence: String? = nil
    ) {
        self.id = id
        self.title = title
        self.authorNames = authorNames
        self.narratorNames = narratorNames
        self.narratedByAi = narratedByAi
        self.hasDocuments = hasDocuments
        self.coverPath = coverPath
        self.coverHash = coverHash
        self.duration = duration
        self.sequence = sequence
    }

    /// Snapshot a Kotlin `BookListItem` into native Swift values. Reads each bridged
    /// property exactly once — the whole point is that SwiftUI never reads them again.
    /// `sequence` is series-context-specific, so it's passed in rather than read here.
    init(_ item: BookListItem, sequence: String? = nil) {
        self.id = item.idString
        self.title = item.title
        self.authorNames = item.authorNames
        self.narratorNames = item.narratorNames
        self.narratedByAi = item.narratedByAi
        self.hasDocuments = item.hasDocuments
        self.coverPath = item.coverPath
        self.coverHash = item.coverHash
        self.duration = item.duration
        self.sequence = sequence
    }
}
