import ListenupContract
import Shared
import SwiftUI
@testable import ListenUp

/// The boards' books and orders: Ultimate Read Order, made for Cosmere, and Mistborn with novellas.
enum ElsewhereFixture {
    static let lines = [
        BookOrderLineItem(
            orderId: "ultimate", orderName: "Ultimate Read Order", number: 2, total: 12, seriesId: "cosmere"
        ),
        BookOrderLineItem(
            orderId: "novellas", orderName: "Mistborn with novellas", number: 1, total: 10, seriesId: "mistborn"
        )
    ]

    /// The others, as the shared state lists them: two made for Cosmere, one for a sub-series.
    static let others = [
        otherRow("in-world", "In-world chronology", maker: "Jess", number: 9, total: 18),
        otherRow("newcomers", "Cosmere for newcomers", maker: "Theo", number: 3, total: 8),
        otherRow(
            "secret", "Era 1 with the Secret History", maker: nil, number: 3, total: 4,
            series: SeriesCrumb(id: "era1", name: "Mistborn Era 1")
        )
    ].map { OtherOrderItem($0) }

    static func otherRow(
        _ id: String, _ name: String, maker: String?, number: Int32, total: Int32,
        series: SeriesCrumb = SeriesCrumb(id: "cosmere", name: "Cosmere"), followingOn: String? = nil,
        parts: [String] = []
    ) -> BookOrderRow {
        BookOrderRow(
            orderId: id, orderName: name, makerName: maker, number: number, total: total, seriesId: series.id,
            seriesName: series.name, followingOn: followingOn, parts: parts
        )
    }

    static func upNextCard(
        orderId: String = "ultimate", orderName: String = "Ultimate Read Order", bookId: String = "alloy",
        title: String = "The Alloy of Law", isDownloaded: Bool = false, part: BookPart? = nil,
        inProgress: BookPartInProgress? = nil
    ) -> UpNextCard {
        UpNextCard(
            orderId: orderId, orderName: orderName, number: 8, total: 12, seriesId: "cosmere", bookId: bookId,
            title: title, authorNames: "Brandon Sanderson", narratorNames: "Michael Kramer", narratedByAi: false,
            coverPath: nil, coverHash: nil, isDownloaded: isDownloaded, part: part, inProgress: inProgress
        )
    }

    static func upNextStory(
        _ name: String = "The Ferryman's Bell", from book: String = "Low Water and Other Stories"
    ) -> UpNextCard {
        upNextCard(bookId: "low", title: book, part: BookPart(entryId: "bell", name: name))
    }

    static func bookInProgress(_ id: String = "hail-mary", title: String = "Project Hail Mary") -> ContinueItem {
        ContinueItem(
            id: id, title: title, author: "Andy Weir", coverPath: nil, coverHash: nil, progress: 0.64,
            progressPercent: 64, timeLeft: "", remainingMs: 20_880_000, totalMs: 58_000_000,
            narrators: "Ray Porter", isLoading: false
        )
    }

    /// Home's row as it stands in `width`.
    static func row(
        connectivity: HomeConnectivity = HomeConnectivity.Online,
        cards: [UpNextCard] = [upNextCard()],
        items: [ContinueItem] = [bookInProgress()],
        width: CGFloat = 393,
        selection: BookSelectionObserver? = nil
    ) -> some View {
        ContinueListeningSection(
            upNext: cards.map { UpNextItem(from: $0, connectivity: connectivity) },
            items: items,
            layout: HomeLayout.forWidth(width),
            selection: selection,
            onOpenInProgress: {},
            onPlayPart: { _ in }
        )
    }
}
