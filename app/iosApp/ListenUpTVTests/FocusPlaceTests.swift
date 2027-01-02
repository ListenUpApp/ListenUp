import SwiftUI
import Testing
import UIKit
@testable import ListenUpTV

@Suite("Where the focus goes when what had it is gone")
struct FocusPlaceTests {
    private func place(after lost: String, before: [[String]], now: [[String]]) -> FocusPlace<String> {
        var place = FocusPlace<String>()
        place.moved(to: lost)
        place.rowsChanged(from: before, to: now)
        return place
    }

    @Test func whatIsStillThereKeepsIt() {
        let place = place(after: "b", before: [["a", "b"], ["c"]], now: [["new"], ["b", "a"], ["c"]])
        #expect(place.id == "b")
        #expect(!place.isGone)
    }

    @Test func theNextInTheRowTakesIt() {
        let place = place(after: "b", before: [["x"], ["a", "b", "c"]], now: [["x"], ["a", "c"]])
        #expect(place.id == "c")
        #expect(place.isGone)
    }

    @Test func theLastOfTheRowTakesItFromTheLast() {
        #expect(place(after: "c", before: [["x"], ["a", "b", "c"]], now: [["x"], ["a", "b"]]).id == "b")
    }

    @Test func thePageStartsAnewWithoutTheRow() {
        #expect(place(after: "new", before: [["new", "b"], ["c"]], now: [["started"], ["c"]]).id == "started")
    }

    @Test func aPageThatChangesAgainIsFollowed() {
        var place = place(after: "a", before: [["a"], ["c"]], now: [["b"], ["c"]])
        place.rowsChanged(from: [["b"], ["c"]], to: [["c"]])
        #expect(place.id == "c")
        #expect(place.isGone)
    }

    @Test func somethingElseInFocusSettlesIt() {
        var place = place(after: "a", before: [["a"], ["c"]], now: [["b"], ["c"]])
        place.moved(to: "c")
        #expect(place.id == "c")
        #expect(!place.isGone)
    }
}

/// Rows under a page opened from them, in a real window with tvOS's own focus.
@Suite("The focus on the way back to a page", .serialized)
struct FocusOnReturnTests {
    @Test func theStartedBookHasItOnceItsCardIsGone() async throws {
        let stage = await Stage(rows: [["new a", "new b"], ["recent a", "recent b"]], start: "new a")
        defer { stage.close() }
        try await stage.expect("new a")
        await stage.openPage()
        stage.model.rows = [["started a"], ["recent a", "recent b"]]
        await stage.goBack()
        try await stage.expect("started a")
    }

    @Test func theNextOfTheRowHasItOnceItsCardIsGone() async throws {
        let stage = await Stage(rows: [["new a"], ["recent a", "recent b", "recent c"]], start: "recent b")
        defer { stage.close() }
        try await stage.expect("recent b")
        await stage.openPage()
        stage.model.rows = [["new a"], ["recent a", "recent c"]]
        await stage.goBack()
        try await stage.expect("recent c")
    }

    @Test func aCardThatIsStillThereKeepsIt() async throws {
        let stage = await Stage(rows: [["new a"], ["recent a", "recent b"]], start: "recent b")
        defer { stage.close() }
        try await stage.expect("recent b")
        await stage.openPage()
        stage.model.rows = [["started a"], ["up next"], ["recent a", "recent b"]]
        await stage.goBack()
        try await stage.expect("recent b")
    }

    @Test(arguments: [
        // A book started elsewhere, one finished there, and one that left the library.
        [["started a"], ["recent a", "recent b", "recent c"]],
        [["new a", "new c"], ["recent a", "recent b", "recent c"]],
        [["new a", "new c"], ["recent a", "recent c"]],
        [["recent a", "recent b", "recent c"]]
    ])
    func aCardThatGoesWhileTheyLookAtItLeavesNoGap(rows: [[String]]) async throws {
        let stage = await Stage(
            rows: [["new a", "new b", "new c"], ["recent a", "recent b", "recent c"]], start: "new b"
        )
        defer { stage.close() }
        try await stage.expect("new b")
        stage.model.rows = rows
        await stage.settle()
        #expect(stage.holdsFocus && rows.joined().contains { $0 == stage.model.focused }, "\(stage.seen)")
    }
}

