import Foundation
import ListenupContract
import Shared
import Testing
@testable import ListenUp

private typealias Fixture = PartChooserFixture

/// The chapter chooser over what the shared code says: opening, choosing, and what is said and brought into view.
@Suite("Part chooser")
struct PartChooserTests {
    private let rig = ChooserRig()
    private var chooser: PartChooserObserver { rig.chooser }

    private func open(_ state: PartChooserUiStateChapters = Fixture.chapters()) {
        chooser.apply(PartChooserUiStateLoading.shared)
        chooser.apply(state)
    }

    // MARK: - Opening and closing

    @Test func itOpensAtOnceAndFillsWhenTheChaptersAreRead() {
        chooser.openForRow("entry-2")
        #expect(rig.asked == [.openForRow("entry-2")])
        #expect(!chooser.isOpen)
        chooser.apply(PartChooserUiStateLoading.shared)
        #expect(chooser.isOpen)
        #expect(chooser.chapters == nil)
        chooser.apply(Fixture.chapters())
        #expect(chooser.chapters?.chapters.map(\.title) == Fixture.titles)
        #expect(chooser.chapterTotal == 6)
    }

    /// A state sent before the close can arrive after it.
    @Test func goingBackClosesItAndALateStateDoesNotOpenItAgain() {
        open()
        chooser.close()
        #expect(!chooser.isOpen)
        #expect(chooser.chapters != nil, "the page keeps its content while it slides away")
        chooser.apply(Fixture.chapters(first: 4))
        #expect(!chooser.isOpen)
        chooser.apply(PartChooserUiStateClosed.shared)
        chooser.close()
        #expect(rig.asked == [.close])
        chooser.apply(PartChooserUiStateLoading.shared)
        #expect(chooser.isOpen)
    }

    @Test func openedAgainItStartsAfresh() {
        open(Fixture.chapters(first: 4, last: 6, name: "Mine"))
        chooser.apply(PartChooserUiStateClosed.shared)
        chooser.apply(PartChooserUiStateLoading.shared)
        #expect(chooser.chapters == nil)
        #expect(chooser.name.text.isEmpty)
    }

    @Test func doneAsksOnceAndTheSharedCodeCloses() {
        open(Fixture.chapters(first: 4))
        chooser.finish()
        #expect(rig.asked == [.done])
        #expect(chooser.isOpen)
        chooser.apply(PartChooserUiStateClosed.shared)
        #expect(!chooser.isOpen)
    }

    // MARK: - Choosing

    /// One chapter is a part: Add works after the first tap, and the next tap chooses the last.
    @Test func oneChapterIsEnough() throws {
        open()
        let page = try #require(chooser.chapters)
        #expect(!page.canFinish)
        chooser.pick(page.chapters[4])
        #expect(rig.asked == [.pick(4)])
        chooser.apply(Fixture.chapters(first: 4, marker: PartEnd.Last))
        let chosen = try #require(chooser.chapters)
        #expect(chosen.canFinish)
        #expect(chosen.marker == .last)
        #expect(chosen.ends(at: chosen.chapters[4]) == [.first])
        #expect(chooser.name.text == "Low Water")
    }

