import Foundation
import ListenupContract
import Shared
import Testing
@testable import ListenUp

private typealias Fixture = ReadingOrderEditorFixture

/// Whatever the reader does, the shared code is asked for it: one test for each request, so that none can go missing.
@Suite("Reading order edits")
struct ReadingOrderEditsTests {
    private let edits = RecordedEdits()

    private func observer(_ state: any ReadingOrderEditorUiState = Fixture.ready()) -> ReadingOrderEditorObserver {
        Fixture.observer(state, edits: edits, books: [Fixture.addBooks()])
    }

    /// `onMove` counts the destination before the row is taken out, the shared code after.
    @Test func aDrop() {
        observer().move(fromOffsets: IndexSet(integer: 0), toOffset: 3)
        #expect(edits.calls == [.move("entry-1", to: 2)])
    }

    /// The list still counts the rows it had when the drag began.
    @Test func aDropAfterABookArrivedMovesTheBookThatWasDragged() {
        let observer = observer()
        observer.isDragging = { true }
        observer.apply(Fixture.ready(rows: [SeriesOrderFixture.row(9, SeriesOrderFixture.warbreaker)] + Fixture.rows))
        observer.move(fromOffsets: IndexSet(integer: 0), toOffset: 3)
        #expect(edits.calls == [.move("entry-1", to: 3)])
        #expect(observer.rows.map(\.id) == ["entry-9", "entry-2", "entry-3", "entry-1", "entry-4"])
    }

    @Test func aDropOfABookThatWentMeanwhileAsksNothing() {
        let observer = observer()
        observer.isDragging = { true }
        observer.apply(Fixture.ready(rows: Array(Fixture.rows.dropFirst())))
        observer.move(fromOffsets: IndexSet(integer: 0), toOffset: 3)
        #expect(edits.calls.isEmpty)
    }

    @Test func theListHoldsStillUnderADraggedRowAndThenCatchesUp() async throws {
        let observer = observer()
        var isDragging = true
        observer.isDragging = { isDragging }
        observer.apply(Fixture.ready(rows: Array(Fixture.rows.dropFirst())))
        #expect(observer.rows.map(\.id) == ["entry-1", "entry-2", "entry-3", "entry-4"])
        isDragging = false
        for _ in 0..<100 where observer.rows.count == 4 { try await Task.sleep(for: .milliseconds(20)) }
        #expect(observer.rows.map(\.id) == ["entry-2", "entry-3", "entry-4"])
    }

    @Test func aDropWhereItWasAsksNothing() {
        observer().move(fromOffsets: IndexSet(integer: 1), toOffset: 2)
        #expect(edits.calls.isEmpty)
    }

    /// The name and deleting the order don't need what editing its books does.
    @Test func aServerTooOldForItLeavesTheBooksAsTheyAre() {
        let old = FeatureAvailabilityNeedsNewerServer(
            neededVersion: "0.9.21", serverVersion: "0.9.10", isAdmin: false
        )
        let observer = observer(Fixture.ready(editing: old))
        #expect(!observer.canEditBooks)
        #expect(observer.booksEditing.reason == "Needs ListenUp server 0.9.21 or newer")
        observer.typeName("Publication order")
        observer.commitName()
        #expect(edits.calls == [.commitName("Publication order")])
        observer.apply(Fixture.ready())
        #expect(observer.canEditBooks)
    }

    @Test func moveUp() {
        observer().moveUp("entry-2")
        #expect(edits.calls == [.moveUp("entry-2")])
    }

    @Test func moveDown() {
        observer().moveDown("entry-2")
        #expect(edits.calls == [.moveDown("entry-2")])
    }

    @Test func moveToTop() {
        observer().moveToTop("entry-3")
        #expect(edits.calls == [.moveToTop("entry-3")])
    }

    @Test func moveToBottom() {
        observer().moveToBottom("entry-2")
        #expect(edits.calls == [.moveToBottom("entry-2")])
    }

    @Test func remove() {
        observer().remove("entry-2")
        #expect(edits.calls == [.remove("entry-2")])
    }

    @Test func undo() {
        let observer = observer()
        let token = RemovedBookToken()
        observer.handle(ReadingOrderEditorEventRemoved(title: "Elantris", undo: token))
        observer.undoRemoval()
        #expect(edits.calls == [.undo(ObjectIdentifier(token))])
    }

    @Test func done() {
        let observer = observer()
        observer.typeName("Cosmere in order")
        observer.finish()
        #expect(edits.calls == [.finish("Cosmere in order")])
        // The field loses focus as the sheet closes.
        observer.commitName()
        #expect(edits.calls.count == 1)
    }

    @Test func leaving() {
        let observer = observer()
        observer.typeName("Cosmere in or")
        observer.leave()
        #expect(edits.calls == [.commitNameOnLeaving("Cosmere in or")])
    }

    @Test func leavingAfterDoneOrBeforeTheOrderIsReadAsksNothing() {
        let finished = observer()
        finished.handle(ReadingOrderEditorEventFinished.shared)
        finished.leave()
        observer(ReadingOrderEditorUiStateLoading.shared).leave()
        #expect(edits.calls.isEmpty)
    }

    @Test func committingTheNameOnceForEachTimeItIsTyped() {
        let observer = observer()
        observer.commitName()
        observer.typeName("Cosmere in order")
        observer.commitName()
        observer.commitName()
        #expect(edits.calls == [.commitName("Cosmere in order")])
    }

    @Test func typingOverARefusedName() {
        let observer = observer(Fixture.ready(nameError: Fixture.nameTaken))
        observer.typeName("Another")
        #expect(edits.calls == [.clearNameError])
    }

    @Test func askingToDelete() {
        observer().openDelete()
        #expect(edits.calls == [.openDelete])
    }

    @Test func decidingNotToDelete() {
        observer().dismissDelete()
        #expect(edits.calls == [.dismissDelete])
    }

    /// Asked again first: SwiftUI may have closed the question before its button ran.
    @Test func confirmingADelete() {
        observer().confirmDelete()
        #expect(edits.calls == [.openDelete, .confirmDelete])
    }

    @Test func openingTheListOfBooksShowsThem() async throws {
        let observer = observer()
        observer.openAddBooks()
        for _ in 0..<200 where observer.booksToAdd.groups.isEmpty { try await Task.sleep(for: .milliseconds(10)) }
        #expect(observer.booksToAdd.groups.count == 4)
    }

    @Test func choosingABook() {
        observer().toggleBook("lm")
        #expect(edits.calls == [.toggle("lm")])
    }

    @Test func searching() {
        observer().searchBooks("metal")
        #expect(edits.calls == [.search("metal")])
    }

    @Test func addingTheChosenBooks() {
        observer().addSelectedBooks()
        #expect(edits.calls == [.addSelected])
    }

    @Test func closingTheListOfBooksForgetsTheChoiceOnce() {
        let observer = observer()
        observer.openAddBooks()
        observer.closeAddBooks()
        observer.closeAddBooks()
        #expect(edits.calls == [.clearPicker])
    }
}
