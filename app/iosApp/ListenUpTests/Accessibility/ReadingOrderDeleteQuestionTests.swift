import ListenupContract
import Shared
import SwiftUI
import Testing
import UIKit
@testable import ListenUp

private typealias Fixture = ReadingOrderEditorFixture

/// Where the delete question opens, and that it is neither lost nor late, in an order too long for the screen.
@Suite("Reading order delete question", .serialized)
struct ReadingOrderDeleteQuestionTests {
    private static let rows = (1...30).map { number in
        SeriesOrderFixture.row(number, libraryBook("b\(number)", title: "Book \(number)"), series: "Cosmere")
    }
    private static let counting = state(OrderFollowersUiCounting.shared)

    /// How the count of followers ends: with an answer, or timed out without one.
    enum CountEnd: CaseIterable {
        case answered, timedOut
    }

    private static func asking(_ end: CountEnd = .answered) -> any ReadingOrderEditorUiState {
        switch end {
        case .answered: state(OrderFollowersUiPeople(count: 3, includesYou: true))
        case .timedOut: state(OrderFollowersUiUnknown.shared)
        }
    }

    private static func state(_ followers: (any OrderFollowersUi)?, isDeleting: Bool = false)
        -> any ReadingOrderEditorUiState {
        Fixture.ready(rows: rows, deletion: followers.map { Fixture.deletion($0, isDeleting: isDeleting) })
    }

    @Test(arguments: CountEnd.allCases)
    func itOpensFromTheButtonOnceTheCountEnds(end: CountEnd) async throws {
        let editor = try await Editor(Self.state(nil))
        defer { editor.close() }
        try await editor.scrollToEnd()
        let button = try #require(editor.deleteButton, "\(editor.hosted.tree)")

        editor.observer.apply(Self.counting)
        await editor.hosted.settle()
        #expect(!editor.list.isScrollEnabled)
        #expect(editor.question == nil)

        editor.observer.apply(Self.asking(end))
        try await wait { editor.question != nil }
        #expect(editor.list.isScrollEnabled)
        let source = try #require(editor.questionSource)
        #expect(button.insetBy(dx: -1, dy: -1).contains(source), "opens from \(source), button at \(button)")
    }

    /// Not by a finger, while the count runs, but VoiceOver and a sync can still move the list.
    @Test(arguments: CountEnd.allCases)
    func itOpensThoughTheButtonWentOutOfSight(end: CountEnd) async throws {
        let editor = try await Editor(Self.state(nil))
        defer { editor.close() }
        try await editor.scrollToEnd()
        editor.observer.apply(Self.counting)
        await editor.scrollToTop()
        #expect(editor.deleteButton == nil)

        editor.observer.apply(Self.asking(end))
        try await wait { editor.question != nil }
        #expect(editor.question != nil)
        #expect(editor.questionSource.map(editor.list.frame.intersects) == true)
    }

    /// Add Books would slide in over the button the question opens from.
    @Test func addBooksWaitsWhileTheCountRuns() async throws {
        let editor = try await Editor(Fixture.ready())
        defer { editor.close() }
        #expect(editor.addBooks?.traits.contains(.notEnabled) == false, "\(editor.hosted.tree)")

        editor.observer.apply(Fixture.ready(deletion: Fixture.deletion(OrderFollowersUiCounting.shared)))
        await editor.hosted.settle()
        #expect(editor.addBooks?.traits.contains(.notEnabled) == true, "\(editor.hosted.tree)")
        #expect(editor.addBooks?.isButton == true)

        editor.observer.apply(Fixture.ready())
        await editor.hosted.settle()
        #expect(editor.addBooks?.traits.contains(.notEnabled) == false, "\(editor.hosted.tree)")
    }

    /// Only one thing can be presented at a time, and the menu is the one to go.
    @Test func aRowsOpenMenuGivesWayToTheQuestion() async throws {
        let editor = try await Editor(Self.state(nil))
        defer { editor.close() }
        try await editor.scrollToEnd()
        editor.observer.apply(Self.counting)
        await editor.hosted.settle()
        let row = try #require(editor.hosted.stops(labelContaining: "Book 30").first?.label)
        #expect(editor.hosted.openContextMenu(onStopLabelled: row))
        try await Task.sleep(for: .milliseconds(500))

        editor.observer.apply(Self.asking())
        try await wait { editor.question != nil }
        #expect(editor.question != nil)
    }

