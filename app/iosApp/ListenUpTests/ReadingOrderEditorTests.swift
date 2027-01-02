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

    /// "a" is dragged to just behind "c" while a sync changes the list under it.
    @Test(arguments: [
        (["a", "b", "c", "d"], 2), (["new", "a", "b", "c", "d"], 3), (["a", "b", "new", "c", "d"], 3),
        (["a", "b", "c", "new", "d"], 2), (["a", "c", "d"], 1), (["a", "b", "d"], 1), (["a", "d"], nil),
        (["b", "c", "d"], nil)
    ])
    func aDropDuringASyncLandsBehindTheSameBook(now: [String], landsAt: Int?) {
        let list = now.enumerated().map { index, id in
            ReadingOrderRow(id: id, number: index + 1, title: id, place: "Cosmere")
        }
        let move = rows.move(fromOffsets: IndexSet(integer: 0), toOffset: 3, in: list)
        #expect(move == landsAt.map { ReadingOrderMove(id: "a", toIndex: $0) })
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
        ReadingOrderEditorText.deleteMessage(followers, orderName: "Ultimate")
    }

    @Test func theDeleteDialogSaysWhoFollowsTheOrder() {
        let after = "stop following it. Books and progress aren't affected."
        #expect(message(OrderFollowersUiCounting.shared) == "Anyone who follows “Ultimate” will \(after)")
        #expect(message(OrderFollowersUiUnknown.shared) == "Anyone who follows “Ultimate” will \(after)")
        #expect(message(OrderFollowersUiNobody.shared)
            == "No one follows “Ultimate”. Books and progress aren't affected.")
        #expect(message(OrderFollowersUiOnlyYou.shared) == "Only you follow “Ultimate”. You'll \(after)")
        #expect(message(OrderFollowersUiOnePerson.shared) == "1 person follows “Ultimate”. They'll \(after)")
        #expect(message(OrderFollowersUiPeople(count: 3, includesYou: false))
            == "3 people follow “Ultimate”. They'll \(after)")
        #expect(message(OrderFollowersUiPeople(count: 3, includesYou: true))
            == "3 people follow “Ultimate”, you included. You'll all \(after)")
    }

    @Test func countsReadRightForOneAndForMany() {
        #expect(ReadingOrderEditorText.added(1) == "Added 1 book")
        #expect(ReadingOrderEditorText.added(2) == "Added 2 books")
        #expect(ReadingOrderEditorText.addButton(0) == "Add")
        #expect(ReadingOrderEditorText.addButton(1) == "Add (1)")
        #expect(ReadingOrderEditorText.booksHeading(12) == "In This Order · 12")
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

    // MARK: - Deleting

    @Test func theWaitForTheFollowersIsSaidOnce() {
        var spoken: [String] = []
        let observer = Fixture.observer(announce: { spoken.append($0) })
        let counting = Fixture.ready(deletion: Fixture.deletion(OrderFollowersUiCounting.shared))
        observer.apply(counting)
        observer.apply(counting)
        #expect(spoken == ["Loading"])
    }

    // MARK: - Undo

    @Test func removalsAreUndoneNewestFirst() {
        let edits = RecordedEdits()
        let observer = Fixture.observer(edits: edits)
        let (elantris, warbreaker) = (RemovedBookToken(), RemovedBookToken())
        #expect(!observer.canUndo)
        observer.handle(ReadingOrderEditorEventRemoved(title: "Elantris", undo: elantris))
        observer.handle(ReadingOrderEditorEventRemoved(title: "Warbreaker", undo: warbreaker))
        #expect(observer.undoLabel == "Undo removing Warbreaker")
        observer.undo()
        #expect(observer.undoLabel == "Undo removing Elantris")
        observer.undo()
        #expect(!observer.canUndo)
        observer.undo()
        #expect(edits.calls == [.undo(ObjectIdentifier(warbreaker)), .undo(ObjectIdentifier(elantris))])
    }

    /// An Undo that couldn't be saved: the same removal comes again, or the reader would have nothing left to tap.
    @Test func anUndoThatFailsIsOfferedAgain() {
        let observer = Fixture.observer()
        let token = RemovedBookToken()
        observer.handle(ReadingOrderEditorEventRemoved(title: "Elantris", undo: token))
        observer.undo()
        #expect(!observer.canUndo)
        observer.handle(ReadingOrderEditorEventRemoved(title: "Elantris", undo: token))
        #expect(observer.undoLabel == "Undo removing Elantris")
        // Another copy of it arriving later isn't the book put back.
        observer.apply(Fixture.ready(rows: Fixture.rows + [SeriesOrderFixture.row(
            5, SeriesOrderFixture.elantris, entryId: "other"
        )]))
        #expect(observer.reveal == nil)
    }

    /// The book comes back by a new entry, wherever it belongs now.
    @Test func aBookPutBackIsShownAndAnnouncedWhereItIs() {
        var spoken: [String] = []
        let without = [
            SeriesOrderFixture.row(1, SeriesOrderFixture.finalEmpire),
            SeriesOrderFixture.row(2, SeriesOrderFixture.warbreaker)
        ]
        let observer = Fixture.observer(Fixture.ready(rows: without), announce: { spoken.append($0) })
        observer.handle(ReadingOrderEditorEventRemoved(title: "Elantris", undo: RemovedBookToken()))
        observer.undo()
        observer.apply(Fixture.ready(rows: without))
        #expect(observer.reveal == nil)
        let returned = [without[0], SeriesOrderFixture.row(2, SeriesOrderFixture.elantris, entryId: "back")]
            + [SeriesOrderFixture.row(3, SeriesOrderFixture.warbreaker, entryId: "entry-2")]
        observer.apply(Fixture.ready(rows: returned))
        #expect(observer.reveal?.place == .row("back"))
        #expect(spoken == ["Removed Elantris", "Elantris, position 2 of 3"])
    }

    @Test func removingByPlaceLeavesOutAPlaceThatHasGone() {
        let rows = Fixture.observer().rows
        #expect(rows.rows(at: [1, 9]).map(\.id) == ["entry-2"])
        #expect([ReadingOrderRow]().rows(at: [0]).isEmpty)
    }

    // MARK: - Done

    /// Done closes when the shared code says the name is saved, and not before.
    @Test func doneWaitsToHearThatTheNameIsSaved() {
        let observer = Fixture.observer()
        observer.typeName("Cosmere in order")
        observer.finish()
        observer.apply(Fixture.ready(name: "Cosmere in order"))
        #expect(!observer.didFinish)
        observer.handle(ReadingOrderEditorEventFinished.shared)
        #expect(observer.didFinish)
    }

    /// Closing over a refusal would leave the reader believing the new name was saved.
    @Test func aRefusedNameKeepsTheEditorOpenHoweverOftenDoneIsPressed() {
        let observer = Fixture.observer()
        observer.typeName("In-world chronology")
        observer.finish()
        observer.apply(Fixture.ready(nameError: Fixture.nameTaken))
        observer.finish()
        #expect(!observer.didFinish)
        #expect(observer.name.text == "In-world chronology")
        #expect(observer.nameError == "This series already has a reading order with that name.")
    }

    /// The name may be out of sight, so every press answers, the same refusal included.
    @Test func everyRefusedDoneGoesToTheNameAndSaysWhy() {
        var spoken: [String] = []
        let observer = Fixture.observer(announce: { spoken.append($0) })
        let reason = "This series already has a reading order with that name."
        observer.typeName("In-world chronology")
        observer.finish()
        #expect(observer.reveal == nil)
        observer.apply(Fixture.ready(nameError: Fixture.nameTaken))
        #expect(observer.reveal == ReadingOrderReveal(place: .name, count: 1))
        #expect(spoken == [reason])
        observer.finish()
        #expect(observer.reveal == ReadingOrderReveal(place: .name, count: 2))
        #expect(spoken == [reason, reason])
        // A new name is on its way; the old refusal says nothing about it.
        observer.typeName("Chronology")
        observer.finish()
        #expect(observer.reveal?.count == 2)
    }

    /// Refused on leaving the field, the reader is already there.
    @Test func aNameRefusedWithoutDoneDoesNotMoveTheList() {
        let observer = Fixture.observer()
        observer.apply(Fixture.ready(nameError: Fixture.nameTaken))
        #expect(observer.reveal == nil)
    }

    /// The shared code has no order to finish then, and says nothing.
    @Test func doneClosesAtOnceWhileThereIsNothingToSave() {
        let loading = Fixture.observer(ReadingOrderEditorUiStateLoading.shared)
        loading.finish()
        #expect(loading.didFinish)
        let deletion = Fixture.deletion(OrderFollowersUiOnlyYou.shared, isDeleting: true)
        let deleting = Fixture.observer(Fixture.ready(deletion: deletion))
        deleting.finish()
        #expect(deleting.didFinish)
    }

    // MARK: - Deleting

    @Test func theDialogGivesWayToAVisibleDeletingState() {
        let observer = Fixture.observer(Fixture.ready(
            deletion: Fixture.deletion(OrderFollowersUiPeople(count: 3, includesYou: true))
        ))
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

    /// The app says why it failed, and the question is gone. Someone else's delete afterwards isn't the reader's.
    @Test func aDeleteThatFailsReturnsToTheEditor() {
        var spoken: [String] = []
        let deletion = Fixture.deletion(OrderFollowersUiOnlyYou.shared, isDeleting: true)
        let observer = Fixture.observer(Fixture.ready(deletion: deletion), announce: { spoken.append($0) })
        observer.apply(Fixture.ready())
        #expect(!observer.isDeleting)
        #expect(!observer.isConfirmingDelete)
        #expect(!observer.didFinish)
        observer.apply(ReadingOrderEditorUiStateGone.shared)
        #expect(spoken.isEmpty)
    }

    /// An open dialog keeps the sentence it opened with, so the question waits for the count.
    @Test func theQuestionWaitsForTheFollowerCount() {
        let observer = Fixture.observer()
        observer.apply(Fixture.ready(deletion: Fixture.deletion(OrderFollowersUiCounting.shared)))
        #expect(observer.isCountingFollowers)
        #expect(!observer.isConfirmingDelete)
        observer.apply(Fixture.ready(deletion: Fixture.deletion(OrderFollowersUiOnlyYou.shared)))
        #expect(!observer.isCountingFollowers)
        #expect(observer.isConfirmingDelete)
    }

    /// No answer is an answer: online or off, the question is asked without a number.
    @Test func withNoCountToWaitForTheQuestionOpensAtOnce() {
        let unknown = Fixture.deletion(OrderFollowersUiUnknown.shared)
        #expect(Fixture.observer(Fixture.ready(deletion: unknown)).isConfirmingDelete)
        #expect(Fixture.observer(Fixture.ready(isOnline: false, deletion: unknown)).isConfirmingDelete)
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
        let edits = RecordedEdits()
        let observer = Fixture.observer(edits: edits)
        observer.openAddBooks()
        #expect(observer.isAddingBooks)
        observer.handle(ReadingOrderEditorEventBooksAdded(count: 1))
        #expect(!observer.isAddingBooks)
        // Those that couldn't be added are chosen again, and stay so.
        #expect(edits.calls.isEmpty)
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