    @Test func eachChoiceIsSaidOnce() throws {
        open()
        let page = try #require(chooser.chapters)
        chooser.pick(page.chapters[4])
        chooser.apply(Fixture.chapters(first: 4, marker: PartEnd.Last))
        chooser.apply(Fixture.chapters(first: 4, marker: PartEnd.Last, name: "Low"))
        chooser.pick(page.chapters[6])
        chooser.apply(Fixture.chapters(first: 4, last: 6, marker: PartEnd.Last))
        #expect(rig.spoken == [
            "Low Water. 1 chapter, 46 minutes.", "Low Water to Spring Tide. 3 chapters, 2 hours 18 minutes."
        ])
        // The list stays where the reader tapped it.
        #expect(chooser.reveal == nil)
    }

    /// The shared code ends the search with the choice, and the whole list opens at the chapter.
    @Test func choosingFromASearchClosesItAndShowsTheChapterInTheWholeList() throws {
        open()
        chooser.search("tide")
        chooser.apply(Fixture.chapters(query: "tide", shown: [6]))
        #expect(chooser.chapterTotal == 6)
        let found = try #require(chooser.chapters?.chapters.first)
        chooser.pick(found)
        #expect(chooser.query.text.isEmpty)
        #expect(chooser.reveal == nil)
        chooser.apply(Fixture.chapters(first: 6, marker: PartEnd.Last))
        #expect(chooser.reveal == ChapterReveal(chapterId: 6, takesFocus: true, count: 1))
        #expect(rig.asked == [.search("tide"), .pick(6)])
    }

    @Test func anEndGoesToItsChapterEachTime() {
        open(Fixture.chapters(first: 4, last: 6, marker: PartEnd.Last))
        // A part that has chapters opens at them, without taking VoiceOver from the top of the page.
        #expect(chooser.reveal == ChapterReveal(chapterId: 4, takesFocus: false, count: 1))
        chooser.choose(.last)
        #expect(chooser.reveal == ChapterReveal(chapterId: 6, takesFocus: true, count: 2))
        chooser.choose(.last)
        #expect(chooser.reveal?.count == 3)
        #expect(rig.asked == [.marker(.last), .marker(.last)])
    }

    @Test func anEndWithoutAChapterOnlyTakesTheNextTap() {
        open()
        chooser.choose(.last)
        #expect(rig.asked == [.marker(.last)])
        #expect(chooser.reveal == nil)
    }

    // MARK: - What leaving would lose

    @Test func leavingLosesNothingUntilSomethingIsChosen() {
        open()
        #expect(!chooser.hasChanges)
        chooser.choose(.last)
        chooser.search("tide")
        #expect(!chooser.hasChanges)
        chooser.apply(Fixture.chapters(first: 4, marker: PartEnd.Last))
        #expect(chooser.hasChanges)
        chooser.apply(PartChooserUiStateClosed.shared)
        #expect(!chooser.hasChanges)
        open()
        #expect(!chooser.hasChanges)
    }

    /// A part opened to change it has chapters and a name already.
    @Test func aPartIsChangedByOtherChaptersOrAnotherName() {
        open(Fixture.chapters(first: 4, last: 6, marker: PartEnd.Last, purpose: PartChooserPurpose.Change))
        #expect(!chooser.hasChanges)
        chooser.typeName("Low Tide")
        #expect(chooser.hasChanges)
        chooser.typeName("Low Water")
        #expect(!chooser.hasChanges)
        chooser.apply(Fixture.chapters(first: 4, last: 5, marker: PartEnd.Last, purpose: PartChooserPurpose.Change))
        #expect(chooser.hasChanges)
    }

    // MARK: - The name

    /// What is typed stays, though older texts are still on their way back.
    @Test func typingIsNotUndoneByAnOlderEcho() {
        open(Fixture.chapters(first: 4))
        chooser.typeName("L")
        chooser.typeName("Lo")
        chooser.apply(Fixture.chapters(first: 4, name: "L"))
        #expect(chooser.name.text == "Lo")
        chooser.apply(Fixture.chapters(first: 4, name: "Lo"))
        #expect(chooser.name.text == "Lo")
        #expect(rig.asked == [.rename("L"), .rename("Lo")])
    }

    @Test func theSuggestedNameFollowsTheFirstChapterUntilOneIsTyped() {
        open(Fixture.chapters(first: 4))
        #expect(chooser.name.text == "Low Water")
        chooser.apply(Fixture.chapters(first: 1))
        #expect(chooser.name.text == "The Ferryman")
        #expect(rig.asked.isEmpty)
    }

    @Test func aNameThatIsTooLongStaysAndSaysSoOnce() {
        let long = String(repeating: "a", count: 201)
        open(Fixture.chapters(first: 4))
        chooser.typeName(long)
        chooser.apply(Fixture.chapters(first: 4, name: long, isNameTooLong: true))
        chooser.apply(Fixture.chapters(first: 4, last: 6, name: long, isNameTooLong: true))
        #expect(chooser.name.text == long)
        #expect(chooser.chapters?.isNameTooLong == true && chooser.chapters?.canFinish == false)
        #expect(rig.asked == [.rename(long)])
        #expect(rig.spoken == ["Use 200 characters or fewer."])
    }
}

/// Every sentence of the chooser, word for word.
@Suite("Part chooser text")
struct PartChooserTextTests {
    private func page(_ state: PartChooserUiStateChapters) -> PartChapters { PartChapters(state) }

