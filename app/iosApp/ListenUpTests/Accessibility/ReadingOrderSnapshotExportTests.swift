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
            // The question points at its button, so the button has to be on screen.
            if look.name == "-se" { look.size.height = 900 }
            let rows = look.name == "-ax5" ? [] : Fixture.rows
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
