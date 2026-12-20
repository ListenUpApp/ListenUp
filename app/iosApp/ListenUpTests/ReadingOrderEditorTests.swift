import Foundation
import ListenupContract
import Shared
import SwiftUI
import Testing
@testable import ListenUp

private typealias Fixture = ReadingOrderEditorFixture

/// Where `onMove`'s destination lands, and who hears VoiceOver's focus next. Pure.
@Suite("Reading order rows")
struct ReadingOrderRowsTests {
    private let rows = ["a", "b", "c", "d"].enumerated().map { index, id in
        ReadingOrderRow(id: id, number: index + 1, title: id, place: "Cosmere")
    }

    /// SwiftUI counts the destination with the row still in place; the shared code counts with it taken out.
    @Test(arguments: [(0, 2, 1), (0, 4, 3), (2, 4, 3), (3, 0, 0), (2, 1, 1)])
    func aDropLandsWhereTheListShowsIt(from: Int, destination: Int, landsAt: Int) throws {
        let move = try #require(rows.move(fromOffsets: IndexSet(integer: from), toOffset: destination))
        #expect(move.id == rows[from].id)
        #expect(move.toIndex == landsAt)
        var expected = rows.map(\.id)
        expected.move(fromOffsets: IndexSet(integer: from), toOffset: destination)
        let moved = rows.applying(move)
        #expect(moved.map(\.id) == expected)
        #expect(moved.map(\.number) == [1, 2, 3, 4])
    }

    @Test(arguments: [(1, 1), (1, 2)])
    func aDropWhereTheRowAlreadyIsMovesNothing(from: Int, destination: Int) {
        #expect(rows.move(fromOffsets: IndexSet(integer: from), toOffset: destination) == nil)
    }

    @Test func afterARemovalFocusGoesToTheNextRowThenThePreviousThenAddBooks() {
        #expect(rows.focusAfterRemoving("b") == .row("c"))
        #expect(rows.focusAfterRemoving("d") == .row("c"))
        #expect([rows[0]].focusAfterRemoving("a") == .addBooks)
    }
}

/// The name field's text: the screen's own until it is committed.
@Suite("Reading order name draft")
struct ReadingOrderNameDraftTests {
    private func draft(_ name: String = "Ultimate") -> ReadingOrderNameDraft {
        var draft = ReadingOrderNameDraft()
        draft.saved(name)
        return draft
    }

    @Test func anUntouchedNameHasNothingToCommit() {
        var draft = draft()
        #expect(draft.text == "Ultimate")
        #expect(draft.commit() == nil)
    }

    @Test func aTypedNameCommitsOnceHoweverOftenItIsAsked() {
        var draft = draft()
        draft.type("Penultimate")
        #expect(draft.commit() == "Penultimate")
        #expect(draft.commit() == nil)
    }

    /// Refused, changed and changed back: the reader is asking again.
    @Test func typingAgainCommitsAgain() {
        var draft = draft()
        draft.type("Taken")
        _ = draft.commit()
        draft.type("Taken!")
        draft.type("Taken")
        #expect(draft.commit() == "Taken")
    }

    @Test func theFieldStartsAgainOnlyWhenTheSavedNameChanges() {
        var draft = draft()
        draft.type("Half a na")
        draft.saved("Ultimate")
        #expect(draft.text == "Half a na")
        draft.saved("Renamed elsewhere")
        #expect(draft.text == "Renamed elsewhere")
        #expect(draft.commit() == nil)
    }
}

/// Every sentence of the editor, word for word.
@Suite("Reading order editor text")
struct ReadingOrderEditorTextTests {
    private func message(_ followers: any OrderFollowersUi) -> String {
        ReadingOrderEditorText.deleteMessage(followers, orderName: "Ultimate", seriesName: "Cosmere")
    }