    @Test func theButtonSaysWhatItDoes() {
        #expect(PartChooserText.finish(.add) == "Add")
        #expect(PartChooserText.finish(.use) == "Use")
        #expect(PartChooserText.finish(.change) == "Save")
        #expect(page(Fixture.chapters(purpose: PartChooserPurpose.Use)).task == .use)
        #expect(page(Fixture.chapters(purpose: PartChooserPurpose.Change)).task == .change)
    }

    @Test func aChapterSaysItsNumberAndLength() {
        let chapters = page(Fixture.chapters()).chapters
        #expect(PartChooserText.detail(chapters[4]) == "Ch\u{00A0}4 · 46m")
        #expect(PartChooserText.detail(chapters[0]) == "46m")
        #expect(PartChooserText.spoken(chapters[4], total: 6) == "Low Water. Chapter 4 of 6, 46 minutes.")
        #expect(PartChooserText.spoken(chapters[0], total: 6) == "Foreword, 46 minutes")
    }

    @Test func theEndsSayWhatIsChosenAndWhatIsNext() {
        let none = page(Fixture.chapters())
        #expect(PartChooserText.value(of: .first, in: none) == "Choose One")
        #expect(PartChooserText.value(of: .last, in: none) == "Not Chosen")
        #expect(PartChooserText.summary(none) == "Tap the chapter it starts with")
        let one = page(Fixture.chapters(first: 4, marker: PartEnd.Last))
        #expect(PartChooserText.value(of: .first, in: one) == "4 · Low Water")
        #expect(PartChooserText.value(of: .last, in: one) == "Choose One")
        #expect(PartChooserText.summary(one) == "Tap the chapter it ends with")
        let both = page(Fixture.chapters(first: 4, last: 6, marker: PartEnd.Last))
        #expect(PartChooserText.value(of: .last, in: both) == "6 · Spring Tide")
        #expect(PartChooserText.summary(both) == "3 chapters · 2h 18m")
        #expect(PartChooserText.value(of: .first, in: page(Fixture.chapters(first: 0))) == "Foreword")
    }

    @Test func sharedChaptersAreSaidAndFine() {
        func line(_ chapters: ChapterRange?) -> String? {
            PartChooserText.overlap([PartOverlap(partName: "High Water", chapters: chapters)])
        }
        #expect(line(ChapterRange(first: 4, last: 4, label: "4"))
            == "Chapter 4 is also in High Water. That’s fine.")
        #expect(line(ChapterRange(first: 4, last: 6, label: "4–6"))
            == "Chapters 4 to 6 are also in High Water. That’s fine.")
        #expect(line(nil) == "Some of these chapters are also in High Water. That’s fine.")
    }

    @Test func severalOverlapsAreOneLineThatCountsThoseItDoesNotName() {
        let chapters = ChapterRange(first: 4, last: 4, label: "4")
        let overlaps = ["High Water", "Neap Tide", "Lucky Tom", "The Weir"]
            .map { PartOverlap(partName: $0, chapters: chapters) }
        #expect(PartChooserText.overlap([]) == nil)
        #expect(PartChooserText.overlap(Array(overlaps.prefix(2)))
            == "Some of these chapters are also in High Water and Neap Tide. That’s fine.")
        #expect(PartChooserText.overlap(overlaps)
            == "Some of these chapters are also in High Water, Neap Tide and 2 more. That’s fine.")
    }

    @Test func whatWasAddedIsNamedOrCounted() {
        #expect(PartChooserText.added(partNames: ["Low Water"], bookCount: 0) == "Added Low Water")
        #expect(PartChooserText.added(partNames: ["Low Water", "The Ferryman"], bookCount: 0) == "Added 2 parts")
        #expect(PartChooserText.added(partNames: ["Low Water"], bookCount: 2) == "Added 3 to the order")
    }
}

/// Parts of books in the editor: their rows, the ways to the chooser, and taking them back.
@Suite("Reading order parts")
struct ReadingOrderPartsTests {
    private let rows = [
        SeriesOrderFixture.row(1, SeriesOrderFixture.elantris, series: "Elantris"),
        Fixture.row(2),
        SeriesOrderFixture.row(3, libraryBook("low", title: Fixture.book), series: "Tidewater")
    ]

    private func observer(
        edits: RecordedEdits = RecordedEdits(),
        partsSupport: any FeatureAvailability = FeatureAvailabilityAvailable.shared,
        announce: @escaping @MainActor (String) -> Void = { _ in }
    ) -> ReadingOrderEditorObserver {
        ReadingOrderEditorFixture.observer(
            ReadingOrderEditorFixture.ready(
                rows: rows, partsSupport: partsSupport, dividable: [BookId(value: "low")]
            ),
            edits: edits, announce: announce
        )
    }