    /// Cancelled, answered or failed, it is over: the button coming back into view doesn't bring it back.
    @Test func onceClosedItStaysClosed() async throws {
        let editor = try await Editor(Self.state(nil))
        defer { editor.close() }
        try await editor.scrollToEnd()
        editor.observer.apply(Self.asking())
        try await wait { editor.question != nil }
        try #require(editor.question != nil)

        editor.observer.apply(Self.state(nil))
        try await wait { editor.question == nil }
        #expect(editor.question == nil)
        await editor.scrollToTop()
        try await editor.scrollToEnd()
        try await Task.sleep(for: .milliseconds(500))
        #expect(editor.deleteButton != nil)
        #expect(editor.question == nil)
    }

    /// As a tap outside does, or Cancel. iOS 26 may say so twice, and withdrawing it again changes nothing.
    @Test func closingItWithdrawsIt() async throws {
        let editor = try await Editor(Self.state(nil))
        defer { editor.close() }
        try await editor.scrollToEnd()
        editor.observer.apply(Self.asking())
        try await wait { editor.question != nil }
        let question = try #require(editor.question)
        question.dismiss(animated: false)
        try await wait { !editor.edits.calls.isEmpty }
        #expect(!editor.edits.calls.isEmpty)
        #expect(editor.edits.calls.allSatisfy { $0 == .dismissDelete }, "\(editor.edits.calls)")
    }

    @Test func deletingClosesItAndFailingLeavesItClosed() async throws {
        let editor = try await Editor(Self.state(nil))
        defer { editor.close() }
        try await editor.scrollToEnd()
        editor.observer.apply(Self.asking())
        try await wait { editor.question != nil }
        editor.observer.apply(Self.state(OrderFollowersUiUnknown.shared, isDeleting: true))
        try await wait { editor.question == nil }
        #expect(editor.question == nil)

        editor.observer.apply(Self.state(nil))
        try await Task.sleep(for: .milliseconds(500))
        #expect(editor.question == nil)
        #expect(editor.deleteButton != nil, "\(editor.hosted.tree)")
        #expect(editor.list.isScrollEnabled)
    }

    private func wait(until isDone: () -> Bool) async throws {
        for _ in 0..<60 where !isDone() { try await Task.sleep(for: .milliseconds(50)) }
    }
}

/// The editor in a phone's window, and the question over it.
private struct Editor {
    let hosted: HostedView
    let observer: ReadingOrderEditorObserver
    let edits = RecordedEdits()
    let list: UIScrollView

    init(_ state: any ReadingOrderEditorUiState) async throws {
        observer = Fixture.observer(state, edits: edits)
        hosted = await HostedView(
            ReadingOrderEditorContent(observer: observer), size: CGSize(width: 393, height: 852)
        )
        list = try #require(hosted.scrollViews.first)
    }

    var question: UIAlertController? {
        hosted.window.rootViewController?.presentedViewController as? UIAlertController
    }

    /// What the question points at, in the window.
    var questionSource: CGRect? {
        guard let popover = question?.popoverPresentationController, let view = popover.sourceView else { return nil }
        return view.convert(popover.sourceRect, to: nil)
    }

    var addBooks: AccessibilityStop? { hosted.stop(labelled: "Add Books…") }

    /// The delete button, where it is on screen.
    var deleteButton: CGRect? {
        hosted.stop(labelled: "Delete Reading Order").map(\.frame).flatMap { list.frame.intersects($0) ? $0 : nil }
    }

    /// In steps: rows are measured as they come into view, and the end moves as they are.
    func scrollToEnd() async throws {
        for _ in 0..<6 {
            let end = list.contentSize.height + list.adjustedContentInset.bottom - list.bounds.height
            list.setContentOffset(CGPoint(x: 0, y: end), animated: false)
            await hosted.settle()
        }
    }

    func scrollToTop() async {
        list.setContentOffset(CGPoint(x: 0, y: -list.adjustedContentInset.top), animated: false)
        await hosted.settle()
    }

    func close() { hosted.close() }
}
