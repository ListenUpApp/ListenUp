import ListenupContract
import Shared
import SwiftUI
import Testing
import UIKit
@testable import ListenUp

private typealias Fixture = ReadingOrderEditorFixture

/// Renders the reading-order screens to PNGs, to lay beside their boards. Off unless LU_SNAPSHOT_DIR is set (xcodebuild
/// passes TEST_RUNNER_LU_SNAPSHOT_DIR through), so it never runs in CI. Test target only: no app launch, no audio.
@Suite("Reading order review snapshots", .serialized,
       .enabled(if: ProcessInfo.processInfo.environment["LU_SNAPSHOT_DIR"] != nil))
struct ReadingOrderSnapshotExportTests {
    /// A look: the size of the window, the text size and the appearance.
    private struct Look {
        var name = ""
        var size = CGSize(width: 390, height: 844)
        var text = DynamicTypeSize.large
        var appearance = UIUserInterfaceStyle.light

        static let phone = Look()
        static let all = [
            phone,
            Look(name: "-dark", appearance: .dark),
            Look(name: "-se", size: CGSize(width: 375, height: 667)),
            Look(name: "-ax5", size: CGSize(width: 375, height: 1600), text: .accessibility5),
            Look(name: "-ipad", size: CGSize(width: 704, height: 900))
        ]
    }