private extension [String] {
    /// What a row is called, so that it stays the same row whatever becomes of its cards.
    var kind: Substring? { first?.prefix { $0 != " " } }
}

@Observable
private final class StageModel {
    var rows: [[String]]
    var path: [String] = []
    let start: String
    var focused: String?

    init(rows: [[String]], start: String) {
        self.rows = rows
        self.start = start
    }
}

/// Built as Home is, in its place of the sidebar.
private struct StageView: View {
    let model: StageModel

    var body: some View {
        TabView {
            Tab("Home", systemImage: "house.fill") { StagePage(model: model) }
            Tab("Books", systemImage: "book.closed.fill") { Button("Books") {} }
        }
        .tabViewStyle(.sidebarAdaptable)
    }
}

private struct StagePage: View {
    @Bindable var model: StageModel
    @FocusState private var focused: String?

    var body: some View {
        NavigationStack(path: $model.path) {
            ScrollView {
                VStack(alignment: .leading, spacing: 60) {
                    ForEach(model.rows, id: \.kind) { row in
                        ScrollView(.horizontal) {
                            LazyHStack(spacing: 40) {
                                ForEach(row, id: \.self) { id in
                                    StageCard(name: id) { model.path = [id] }.focused($focused, equals: id)
                                }
                            }
                        }
                        .focusSection()
                    }
                }
            }
            .defaultFocus($focused, model.rows.first?.first)
            .keepsFocus($focused, in: model.rows)
            .environment(\.isInFront, model.path.isEmpty)
            .navigationDestination(for: String.self) { _ in Button("Play") {} }
        }
        .onChange(of: focused) { model.focused = focused }
        .task {
            // The sidebar has the focus until the page is there to take it.
            for _ in 0..<20 where focused != model.start {
                try? await Task.sleep(for: .milliseconds(300))
                focused = model.start
            }
        }
    }
}

/// With a menu and an eye on its own focus, as every cover has them.
private struct StageCard: View {
    let name: String
    let open: () -> Void

    @FocusState private var isFocused: Bool

    var body: some View {
        Button(action: open) {
            Color.gray.frame(width: 300, height: 300).hoverEffect(.highlight)
            Text(name)
        }
        .buttonStyle(.borderless)
        .focused($isFocused)
        .contextMenu { Button("Play") {} }
    }
}

@MainActor
private final class Stage {
    let model: StageModel
    private let window: UIWindow
    private let before: UIWindow?

    init(rows: [[String]], start: String) async {
        model = StageModel(rows: rows, start: start)
        guard let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first else {
            preconditionFailure("The test host has no window scene to host a view in.")
        }
        before = scene.keyWindow
        window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: StageView(model: model))
        window.makeKeyAndVisible()
        await settle()
    }

    /// What tvOS itself has in focus. A card that is gone has no size.
    private var item: (any UIFocusItem)? { UIFocusSystem.focusSystem(for: window)?.focusedItem }

    var holdsFocus: Bool { item.map { !$0.frame.isEmpty } ?? false }

    var seen: String { "the page says \(model.focused ?? "nothing"), tvOS \(item.map { "\($0.frame)" } ?? "nothing")" }

    func expect(_ id: String, sourceLocation: SourceLocation = #_sourceLocation) async throws {
        for _ in 0..<30 where model.focused != id || !holdsFocus { try await Task.sleep(for: .milliseconds(100)) }
        await settle()
        #expect(model.focused == id && holdsFocus, "\(seen)", sourceLocation: sourceLocation)
    }

    func openPage() async {
        model.path = ["page"]
        await settle()
    }

    func goBack() async {
        model.path = []
        await settle()
    }

    func settle() async { try? await Task.sleep(for: .seconds(1)) }

    func close() {
        window.isHidden = true
        before?.makeKeyAndVisible()
    }
}