    @Test func aPartGoesByItsNameAndSaysWhereItIsFrom() {
        let rows = observer().rows
        #expect(rows.map(\.title) == ["Elantris", "Low Water", Fixture.book])
        #expect(rows[1].place == "from \(Fixture.book) · Ch\u{00A0}4–6")
        #expect(rows[1].spokenPlace == "from \(Fixture.book), chapters 4 to 6")
        #expect(rows.map(\.isPart) == [false, true, false])
        // A book of one chapter has no part to choose.
        #expect(rows.map(\.offersPart) == [false, false, true])
        #expect(!rows[1].hasLostChapters)
    }

    @Test func aPartOfOneChapterAndOtherPlaces() {
        func place(_ note: (any EntryNote)?, _ part: OrderedPartUi?) -> OrderedBookRow {
            SeriesOrderFixture.row(1, SeriesOrderFixture.elantris, series: "Tidewater", part: part, note: note)
        }
        let one = place(EntryNotePartOfTheBook.shared, Fixture.part(first: 4, last: 4))
        #expect(SeriesOrderText.place(of: one) == "Part of the book · Ch\u{00A0}4")
        #expect(SeriesOrderText.spokenPlace(of: one) == "Part of the book, chapter 4")
        let guest = place(EntryNoteOtherSeries(seriesName: "Harbour Lights", sequenceLabel: "2"), nil)
        #expect(SeriesOrderText.place(of: guest) == "Harbour Lights · Book 2")
        #expect(SeriesOrderText.spokenPlace(of: guest) == nil)
        #expect(SeriesOrderText.place(of: place(EntryNoteOutsideThisSeries.shared, nil)) == "Outside this series")
        #expect(SeriesOrderText.place(of: place(nil, nil)) == "Tidewater")
    }

    /// A dropped row keeps all there is to know of it.
    @Test func aMovedPartIsStillAPart() throws {
        let rows = observer().rows
        let move = try #require(rows.move(fromOffsets: IndexSet(integer: 1), toOffset: 0))
        let moved = rows.applying(move)
        #expect(moved[0].isPart && moved[0].number == 1)
        #expect(moved[0].spokenPlace == rows[1].spokenPlace)
    }

    @Test func partsNeedAServerThatTakesThem() {
        let old = FeatureAvailabilityNeedsNewerServer(
            neededVersion: "0.9.22", serverVersion: "0.9.21", isAdmin: false
        )
        #expect(observer().canEditParts)
        let editor = observer(partsSupport: old)
        #expect(!editor.canEditParts)
        #expect(editor.canEditBooks)
    }

    // MARK: - Undo

    @Test func addedPartsAreSaidAndCanBeTakenBack() {
        var spoken: [String] = []
        let edits = RecordedEdits()
        let editor = observer(edits: edits, announce: { spoken.append($0) })
        let token = PartsAddedToken()
        editor.handle(PartsAdded(names: ["Low Water"], bookCount: 0, undo: token))
        #expect(spoken == ["Added Low Water"])
        #expect(editor.undoLabel == "Undo: added Low Water")
        editor.undo()
        #expect(!editor.canUndo)
        #expect(edits.calls == [.undoParts(ObjectIdentifier(token))])
        // It couldn't be saved: the same parts come again, to be taken back again.
        editor.handle(PartsAdded(names: ["Low Water"], bookCount: 0, undo: token))
        #expect(editor.canUndo)
    }

    @Test func undoSaysWhatItTakesBack() {
        #expect(ReadingOrderEditorText.undoAdding(partNames: ["A", "B"], bookCount: 0) == "Undo: added 2 parts")
        #expect(ReadingOrderEditorText.undoAdding(partNames: ["A"], bookCount: 2) == "Undo: added 3 to the order")
    }

    /// Whatever was done last is taken back first.
    @Test func removalsAndAdditionsAreUndoneNewestFirst() {
        let edits = RecordedEdits()
        let editor = observer(edits: edits)
        let (removed, added) = (RemovedBookToken(), PartsAddedToken())
        editor.handle(PartsAdded(names: ["Low Water"], bookCount: 0, undo: added))
        editor.handle(ReadingOrderEditorEventRemoved(title: "Low Water", undo: removed))
        #expect(editor.undoLabel == "Undo removing Low Water")
        editor.undo()
        editor.undo()
        #expect(edits.calls == [.undo(ObjectIdentifier(removed)), .undoParts(ObjectIdentifier(added))])
    }