    @Test func theDeleteDialogSaysWhoFollowsTheOrder() {
        let after = "go back to Series Order for Cosmere. Books and progress aren't affected."
        #expect(message(OrderFollowersUiUnknown.shared) == "Anyone who follows “Ultimate” will \(after)")
        #expect(message(OrderFollowersUiNobody.shared)
            == "No one follows “Ultimate”. Books and progress aren't affected.")
        #expect(message(OrderFollowersUiOnlyYou.shared) == "Only you follow “Ultimate”. You'll \(after)")
        #expect(message(OrderFollowersUiOnePerson.shared) == "1 person follows “Ultimate”. They'll \(after)")
        #expect(message(OrderFollowersUiPeople(count: 3, includesYou: false))
            == "3 people follow “Ultimate”. They'll \(after)")
        #expect(message(OrderFollowersUiPeople(count: 3, includesYou: true))
            == "3 people follow “Ultimate”, you included. They'll \(after)")
    }

    @Test func countsReadRightForOneAndForMany() {
        #expect(ReadingOrderEditorText.added(1) == "Added 1 book")
        #expect(ReadingOrderEditorText.added(2) == "Added 2 books")
        #expect(ReadingOrderEditorText.addButton(0) == "Add")
        #expect(ReadingOrderEditorText.addButton(1) == "Add (1)")
        #expect(ReadingOrderEditorText.booksHeading(12) == "Books · 12")
        #expect(ReadingOrderEditorText.newBooks(1, in: "Cosmere") == "1 new book in Cosmere isn't in this order")
        #expect(ReadingOrderEditorText.newBooks(2, in: "Cosmere") == "2 new books in Cosmere aren't in this order")
        #expect(ReadingOrderEditorText.addNewBooks(1) == "Add It")
        #expect(ReadingOrderEditorText.addNewBooks(2) == "Add Them")
    }
}

