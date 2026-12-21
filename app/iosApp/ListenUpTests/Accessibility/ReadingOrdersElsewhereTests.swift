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
                BookOrderLines(lines: ElsewhereFixture.lines, otherOrderCount: 0)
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
        let hosted = await HostedView(BookOrderLines(lines: [], otherOrderCount: 0))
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
            NavigationStack { ScrollView { BookOrderLines(lines: [line], otherOrderCount: 2).padding(.horizontal) } },
            size: CGSize(width: 375, height: 1200), dynamicTypeSize: .accessibility5
        )
        defer { hosted.close() }
        let stop = try #require(hosted.stops(labelContaining: "The complete Cosmere").first, "\(hosted.tree)")
        #expect(stop.frame.minX >= 0 && stop.frame.maxX <= 375, "\(stop.frame)")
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
