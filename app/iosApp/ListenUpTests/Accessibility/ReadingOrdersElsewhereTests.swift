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
                BookOrderLines(lines: ElsewhereFixture.lines, otherOrders: [], isListOpen: .constant(false))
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
        let hosted = await HostedView(BookOrderLines(lines: [], otherOrders: [], isListOpen: .constant(false)))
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

    /// An order that holds parts of the book names them, and has no number for it.
    @Test func partsOfABookGoByTheirNames() {
        func line(_ parts: String...) -> String {
            let item = BookOrderLineItem(
                orderId: "o", orderName: "Tidewater", number: 4, total: 12, seriesId: "s", parts: parts
            )
            return String(BookOrderText.place(item).characters)
        }
        #expect(line("The Ferry") == "The Ferry in Tidewater")
        #expect(line("The Ferry", "Lucky Tom") == "The Ferry and Lucky Tom in Tidewater")
        #expect(line("The Ferry", "Lucky Tom", "The Weir", "Salt") == "The Ferry, Lucky Tom and 2 more in Tidewater")
        let row = ElsewhereFixture.otherRow(
            "o", "Tidewater", maker: "Jess", number: 4, total: 12, parts: ["The Ferry", "Lucky Tom"]
        )
        #expect(BookOrderText.place(OtherOrderItem(row)) == "The Ferry and Lucky Tom · by Jess")
        let unknown = ElsewhereFixture.otherRow("o", "Tidewater", maker: nil, number: 4, total: 12, parts: ["Salt"])
        #expect(BookOrderText.place(OtherOrderItem(unknown)) == "Salt")
    }

    /// A long name wraps in full at the largest text, inside the screen.
    @Test func aLongOrderNameFitsTheLargestText() async throws {
        let line = BookOrderLineItem(
            orderId: "o", orderName: "The complete Cosmere, with every novella in its place", number: 31, total: 47,
            seriesId: "s"
        )
        let hosted = await HostedView(
            NavigationStack {
                ScrollView {
                    BookOrderLines(
                        lines: [line], otherOrders: ElsewhereFixture.others, isListOpen: .constant(false)
                    )
                    .padding(.horizontal)
                }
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
            OrderLinesPage()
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
        #expect(opened.map { [$0.id, $0.orderId] } == [["cosmere", "in-world"]])
        await settle(hosted) { hosted.stop(labelled: row) == nil }
        #expect(hosted.stop(labelled: row) == nil, "the list closes behind the page it opened")
    }

    /// Crossing the two-column width moves the lines into another layout, which must not close their list.
    @Test func theListStaysOpenWhenThePageChangesLayout() async throws {
        let layout = OrderLinesPage.Layout()
        let hosted = await HostedView(OrderLinesPage(layout: layout))
        defer { hosted.close() }
        #expect(hosted.activate(labelled: "Also in 3 reading orders"))
        let row = "In-world chronology, Book 9 of 18 · by Jess"
        await settle(hosted) { hosted.stop(labelled: row) != nil }
        layout.isWide = true
        for _ in 0..<10 { await hosted.settle() }
        #expect(hosted.stop(labelled: row) != nil, "\(hosted.tree)")
    }

    /// The last of the other orders goes while the list is open, and one comes back later.
    @Test func theListDoesNotOpenByItselfWhenTheLineComesBack() async throws {
        let layout = OrderLinesPage.Layout()
        let hosted = await HostedView(OrderLinesPage(layout: layout))
        defer { hosted.close() }
        #expect(hosted.activate(labelled: "Also in 3 reading orders"))
        await settle(hosted) { hosted.stop(labelled: "Reading Orders") != nil }
        #expect(hosted.stop(labelled: "Reading Orders") != nil, "\(hosted.tree)")

        layout.otherOrders = []
        for _ in 0..<10 { await hosted.settle() }
        layout.otherOrders = ElsewhereFixture.others
        for _ in 0..<10 { await hosted.settle() }
        #expect(hosted.stop(labelled: "Reading Orders") == nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Also in 3 reading orders") != nil, "\(hosted.tree)")
    }

    /// A sheet has a Close button; a popover closes when you tap away.
    @Test(arguments: [UserInterfaceSizeClass.compact, .regular])
    func onlyTheSheetHasACloseButton(_ width: UserInterfaceSizeClass) async {
        let hosted = await HostedView(OrderLinesPage().environment(\.horizontalSizeClass, width))
        defer { hosted.close() }
        #expect(hosted.activate(labelled: "Also in 3 reading orders"))
        await settle(hosted) { hosted.stop(labelled: "Reading Orders") != nil }
        #expect(hosted.stop(labelled: "Reading Orders") != nil, "\(hosted.tree)")
        #expect((hosted.stop(labelled: "Close") != nil) == (width == .compact), "\(hosted.tree)")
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

    @Test func aNextStoryIsItselfAndNotItsBook() async {
        let hosted = await HostedView(NavigationStack { ElsewhereFixture.row(cards: [ElsewhereFixture.upNextStory()]) })
        defer { hosted.close() }
        let label = "Up next in Ultimate Read Order: The Ferryman's Bell, "
            + "from Low Water and Other Stories, book 8 of 12"
        #expect(hosted.stop(labelled: label)?.isButton == true, "\(hosted.tree)")
    }

    @Test func theNextStoryAfterABookSaysWhichBookItIsFrom() async {
        let next = NextBookItem(from: NextInSeries(
            bookId: "low", title: "Low Water and Other Stories", coverPath: nil, coverHash: nil, narratorNames: nil,
            narratedByAi: false, seriesName: "Tidewater", sequenceLabel: "4", durationMs: 5_940_000,
            order: NextInOrder(name: "Ultimate Read Order", number: 8),
            part: BookPart(entryId: "bell", name: "The Ferryman's Bell")
        ))
        var played: [NextBookItem] = []
        let hosted = await HostedView(NavigationStack {
            NothingInProgressView(candidate: next, onPlay: { played.append($0) }, onBrowse: {}, onDiscover: {})
        })
        defer { hosted.close() }
        let card = hosted.stops(labelContaining: "The Ferryman's Bell").first?.label ?? ""
        #expect(card.contains("from Low Water and Other Stories"), "\(hosted.tree)")
        #expect(!card.contains("Book 4"), "\(hosted.tree)")
        #expect(hosted.activate(labelled: String(localized: "common.play")), "\(hosted.tree)")
        #expect(played == [next])
    }

    /// The menu's own button, outside a menu.
    @Test func playInAStorysMenuPlaysTheStory() async {
        var plays = 0
        let hosted = await HostedView(
            VStack { BookContextMenuItems(bookId: "low", selection: nil, onPlay: { plays += 1 }) }
        )
        defer { hosted.close() }
        #expect(hosted.activate(labelled: String(localized: "common.play")), "\(hosted.tree)")
        #expect(plays == 1)
    }

    @Test func aNextBookOutOfReachSaysSo() async {
        let hosted = await host(connectivity: HomeConnectivity.Offline)
        defer { hosted.close() }
        let label = "Up next in Ultimate Read Order: The Alloy of Law, book 8 of 12, "
            + String(localized: "home.needs_connection_a11y")
        #expect(hosted.stop(labelled: label) != nil, "\(hosted.tree)")
    }

    /// The menu's own buttons, outside a menu: one that is open can't be pressed from a test.
    @Test func showReadingOrderOpensTheOrdersSeries() async throws {
        var opened: [SeriesDestination] = []
        let hosted = await HostedView(
            VStack { BookContextMenuItems(bookId: "alloy", selection: nil, orderSeriesId: "cosmere") }
                .environment(\.openSeries, { opened.append($0) })
        )
        defer { hosted.close() }
        #expect(hosted.activate(labelled: "Show Reading Order"), "\(hosted.tree)")
        #expect(opened == [SeriesDestination(id: "cosmere")])
    }

    /// While selecting, a tap selects: each card says whether it is, and no longer that it opens the book.
    @Test(arguments: [("The Alloy of Law", "alloy"), ("Project Hail Mary", "hail-mary")])
    func aCardSaysWhetherItIsSelected(_ card: String, bookId: String) async throws {
        let selection = BookSelectionObserver(viewModel: Dependencies.shared.createBookMultiSelectViewModel())
        let hosted = await HostedView(NavigationStack { ElsewhereFixture.row(selection: selection) })
        defer { hosted.close() }
        var stop: AccessibilityStop? { hosted.stops(labelContaining: card).first }
        let opensBook = String(localized: "home.opens_book")
        let before = try #require(stop, "\(hosted.tree)")
        #expect(before.hint == opensBook)
        #expect(before.value.isEmpty)

        selection.enter("another")
        await settle(hosted) { stop?.value.isEmpty == false }
        #expect(stop?.value == "Not selected")
        #expect(stop?.hint.isEmpty == true)
        #expect(stop?.isSelected == false)

        selection.toggle(bookId)
        await settle(hosted) { stop?.isSelected == true }
        #expect(stop?.isSelected == true, "\(hosted.tree)")
        #expect(stop?.isButton == true)
        #expect(stop?.value.isEmpty == true)
    }

    /// At the largest text the order's name wraps for as long as it needs: a longer one makes a taller card.
    @Test func theOrdersNameIsNeverCutAtTheLargestText() async {
        func height(_ words: Int) async -> CGFloat {
            let name = Array(repeating: "chronology", count: words).joined(separator: " ")
            let item = UpNextItem(
                from: ElsewhereFixture.upNextCard(orderName: name), connectivity: HomeConnectivity.Online
            )
            let hosted = await HostedView(
                UpNextCardView(item: item, width: 170, onPlayPart: { _ in }), size: CGSize(width: 170, height: 1600),
                dynamicTypeSize: .accessibility5
            )
            defer { hosted.close() }
            return hosted.fittingHeight()
        }
        let five = await height(5)
        #expect(await height(9) > five + 50)
    }

    private func host(connectivity: HomeConnectivity) async -> HostedView {
        await HostedView(NavigationStack { ElsewhereFixture.row(connectivity: connectivity) })
    }
}

/// Book Detail's lines, held by a page that can change its layout, as `BookDetailView` holds them.
private struct OrderLinesPage: View {
    @Observable
    final class Layout {
        var isWide = false
        var otherOrders = ElsewhereFixture.others
    }

    var layout = Layout()
    @State private var isListOpen = false

    var body: some View {
        if layout.isWide {
            HStack { lines }
        } else {
            VStack { lines }
        }
    }

    private var lines: some View {
        BookOrderLines(
            lines: ElsewhereFixture.lines, otherOrders: layout.otherOrders, isListOpen: $isListOpen
        )
    }
}