@Suite("Reading order editor")
struct ReadingOrderEditorObserverTests {
    @Test func theOrderIsShownWithEachBooksPlace() {
        let observer = Fixture.observer()
        #expect(!observer.isLoading)
        #expect(observer.name.text == "Ultimate Read Order")
        #expect(observer.seriesName == "Cosmere")
        #expect(observer.rows.map(\.number) == [1, 2, 3, 4])
        #expect(observer.rows.map(\.place)
            == ["Elantris", "Mistborn Era 1 · Book 1", "Mistborn Era 1 · Book 3", "Also in Cosmere"])
        #expect(observer.isOnline)
        #expect(!observer.didFinish)
    }

    /// Keyed by place: an order may hold a book twice.
    @Test func aBookHeldTwiceIsTwoRows() {
        let twice = [Fixture.rows[0], SeriesOrderFixture.row(2, SeriesOrderFixture.elantris, entryId: "again")]
        #expect(Fixture.observer(Fixture.ready(rows: twice)).rows.map(\.id) == ["entry-1", "again"])
    }

    @Test func anOrderThatIsGoneClosesTheEditor() {
        let observer = Fixture.observer()
        observer.apply(ReadingOrderEditorUiStateGone.shared)
        #expect(observer.didFinish)
    }

    @Test func aDroppedRowStaysWhereItWasDropped() {
        let observer = Fixture.observer()
        observer.move(fromOffsets: IndexSet(integer: 0), toOffset: 3)
        #expect(observer.rows.map(\.id) == ["entry-2", "entry-3", "entry-1", "entry-4"])
        #expect(observer.rows.map(\.number) == [1, 2, 3, 4])
    }

    // MARK: - Announcements

    @Test func whatHappenedIsAnnounced() {
        var spoken: [String] = []
        let observer = Fixture.observer(announce: { spoken.append($0) })
        observer.handle(ReadingOrderEditorEventMoved(title: "The Final Empire", position: 2, total: 12))
        observer.handle(ReadingOrderEditorEventRemoved(title: "Elantris", undo: RemovedBookToken()))
        observer.handle(ReadingOrderEditorEventBooksAdded(count: 2))
        observer.handle(ReadingOrderEditorEventDeleted(orderName: "Ultimate"))
        #expect(spoken == [
            "The Final Empire, position 2 of 12", "Removed Elantris", "Added 2 books", "Deleted Ultimate"
        ])
    }

    @Test func aRefusedNameIsShownAndAnnouncedOnce() {
        var spoken: [String] = []
        let observer = Fixture.observer(announce: { spoken.append($0) })
        observer.apply(Fixture.ready(nameError: Fixture.nameTaken))
        observer.apply(Fixture.ready(nameError: Fixture.nameTaken, isOnline: false))
        #expect(observer.nameError == "This series already has a reading order with that name.")
        #expect(spoken == ["This series already has a reading order with that name."])
    }

    // MARK: - Undo

    @Test func removalsAreUndoneNewestFirst() {
        let observer = Fixture.observer()
        #expect(!observer.canUndo)
        observer.handle(ReadingOrderEditorEventRemoved(title: "Elantris", undo: RemovedBookToken()))
        observer.handle(ReadingOrderEditorEventRemoved(title: "Warbreaker", undo: RemovedBookToken()))
        #expect(observer.undoRemoval() == "Warbreaker")
        #expect(observer.canUndo)
        #expect(observer.undoRemoval() == "Elantris")
        #expect(!observer.canUndo)
        #expect(observer.undoRemoval() == nil)
    }

    // MARK: - Done

    @Test func doneClosesAtOnceWhenTheNameIsUntouched() {
        let observer = Fixture.observer()
        observer.finish()
        #expect(observer.didFinish)
    }

    @Test func doneWaitsForATypedNameToBeSaved() {
        let observer = Fixture.observer()
        observer.typeName("Cosmere in order")
        observer.finish()
        #expect(!observer.didFinish)
        observer.apply(Fixture.ready(name: "Cosmere in order"))
        #expect(observer.didFinish)
    }

    /// Closing over a refusal would leave the reader believing the new name was saved.
    @Test func doneStaysOpenWhenTheNameIsRefusedThenClosesOnTheNextPress() {
        let observer = Fixture.observer()
        observer.typeName("In-world chronology")
        observer.finish()
        observer.apply(Fixture.ready(nameError: Fixture.nameTaken))
        #expect(!observer.didFinish)
        #expect(observer.name.text == "In-world chronology")
        observer.finish()
        #expect(observer.didFinish)
    }

    @Test func doneClosesEvenIfNothingAnswers() async throws {
        let observer = Fixture.observer()
        observer.typeName("  Ultimate Read Order  ")
        observer.finish()
        for _ in 0..<300 where !observer.didFinish { try await Task.sleep(for: .milliseconds(10)) }
        #expect(observer.didFinish)
    }

    // MARK: - Deleting

    @Test func theDialogGivesWayToAVisibleDeletingState() {
        let observer = Fixture.observer(Fixture.ready(
            deletion: Fixture.deletion(OrderFollowersUiPeople(count: 3, includesYou: true))
        ))
        #expect(observer.deletion?.isDeleting == false)
        #expect(observer.deletion?.message.hasPrefix("3 people follow “Ultimate Read Order”, you included.") == true)
        #expect(observer.isConfirmingDelete)
        observer.apply(Fixture.ready(deletion: Fixture.deletion(OrderFollowersUiUnknown.shared, isDeleting: true)))
        #expect(!observer.isConfirmingDelete)
        #expect(observer.isDeleting)
        observer.apply(Fixture.ready())
        #expect(!observer.isDeleting)
    }

    /// The sheet may close before the news of the delete comes, and take its observer with it.
    @Test func aDeleteIsAnnouncedOnceThoughTheSheetMayCloseFirst() {
        var spoken: [String] = []
        let observer = Fixture.observer(announce: { spoken.append($0) })
        observer.apply(Fixture.ready(deletion: Fixture.deletion(OrderFollowersUiOnlyYou.shared, isDeleting: true)))
        observer.apply(ReadingOrderEditorUiStateGone.shared)
        #expect(spoken == ["Deleted Ultimate Read Order"])
        observer.handle(ReadingOrderEditorEventDeleted(orderName: "Ultimate Read Order"))
        #expect(spoken.count == 1)
    }

    @Test func anOrderDeletedElsewhereIsNotAnnouncedAsTheReadersOwnDelete() {
        var spoken: [String] = []
        let observer = Fixture.observer(announce: { spoken.append($0) })
        observer.apply(ReadingOrderEditorUiStateGone.shared)
        #expect(spoken.isEmpty)
    }

    /// The app has already said why it failed; asking again over that would be a second dialog.
    @Test func aDeleteThatFailsReturnsToTheEditorWithoutAskingAgain() {
        let deletion = Fixture.deletion(OrderFollowersUiOnlyYou.shared, isDeleting: true)
        let observer = Fixture.observer(Fixture.ready(deletion: deletion))
        observer.apply(Fixture.ready(deletion: Fixture.deletion(OrderFollowersUiOnlyYou.shared)))
        #expect(!observer.isDeleting)
        #expect(!observer.isConfirmingDelete)
    }

    /// An open dialog keeps the sentence it opened with, so the question waits for the count that is on its way.
    @Test func theQuestionWaitsForTheFollowerCount() {
        let observer = Fixture.observer()
        observer.apply(Fixture.ready(deletion: Fixture.deletion(OrderFollowersUiUnknown.shared)))
        #expect(!observer.isConfirmingDelete)
        observer.apply(Fixture.ready(deletion: Fixture.deletion(OrderFollowersUiOnlyYou.shared)))
        #expect(observer.isConfirmingDelete)
    }

    @Test func offlineNoCountIsComingSoTheQuestionOpensAtOnce() {
        let unknown = Fixture.deletion(OrderFollowersUiUnknown.shared)
        #expect(Fixture.observer(Fixture.ready(isOnline: false, deletion: unknown)).isConfirmingDelete)
    }

    @Test func theQuestionOpensEvenIfTheCountNeverComes() async throws {
        let unknown = Fixture.deletion(OrderFollowersUiUnknown.shared)
        let observer = Fixture.observer(Fixture.ready(deletion: unknown))
        for _ in 0..<300 where !observer.isConfirmingDelete { try await Task.sleep(for: .milliseconds(10)) }
        #expect(observer.isConfirmingDelete)
        observer.apply(Fixture.ready())
        #expect(!observer.isConfirmingDelete)
        observer.apply(Fixture.ready(deletion: unknown))
        #expect(!observer.isConfirmingDelete)
    }

    // MARK: - Adding books

    @Test func theBooksToAddAreGroupedAndSayWhereTheyStand() {
        let list = AddBooksList(Fixture.addBooks())
        #expect(list.groups.map(\.title) == [
            "Mistborn › Mistborn Era 1", "Mistborn › Mistborn Era 2", "The Stormlight Archive", "Also in Cosmere"
        ])
        #expect(list.groups[0].books.map(\.detail) == ["In the order · 2", "Book 3.5 · added at the end"])
        #expect(list.groups[0].books.map(\.isInOrder) == [true, false])
        #expect(list.groups[0].books.map(\.isSelected) == [false, true])
        #expect(list.groups[3].books[0].detail == nil)
        #expect(list.selectedCount == 1)
        #expect(!list.hasNoMatches)
    }

    @Test func aSeriesWithoutSubSeriesHasNoHeading() {
        #expect(AddBooksList(Fixture.addBooks([Fixture.group([], [Fixture.book("a", "A")])])).groups[0].title == nil)
    }

    @Test func aSearchThatFindsNothingSaysSo() {
        #expect(AddBooksList(Fixture.addBooks([], query: "zzz")).hasNoMatches)
        #expect(!AddBooksList(AddBooksUiStateLoading.shared).hasNoMatches)
    }

    @Test func addingTheBooksClosesTheList() {
        let observer = Fixture.observer()
        observer.openAddBooks()
        #expect(observer.isAddingBooks)
        observer.handle(ReadingOrderEditorEventBooksAdded(count: 1))
        #expect(!observer.isAddingBooks)
    }

    /// Every book chosen had come into the order some other way meanwhile.
    @Test func addingNothingClosesTheListInSilence() {
        var spoken: [String] = []
        let observer = Fixture.observer(announce: { spoken.append($0) })
        observer.openAddBooks()
        observer.handle(ReadingOrderEditorEventBooksAdded(count: 0))
        #expect(!observer.isAddingBooks)
        #expect(spoken.isEmpty)
    }

    /// A book's own number comes before "Also in", as on the series page.
    @Test func aNumberedBookTheSeriesAlsoHoldsShowsItsNumber() {
        let rows = [SeriesOrderFixture.row(
            1, SeriesOrderFixture.warbreaker, series: "Cosmere", isAlsoIn: true, sequence: "3"
        )]
        #expect(Fixture.observer(Fixture.ready(rows: rows)).rows.map(\.place) == ["Cosmere · Book 3"])
    }
}