    private func export<Content: View>(
        _ name: String, look: Look = .phone, then act: (HostedView) -> Void = { _ in },
        showing content: Content
    ) async throws {
        let dir = URL(fileURLWithPath: try #require(ProcessInfo.processInfo.environment["LU_SNAPSHOT_DIR"]))
        let hosted = await HostedView(
            content, size: look.size, dynamicTypeSize: look.text, appearance: look.appearance
        )
        defer { hosted.close() }
        act(hosted)
        try await Task.sleep(for: .milliseconds(900))
        let image = UIGraphicsImageRenderer(bounds: hosted.window.bounds).image { _ in
            hosted.window.drawHierarchy(in: hosted.window.bounds, afterScreenUpdates: true)
        }
        try #require(image.pngData()).write(to: dir.appendingPathComponent("\(name)\(look.name).png"))
    }

    @Test func bookDetail() async throws {
        for look in Look.all {
            try await export("I-05-one-order", look: look, showing: bookPage([ElsewhereFixture.lines[0]], 2))
        }
        try await export("I-05-two-orders", showing: bookPage(ElsewhereFixture.lines, 0))
        try await export("I-05-only-others", showing: bookPage([], 1))
    }

    /// The list over the book's page: a half-height sheet on iPhone, a popover on iPad.
    @Test func otherOrders() async throws {
        for look in Look.all {
            try await export(
                "also-in-list", look: look, then: { $0.activate(labelled: "Also in 2 reading orders") },
                showing: bookPage([ElsewhereFixture.lines[0]], 2)
            )
        }
        let following = OtherOrderItem(ElsewhereFixture.otherRow(
            "ultimate", "Ultimate Read Order", maker: "Theo", number: 3, total: 12,
            followingOn: "The Stormlight Archive"
        ))
        let long = OtherOrderItem(ElsewhereFixture.otherRow(
            "long", "The complete Cosmere, publication-faithful, with every novella and short story in its place",
            maker: "Marisol", number: 31, total: 47
        ))
        for look in [Look.phone, Look(name: "-dark", appearance: .dark), Look.all[3]] {
            try await export("also-in-many", look: look, showing: OtherOrdersList(
                orders: [following, long] + ElsewhereFixture.others, onOpen: { _ in }
            ))
        }
    }

    @Test func justLooking() async throws {
        let state = SeriesOrderFixture.ready(order: SeriesOrderFixture.looking())
        for look in Look.all { try await export("just-looking", look: look, showing: page(state)) }
        try await export(
            "just-looking-menu", then: { $0.activate(labelled: "Reading Order") }, showing: page(state)
        )
    }

    private func bookPage(_ lines: [BookOrderLineItem], _ others: Int) -> some View {
        let era = BookSeriesPathItem(
            seriesId: "era1", seriesName: "Mistborn Era 1", sequence: "1",
            ancestors: [
                SeriesCrumbItem(id: "cosmere", name: "Cosmere"), SeriesCrumbItem(id: "mistborn", name: "Mistborn")
            ]
        )
        return NavigationStack {
            ScrollView {
                BookDetailHero(
                    header: nil, title: "The Final Empire", subtitle: nil, seriesPaths: [era], orderLines: lines,
                    otherOrders: Array(ElsewhereFixture.others.prefix(others)), authors: [],
                    author: "Brandon Sanderson", narrators: [],
                    narratorsText: "Michael Kramer", duration: "24 hr 39 min", year: 2006, isAbridged: false,
                    onOpenCast: {}
                )
                .padding(.horizontal)
            }
        }
    }

    @Test func upNext() async throws {
        let label = "Up next in Ultimate Read Order: The Alloy of Law, book 8 of 12"
        for look in Look.all + [Look(name: "-ipad-wide", size: CGSize(width: 860, height: 700))] {
            let width = look.size.width
            try await export("I-06-up-next", look: look, showing: home(ElsewhereFixture.row(width: width)))
            try await export("I-06-offline", look: look, showing: home(
                ElsewhereFixture.row(connectivity: HomeConnectivity.Offline, width: width)
            ))
        }
        try await export("I-06-menu", then: { #expect($0.openContextMenu(onStopLabelled: label)) },
                         showing: home(ElsewhereFixture.row()))
        try await export("I-06-three-of-four", look: Look(size: CGSize(width: 740, height: 700)), showing: home(
            ElsewhereFixture.row(
                cards: [
                    ElsewhereFixture.upNextCard(),
                    ElsewhereFixture.upNextCard(orderId: "b", orderName: "Mistborn with novellas", bookId: "b"),
                    ElsewhereFixture.upNextCard(orderId: "c", orderName: "Cosmere for newcomers", bookId: "c")
                ],
                items: [ElsewhereFixture.bookInProgress(), ElsewhereFixture.bookInProgress("babel", title: "Babel")],
                width: 740
            )
        ))
    }

    private func home(_ row: some View) -> some View {
        NavigationStack {
            ScrollView { row }.navigationTitle(String(localized: "common.home"))
        }
    }

    @Test func nextInOrder() async throws {
        let next = NextBookItem(from: NextInSeries(
            bookId: "alloy", title: "The Alloy of Law", coverPath: nil, coverHash: nil, narratorNames: "Michael Kramer",
            narratedByAi: false, seriesName: "Mistborn Era 2", sequenceLabel: "1", durationMs: 39_000_000,
            order: NextInOrder(name: "Ultimate Read Order", number: 8)
        ))
        for look in Look.all {
            try await export("I-06-next-in-order", look: look, showing: NavigationStack {
                ScrollView {
                    VStack(alignment: .leading, spacing: 28) {
                        NothingInProgressView(candidate: next, onPlay: { _ in }, onBrowse: {}, onDiscover: {})
                        NextBookRow(next: next)
                    }
                    .padding()
                }
            })
        }
    }

    @Test func editor() async throws {
        for look in Look.all {
            try await export(
                "I-03-editor", look: look,
                showing: ReadingOrderEditorContent(observer: Fixture.observer())
            )
        }
        for look in Look.all {
            try await export("I-03-row-menu", look: look, then: { hosted in
                let row = hosted.stops(labelContaining: "The Final Empire").first?.label ?? ""
                #expect(hosted.openContextMenu(onStopLabelled: row))
            }, showing: ReadingOrderEditorContent(observer: Fixture.observer()))
        }
        let refused = Fixture.ready(nameError: Fixture.nameTaken)
        try await export("I-03-name-refused", showing: ReadingOrderEditorContent(observer: Fixture.observer(refused)))
        let removed = Fixture.observer()
        removed.handle(ReadingOrderEditorEventRemoved(title: "Elantris", undo: RemovedBookToken()))
        try await export("I-03-undo", showing: ReadingOrderEditorContent(observer: removed))
        try await export(
            "I-03-empty",
            showing: ReadingOrderEditorContent(observer: Fixture.observer(Fixture.ready(rows: [])))
        )
    }

    @Test func offline() async throws {
        for look in Look.all {
            let observer = Fixture.observer(Fixture.ready(isOnline: false))
            try await export("I-08-offline", look: look, showing: ReadingOrderEditorContent(observer: observer))
        }
    }

    @Test func addBooks() async throws {
        for look in Look.all {
            try await export("I-03-add-books", look: look, showing: addBooksScreen(Fixture.addBooks()))
        }
        try await export(
            "I-03-add-books-no-match",
            showing: addBooksScreen(Fixture.addBooks([], query: "zzz", selected: 0))
        )
    }

    private func addBooksScreen(_ state: any AddBooksUiState) -> some View {
        NavigationStack {
            AddBooksToOrderView(
                list: AddBooksList(state), seriesName: "Cosmere", onSearch: { _ in }, onToggle: { _ in }, onAdd: {}
            )
        }
    }

    @Test func deleting() async throws {
        let three = OrderFollowersUiPeople(count: 3, includesYou: true)
        let counting = Fixture.deletion(OrderFollowersUiCounting.shared)
        for var look in Look.all {
            // Where the question opens depends on the screen, so none taller than a phone's.
            if look.name == "-ax5" { look.size.height = 667 }
            let rows = Fixture.rows
            // As it goes on a phone: the count is on its way, then it comes and the question opens.
            let observer = Fixture.observer(Fixture.ready(rows: rows, deletion: counting))
            try await export("I-04-delete", look: look, then: { _ in
                Task {
                    try? await Task.sleep(for: .milliseconds(200))
                    observer.apply(Fixture.ready(rows: rows, deletion: Fixture.deletion(three)))
                }
            }, showing: ReadingOrderEditorContent(observer: observer))
        }
        try await export("I-04-counting", showing: ReadingOrderEditorContent(
            observer: Fixture.observer(Fixture.ready(deletion: counting))
        ))
        try await export("I-04-deleting", showing: ReadingOrderEditorContent(
            observer: Fixture.observer(Fixture.ready(deletion: Fixture.deletion(three, isDeleting: true)))
        ))
    }

    @Test func namingAnOrder() async throws {
        for look in Look.all {
            try await export("I-08-new-order", look: look, showing: nameSheet(NewOrderForm()))
        }
        let refused = NewOrderForm(nameError: "This series already has a reading order with that name.")
        try await export("I-08-new-order-refused", showing: nameSheet(refused))
        try await export("I-08-new-order-creating", showing: nameSheet(NewOrderForm(isCreating: true)))
    }

    private func nameSheet(_ form: NewOrderForm) -> some View {
        NewReadingOrderSheet(
            form: form, seriesName: "Cosmere", hasSubSeries: true, onCreate: { _ in }, onType: {}, onCancel: {}
        )
    }

    @Test func seriesPage() async throws {
        let order = SeriesOrderFixture.following(canEdit: true)
        let nudge = NewBooksNudgeUi(orderId: "ultimate", seriesName: "Cosmere", count: 2)
        for look in Look.all {
            let state = SeriesOrderFixture.ready(order: order, canMakeOrders: true, nudge: nudge)
            try await export("I-01-new-books", look: look, showing: page(state))
        }
        let openMenu: (HostedView) -> Void = { $0.activate(labelled: "Reading Order") }
        let maker = SeriesOrderFixture.ready(order: order, canMakeOrders: true)
        try await export("I-01-menu", then: openMenu, showing: page(maker))
        let reader = SeriesOrderFixture.ready(order: SeriesOrderFixture.following())
        try await export("I-04-menu-no-permission", then: openMenu, showing: page(reader))
        try await export(
            "I-08-menu-no-orders", then: openMenu,
            showing: page(SeriesOrderFixture.ready(canMakeOrders: true))
        )
        // Mistborn in Cosmere's order: a new order is Mistborn's, and the one showing is edited on Cosmere.
        let sub = SeriesOrderFixture.ready(
            name: "Mistborn", order: SeriesOrderFixture.inherited(), canMakeOrders: true,
            ancestors: [SeriesOrderFixture.cosmere]
        )
        try await export("I-02-sub-series", showing: page(sub))
        try await export("I-02-sub-series-menu", then: openMenu, showing: page(sub))
    }

    private func page(_ state: SeriesDetailUiStateReady) -> some View {
        let observer = SeriesOrderFixture.observer(state)
        return NavigationStack {
            List { SeriesBooksSections(observer: observer) }
                .listStyle(.insetGrouped)
                .navigationTitle(state.seriesName)
                .navigationBarTitleDisplayMode(.inline)
        }
    }
}
