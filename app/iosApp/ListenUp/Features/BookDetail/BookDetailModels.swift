import Foundation
import Shared

/// Where a book's download stands, as the download control and its status line draw it (canvas I-BD-States).
enum DownloadUIState {
    case notDownloaded
    /// Waiting its turn behind another book's download.
    case queued
    case downloading
    /// Wi-Fi only is on and the network is metered: parked until Wi-Fi.
    case waitingForWifi
    /// Picking up again after ListenUp was swiped away, until bytes move.
    case resumingAfterClose
    /// The system paused it; it resumes by itself.
    case waiting
    /// You paused it; it waits for you.
    case paused
    case completed
    /// A cancelled partial: some files kept, the rest stopped.
    case partial
    case failed
}

/// A user shelf flattened for the shelf-picker sheet, with this book's membership.
struct ShelfRow: Identifiable, Equatable {
    let id: String
    let name: String
    let containsBook: Bool
}

/// A collection flattened for the collection-picker sheet (admin-only).
struct CollectionRow: Identifiable, Equatable {
    let id: String
    let name: String
}

/// The book fields the hero renders, projected to native values so the hero never
/// re-bridges the Kotlin `BookDetail` per SwiftUI diff (cover lookup).
struct BookDetailHeaderModel: Equatable {
    let coverBookId: String
    let coverPath: String?
    /// Content hash of the current cover, folded into the cover's cache key so a re-scrape
    /// content-addresses the fresh cover instead of serving the stale id-stable local file.
    let coverHash: String?
}

/// What the screen does with one of the ViewModel's one-shot `BookDetailNavAction`s, as a native
/// value — so the mapping is testable without a live ViewModel behind it.
enum BookDetailNavReaction: Equatable {
    case openDocument(localPath: String)
    case showComingSoon
    /// The book was deleted from the server, folder and all: purge this device's copy and leave.
    case leaveDeletedBook
}

/// One of a book's series as a path, projected to native values so the hero never re-bridges it.
struct BookSeriesPathItem: Identifiable, Hashable {
    var id: String { seriesId }
    let seriesId: String
    let seriesName: String
    /// The book's number in this series, formatted ("1", "1.5"); nil when unnumbered.
    let sequence: String?
    /// The series above it, root first.
    let ancestors: [SeriesCrumbItem]

    /// The drawn parts — folded to "Cosmere › … › Era 1 #1" at four levels or more until expanded.
    func parts(expanded: Bool) -> [SeriesPathPart] {
        SeriesPathModel.bookLine(
            ancestors: ancestors,
            seriesId: seriesId,
            seriesName: seriesName,
            sequence: sequence,
            expanded: expanded
        )
    }
}

/// "Book 4 of 12 in Ultimate Read Order": the book's place in an order you follow.
struct BookOrderLineItem: Identifiable, Hashable {
    var id: String { orderId }
    let orderId: String
    let orderName: String
    let number: Int
    let total: Int
    /// The series page that shows you the order.
    let seriesId: String
    /// The names of the book's parts in it, when it holds those and not the whole book.
    var parts: [String] = []
}

extension BookOrderLineItem {
    init(_ line: BookOrderLine) {
        self.init(
            orderId: line.orderId,
            orderName: line.orderName,
            number: Int(line.number),
            total: Int(line.total),
            seriesId: line.seriesId,
            parts: Array(line.parts)
        )
    }
}

/// Another reading order that holds the book, one you don't follow for it.
struct OtherOrderItem: Identifiable, Hashable {
    var id: String { orderId }
    let orderId: String
    let name: String
    /// Nil until their profile has synced.
    var makerName: String?
    let number: Int
    let total: Int
    /// The series it was made for, whose page opens on it.
    let seriesId: String
    let seriesName: String
    /// Another series you follow it on, one that doesn't hold this book.
    var followingOn: String?
    /// As a followed order's.
    var parts: [String] = []
}

extension OtherOrderItem {
    init(_ row: BookOrderRow) {
        self.init(
            orderId: row.orderId,
            name: row.orderName,
            makerName: row.makerName,
            number: Int(row.number),
            total: Int(row.total),
            seriesId: row.seriesId,
            seriesName: row.seriesName,
            followingOn: row.followingOn,
            parts: Array(row.parts)
        )
    }
}

extension BookSeriesPathItem {
    init(_ path: BookSeriesPath) {
        self.init(
            seriesId: path.seriesId,
            seriesName: path.seriesName,
            sequence: path.sequence,
            ancestors: path.ancestors.map(SeriesCrumbItem.init)
        )
    }
}
