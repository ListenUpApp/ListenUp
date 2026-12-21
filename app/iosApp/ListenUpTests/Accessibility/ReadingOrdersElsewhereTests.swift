import ListenupContract
import Shared
import SwiftUI
import Testing
@testable import ListenUp

/// Reading orders away from the series page: Book Detail's lines and Home's Up Next cards.
@Suite("Reading orders elsewhere", .serialized)
struct ReadingOrdersElsewhereTests {
    // MARK: - Book Detail

    @Test func eachFollowedOrderIsALinkToThePageThatShowsIt() async throws {
        var path: [SeriesDestination] = []
        let hosted = await HostedView(
            NavigationStack(path: Binding(get: { path }, set: { path = $0 })) {
                BookOrderLines(lines: ElsewhereFixture.lines, otherOrders: [])
                    .navigationDestination(for: SeriesDestination.self) { Text(verbatim: $0.id) }
            }
        )
        defer { hosted.close() }
        let label = "Book 1 of 10 in Mistborn with novellas"
        let stop = try #require(hosted.stop(labelled: label), "\(hosted.tree)")
        #expect(stop.isButton)
        #expect(stop.frame.height >= TapTarget.minimum)
        #expect(hosted.stop(labelled: "Book 2 of 12 in Ultimate Read Order") != nil)
        #expect(hosted.activate(labelled: label))
        #expect(path == [SeriesDestination(id: "mistborn")])
    }

    @Test func theOtherOrdersAreCountedInOneQuietLine() async {
        #expect(BookOrderText.others(2, isAlso: true) == "Also in 2 reading orders")
        #expect(BookOrderText.others(1, isAlso: true) == "Also in 1 reading order")
        #expect(BookOrderText.others(2, isAlso: false) == "In 2 reading orders")
        #expect(BookOrderText.others(1, isAlso: false) == "In 1 reading order")
    }

    @Test func aBookInNoOrderShowsNothing() async {
        let hosted = await HostedView(BookOrderLines(lines: [], otherOrders: []))
        defer { hosted.close() }
        #expect(hosted.stops.isEmpty, "\(hosted.tree)")
    }

    /// The name is set apart where it is the order's, not where the sentence happens to say the same.
    @Test func anOrderNamedLikeTheSentenceKeepsItsWords() {
        let line = BookOrderLineItem(orderId: "o", orderName: "in", number: 4, total: 12, seriesId: "s")
        let text = BookOrderText.place(line)
        #expect(String(text.characters) == "Book 4 of 12 in in")
        #expect(text.runs.last.map { String(text[$0.range].characters) } == "in")
        #expect(text.runs.count == 2)
    }

    /// A long name wraps in full at the largest text, inside the screen.
    @Test func aLongOrderNameFitsTheLargestText() async throws {
        let line = BookOrderLineItem(
            orderId: "o", orderName: "The complete Cosmere, with every novella in its place", number: 31, total: 47,
            seriesId: "s"
        )
        let hosted = await HostedView(
            NavigationStack {
                ScrollView { BookOrderLines(lines: [line], otherOrders: ElsewhereFixture.others).padding(.horizontal) }
            },
            size: CGSize(width: 375, height: 1200), dynamicTypeSize: .accessibility5
        )
        defer { hosted.close() }
        let stop = try #require(hosted.stops(labelContaining: "The complete Cosmere").first, "\(hosted.tree)")
        #expect(stop.frame.minX >= 0 && stop.frame.maxX <= 375, "\(stop.frame)")
    }

    // MARK: - The other orders

    /// The quiet line opens the list, and a row opens its order's page on that order.
    @Test func theQuietLineOpensTheListAndARowOpensThePageOnItsOrder() async throws {
        var opened: [SeriesDestination] = []
        let hosted = await HostedView(
            BookOrderLines(lines: ElsewhereFixture.lines, otherOrders: ElsewhereFixture.others)
                .environment(\.openSeries, { opened.append($0) })
        )
        defer { hosted.close() }
        let line = try #require(hosted.stop(labelled: "Also in 3 reading orders"), "\(hosted.tree)")
        #expect(line.isButton)
        #expect(line.frame.height >= TapTarget.minimum)

        #expect(hosted.activate(labelled: line.label))
        let row = "In-world chronology, Book 9 of 18 · by Jess"
        await settle(hosted) { hosted.stop(labelled: row) != nil }
        #expect(hosted.stop(labelled: "Reading Orders") != nil, "\(hosted.tree)")
        #expect(opened.isEmpty)

        #expect(hosted.activate(labelled: row), "\(hosted.tree)")
        #expect(opened == [SeriesDestination(id: "cosmere", orderId: "in-world")])
        await settle(hosted) { hosted.stop(labelled: row) == nil }
        #expect(hosted.stop(labelled: row) == nil, "the list closes behind the page it opened")
    }