    // MARK: - The list of books to add

    @Test func addingPartsClosesTheListOfBooks() {
        let edits = RecordedEdits()
        let editor = observer(edits: edits)
        editor.openAddBooks()
        editor.handle(PartsAdded(names: ["Low Water"], bookCount: 1, undo: PartsAddedToken()))
        #expect(!editor.isAddingBooks)
        // A book that couldn't be added is chosen again, and stays so, also once the list has slid away.
        editor.closeAddBooks()
        #expect(edits.calls.isEmpty)
    }

    /// Back from the list with the chooser still over it, by a long press on Back.
    @Test func leavingTheListOfBooksClosesTheChooserOverIt() {
        let edits = RecordedEdits()
        let editor = observer(edits: edits)
        editor.openAddBooks()
        editor.partChooser.apply(Fixture.chapters())
        editor.closeAddBooks()
        #expect(!editor.partChooser.isOpen)
        #expect(edits.calls == [.chooser(.close), .clearPicker])
    }

    @Test func aBookAsksHowMuchOfItOnceItIsChosen() {
        func book(numberInOrder: Int32? = nil, isSelected: Bool = false, parts: [String] = [], hasParts: Bool = true)
            -> BookToAdd {
            BookToAdd(ReadingOrderEditorFixture.book(
                "low", Fixture.book, numberInOrder: numberInOrder, isSelected: isSelected, partNames: parts,
                hasParts: hasParts
            ))
        }
        #expect(!book().asksHowMuch)
        #expect(book(isSelected: true).asksHowMuch)
        #expect(!book(isSelected: true, hasParts: false).asksHowMuch)
        // In the order already: the whole of it can't go in again, but parts of it can, and be taken back.
        #expect(book(numberInOrder: 3).asksHowMuch)
        #expect(!book(numberInOrder: 3).canToggle)
        #expect(book(numberInOrder: 3, isSelected: true, parts: ["Low Water"]).canToggle)
        #expect(book(isSelected: true, parts: ["Low Water"]).partNames == ["Low Water"])
        #expect(ReadingOrderEditorText.parts(1) == "1 Part")
        #expect(ReadingOrderEditorText.parts(2) == "2 Parts")
    }

    /// A search looks through the whole library: what it finds outside the series says who wrote it.
    @Test func theRestOfTheLibraryFollowsTheSeries() throws {
        func list(_ support: any FeatureAvailability, _ books: [AddableBookUi]) -> AddBooksList {
            AddBooksList(ReadingOrderEditorFixture.addBooks(
                [], query: "tide", restOfLibrary: RestOfLibraryUi(support: support, books: books)
            ))
        }
        let found = list(
            FeatureAvailabilityAvailable.shared,
            [ReadingOrderEditorFixture.book("low", Fixture.book, sequence: "2", isSelected: true, hasParts: true)]
        )
        #expect(!found.hasNoMatches)
        let book = try #require(found.restOfLibrary?.books.first)
        // Its number is one in another series, which the row doesn't name.
        #expect(book.detail == "Added at the end")
        #expect(book.asksHowMuch)
        #expect(list(FeatureAvailabilityAvailable.shared, []).hasNoMatches)
        // An older server doesn't take them, and the list says so in their place.
        #expect(!list(FeatureAvailabilityServerUnknown.shared, []).hasNoMatches)
    }

    @Test func aBookFromOutsideTheSeriesSaysWhoWroteItAndHowLongItIs() {
        func origin(_ authors: String, _ duration: Int64) -> String? {
            ReadingOrderEditorText.origin(of: BookRow(
                id: "low", title: Fixture.book, authorNames: authors, hasDocuments: false, coverPath: nil,
                duration: duration
            ))
        }
        #expect(origin("Mara Voss", 9 * 3_600_000)?.hasPrefix("Mara Voss · 9") == true)
        #expect(origin("Mara Voss", 0) == "Mara Voss")
        #expect(origin("", 0) == nil)
    }

    @Test func theWholeBookAgain() {
        let edits = RecordedEdits()
        observer(edits: edits).chooseWholeBook("low")
        #expect(edits.calls == [.whole("low")])
    }
}
