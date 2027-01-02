import SwiftUI
import Testing
import UIKit
@testable import ListenUpTV

@Suite("Where the focus goes when what had it is gone")
struct FocusPlaceTests {
    private func place(after lost: String, before: [[String]], now: [[String]]) -> FocusPlace<String> {
        var place = FocusPlace<String>()
        place.moved(to: lost, byPress: true)
        place.rowsChanged(from: before, to: now)
        return place
    }

    @Test func whatIsStillThereKeepsIt() {
        let place = place(after: "b", before: [["a", "b"], ["c"]], now: [["new"], ["b", "a"], ["c"]])
        #expect(place == FocusPlace(id: "b"))
    }

    @Test func theNextInTheRowTakesItThenThePrevious() {
        let place = place(after: "b", before: [["x"], ["a", "b", "c"]], now: [["x"], ["a", "c"]])
        #expect(place.isGone)
        #expect(place.standIns == ["c", "a", "x"])
    }

    @Test func itsNeighbourTakesItHoweverManyWentBefore() {
        let place = place(after: "d", before: [["a", "b", "c", "d", "e", "f"]], now: [["c", "e", "f"]])
        #expect(place.standIns.first == "e")
    }

    @Test func theLastOfTheRowLeavesItToThePrevious() {
        #expect(place(after: "c", before: [["x"], ["a", "b", "c"]], now: [["x"], ["a", "b"]]).standIns == ["b", "x"])
    }

    @Test func thePageStartsAnewWithoutTheRow() {
        #expect(place(after: "new", before: [["new", "b"], ["c"]], now: [["started"], ["c"]]).standIns == ["started"])
    }

    @Test func aPageThatChangesAgainIsFollowed() {
        var place = place(after: "b", before: [["a", "b", "c"]], now: [["a", "c"]])
        place.rowsChanged(from: [["a", "c"]], to: [["new", "a"]])
        #expect(place.standIns == ["a", "new"])
    }

    @Test func whatComesBackHasItAgain() {
        var place = place(after: "b", before: [["a", "b"]], now: [])
        #expect(place.isGone)
        place.rowsChanged(from: [], to: [["a", "b"]])
        #expect(place == FocusPlace(id: "b"))
    }

    @Test func nothingIsKeptOnceTheyWentToTheKeyboard() {
        var place = FocusPlace(id: "a")
        place.moved(to: nil, byPress: true)
        place.rowsChanged(from: [["a"], ["c"]], to: [["c"]])
        #expect(!place.isGone)
    }

    @Test func aPageOpenedOverItKeepsThePlace() {
        var place = FocusPlace(id: "a")
        place.moved(to: nil, byPress: false)
        place.rowsChanged(from: [["a"], ["c"]], to: [["c"]])
        #expect(place.isGone)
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

@Suite("The focus while it is somewhere else", .serialized)
struct FocusElsewhereTests {
    private let rows = [["found a", "found b"], ["people a"]]

    @Test func theKeyboardKeepsItWhenACardGoesInView() async throws {
        let stage = await Stage(rows: rows, start: "found b")
        defer { stage.close() }
        try await stage.expect("found b")
        stage.model.wantsTools = true
        await stage.settle()
        stage.model.rows = [["found a"]]
        await stage.settle()
        #expect(stage.model.isOnTools && stage.holdsFocus, "\(stage.seen)")
    }

    @Test func aPageLaidOverItKeepsItAndTheNextCardHasItAfterwards() async throws {
        let stage = await Stage(rows: rows, start: "found a")
        defer { stage.close() }
        try await stage.expect("found a")
        stage.model.isCovered = true
        await stage.settle()
        stage.model.rows = [["found b"], ["people a"]]
        await stage.settle()
        #expect(stage.model.focused == nil && stage.holdsFocus, "\(stage.seen)")
        stage.model.isCovered = false
        await stage.settle()
        try await stage.expect("found b")
    }

    @Test func aPageThatNeverSaysItIsInFrontDoesNothing() async throws {
        let stage = await Stage(rows: rows, start: "found b")
        defer { stage.close() }
        try await stage.expect("found b")
        stage.model.saysItIsInFront = false
        stage.model.rows = [["found a"], ["people a"]]
        await stage.settle()
        #expect(stage.model.focused != "found a", "\(stage.seen)")
    }

    /// tvOS may have gone to the tools meanwhile, and stays there.
    @Test func aListThatLoadsAgainDoesNotGiveItToAnotherCard() async throws {
        let stage = await Stage(rows: rows, start: "found b")
        defer { stage.close() }
        try await stage.expect("found b")
        stage.model.rows = []
        try await Task.sleep(for: .milliseconds(20))
        stage.model.rows = rows
        await stage.settle()
        #expect(stage.holdsFocus && stage.model.focused != "found a", "\(stage.seen)")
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
    var place = "Home"
    var isCovered = false
    var saysItIsInFront = true
    let start: String
    var focused: String?
    var wantsTools = false
    var isOnTools = false

    init(rows: [[String]], start: String) {
        self.rows = rows
        self.start = start
    }
}

/// Built as Home is, in its place of the sidebar.
private struct StageView: View {
    @Bindable var model: StageModel

    var body: some View {
        TabView(selection: $model.place) {
            Tab("Home", systemImage: "house.fill", value: "Home") { StagePage(model: model) }
            Tab("Books", systemImage: "book.closed.fill", value: "Books") { Button("Books") {} }
        }
        .tabViewStyle(.sidebarAdaptable)
    }
}

private struct StagePage: View {
    @Bindable var model: StageModel
    @FocusState private var focused: String?
    @FocusState private var isOnTools: Bool

    var body: some View {
        NavigationStack(path: $model.path) {
            ScrollView {
                VStack(alignment: .leading, spacing: 60) {
                    Button("Tools") {}.focused($isOnTools)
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
            .transformEnvironment(\.isInFront) { isInFront in
                if model.saysItIsInFront { isInFront = model.path.isEmpty && model.place == "Home" }
            }
            .fullScreenCover(isPresented: $model.isCovered) { Button("Done") {} }
            .navigationDestination(for: String.self) { _ in Button("Play") {} }
        }
        .onChange(of: focused) { model.focused = focused }
        .onChange(of: isOnTools) { model.isOnTools = isOnTools }
        .onChange(of: model.wantsTools) { isOnTools = true }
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

    /// What tvOS itself has in focus.
    private var item: (any UIFocusItem)? { UIFocusSystem.focusSystem(for: window)?.focusedItem }

    /// A card that went under another page keeps the focus, without a size.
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