    @Test func theOrdersAreListedUnderTheSeriesTheyWereMadeFor() async {
        let groups = OtherOrderGroup.groups(of: ElsewhereFixture.others)
        #expect(groups.map(\.seriesName) == ["Cosmere", "Mistborn Era 1"])
        #expect(groups.map { $0.orders.map(\.orderId) } == [["in-world", "newcomers"], ["secret"]])

        let hosted = await host(ElsewhereFixture.others)
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Made for Cosmere")?.isHeader == true, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Made for Mistborn Era 1")?.isHeader == true, "\(hosted.tree)")
        // Its maker's profile hasn't synced.
        #expect(hosted.stop(labelled: "Era 1 with the Secret History, Book 3 of 4")?.isButton == true, "\(hosted.tree)")
    }

    @Test func anOrderYouFollowOnAnotherSeriesSaysWhere() async {
        let row = ElsewhereFixture.otherRow(
            "ultimate", "Ultimate Read Order", maker: "Theo", number: 3, total: 12,
            followingOn: "The Stormlight Archive"
        )
        let hosted = await host([OtherOrderItem(row)])
        defer { hosted.close() }
        let label = "Ultimate Read Order, Book 3 of 12 · by Theo, Following on The Stormlight Archive"
        #expect(hosted.stop(labelled: label) != nil, "\(hosted.tree)")
    }

    @Test func theListFitsTheLargestText() async throws {
        let long = ElsewhereFixture.otherRow(
            "long", "The complete Cosmere, publication-faithful, with every novella", maker: "Marisol", number: 31,
            total: 47, followingOn: "The Stormlight Archive"
        )
        let hosted = await host([OtherOrderItem(long)], dynamicTypeSize: .accessibility5)
        defer { hosted.close() }
        let row = try #require(hosted.stops(labelContaining: "The complete Cosmere").first, "\(hosted.tree)")
        #expect(row.frame.minX >= 0 && row.frame.maxX <= 375, "\(row.frame)")
    }

    private func host(_ orders: [OtherOrderItem], dynamicTypeSize: DynamicTypeSize = .large) async -> HostedView {
        await HostedView(
            OtherOrdersList(orders: orders, onOpen: { _ in }),
            size: CGSize(width: 375, height: 1600), dynamicTypeSize: dynamicTypeSize
        )
    }

    /// Waits out a sheet's animation.
    private func settle(_ hosted: HostedView, until isDone: () -> Bool) async {
        for _ in 0..<20 where !isDone() { await hosted.settle() }
    }

    // MARK: - Home

    @Test func theNextBooksLeadTheRow() async throws {
        let hosted = await host(connectivity: HomeConnectivity.Online)
        defer { hosted.close() }
        let next = try #require(
            hosted.stop(labelled: "Up next in Ultimate Read Order: The Alloy of Law, book 8 of 12"), "\(hosted.tree)"
        )
        #expect(next.isButton)
        let inProgress = try #require(hosted.stops(labelContaining: "Project Hail Mary").first, "\(hosted.tree)")
        #expect(next.frame.minX < inProgress.frame.minX)
        #expect(hosted.stop(labelled: "Continue Listening") != nil)
    }

    @Test func aNextBookOutOfReachSaysSo() async {
        let hosted = await host(connectivity: HomeConnectivity.Offline)
        defer { hosted.close() }
        let label = "Up next in Ultimate Read Order: The Alloy of Law, book 8 of 12, "
            + String(localized: "home.needs_connection_a11y")
        #expect(hosted.stop(labelled: label) != nil, "\(hosted.tree)")
    }

    private func host(connectivity: HomeConnectivity) async -> HostedView {
        await HostedView(NavigationStack { ElsewhereFixture.row(connectivity: connectivity) })
    }
}
