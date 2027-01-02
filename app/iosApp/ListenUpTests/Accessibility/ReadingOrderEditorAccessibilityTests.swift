import ListenupContract
import Shared
import SwiftUI
import Testing
@testable import ListenUp

private typealias Fixture = ReadingOrderEditorFixture

/// The editor, its list of books to add, the name sheet and the note about new books, as VoiceOver and large text
/// meet them.
@Suite("Reading order editor accessibility", .serialized)
struct ReadingOrderEditorAccessibilityTests {
    private static let phone = CGSize(width: 393, height: 1100)
    /// The narrowest screen iOS 26 runs on, an iPhone SE, is 375pt; 320pt is the narrowest iPad window.
    private static let narrow = CGSize(width: 320, height: 3000)

    /// Enough books that the name scrolls away on a phone.
    private static let manyRows = (1...30).map { number in
        SeriesOrderFixture.row(number, libraryBook("b\(number)", title: "Book \(number)"), series: "Cosmere")
    }

    private func editor(
        _ state: any ReadingOrderEditorUiState = Fixture.ready(), size: CGSize = phone,
        dynamicTypeSize: DynamicTypeSize = .large
    ) async -> HostedView {
        await HostedView(
            ReadingOrderEditorContent(observer: Fixture.observer(state)), size: size, dynamicTypeSize: dynamicTypeSize
        )
    }

    /// "Remove" in front is the list's own delete button, which it folds into the row.
    @Test func eachRowIsOneStopWithItsPlaceAndItsActions() async throws {
        let hosted = await editor()
        defer { hosted.close() }
        let first = try #require(hosted.stop(labelled: "Remove, 1, Elantris, Elantris"), "\(hosted.tree)")
        #expect(first.customActionNames.sorted() == ["Move Down", "Move to Bottom", "Remove from Order"])
        let middle = try #require(
            hosted.stop(labelled: "Remove, 2, The Final Empire, Mistborn Era 1 · Book 1"), "\(hosted.tree)"
        )
        #expect(middle.customActionNames.sorted()
            == ["Move Down", "Move Up", "Move to Bottom", "Move to Top", "Remove from Order"])
        let last = try #require(hosted.stop(labelled: "Remove, 4, Warbreaker, Also in Cosmere"), "\(hosted.tree)")
        #expect(last.customActionNames.sorted() == ["Move Up", "Move to Top", "Remove from Order"])
    }

    @Test func aRowsActionsDoWhatTheySay() async {
        let edits = RecordedEdits()
        let hosted = await HostedView(
            ReadingOrderEditorContent(observer: Fixture.observer(edits: edits)), size: Self.phone
        )
        defer { hosted.close() }
        let row = "Remove, 2, The Final Empire, Mistborn Era 1 · Book 1"
        for action in ["Move Up", "Move Down", "Move to Top", "Move to Bottom", "Remove from Order"] {
            #expect(hosted.perform(action, onStopLabelled: row), "\(action)\n\(hosted.tree)")
        }
        #expect(edits.calls == [
            .moveUp("entry-2"), .moveDown("entry-2"), .moveToTop("entry-2"), .moveToBottom("entry-2"),
            .remove("entry-2")
        ])
    }

    /// No remove button, no handle, and the one action left says why.
    @Test func onAnOlderServerARowOffersOnlyTheReason() async throws {
        let old = FeatureAvailabilityNeedsNewerServer(
            neededVersion: "0.9.21", serverVersion: "0.9.10", isAdmin: false
        )
        let hosted = await editor(Fixture.ready(editing: old))
        defer { hosted.close() }
        let row = try #require(
            hosted.stop(labelled: "2, The Final Empire, Mistborn Era 1 · Book 1"), "\(hosted.tree)"
        )
        #expect(row.customActionNames == ["Needs ListenUp server 0.9.21 or newer"])
    }

    @Test func onAnOlderServerAddBooksExplainsByWhatItIsFor() async throws {
        let old = FeatureAvailabilityNeedsNewerServer(
            neededVersion: "0.9.21", serverVersion: "0.9.10", isAdmin: false
        )
        let hosted = await HostedView(
            ReadingOrderEditorContent(observer: Fixture.observer(Fixture.ready(editing: old)))
                .environment(\.askServerAgain) {},
            size: Self.phone
        )
        defer { hosted.close() }
        #expect(hosted.activate(labelled: "Add Books…"), "\(hosted.tree)")
        let title = "Reading order editing needs a newer server"
        for _ in 0..<40 where hosted.stop(labelled: title) == nil { try await Task.sleep(for: .milliseconds(50)) }
        #expect(hosted.stop(labelled: title)?.isHeader == true, "\(hosted.tree)")
    }

    @Test func undoNamesTheBookItPutsBack() async {
        let observer = Fixture.observer()
        observer.handle(ReadingOrderEditorEventRemoved(title: "Elantris", undo: RemovedBookToken()))
        let hosted = await HostedView(ReadingOrderEditorContent(observer: observer), size: Self.phone)
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Undo removing Elantris")?.isButton == true, "\(hosted.tree)")
    }

    /// From the far end of a long order, where the field and its error are out of sight.
    @Test func aRefusedDoneBringsBackTheNameAndItsKeyboard() async throws {
        let observer = Fixture.observer(Fixture.ready(nameError: Fixture.nameTaken, rows: Self.manyRows))
        let hosted = await HostedView(
            ReadingOrderEditorContent(observer: observer), size: CGSize(width: 393, height: 700)
        )
        defer { hosted.close() }
        let list = try #require(hosted.scrollViews.first)
        list.setContentOffset(CGPoint(x: 0, y: list.contentSize.height - list.bounds.height), animated: false)
        await hosted.settle()
        #expect(hosted.stops(labelContaining: "already has a reading order").isEmpty, "\(hosted.tree)")
        #expect(hosted.activate(labelled: "Done"))
        for _ in 0..<60 where hosted.firstResponder == nil { try await Task.sleep(for: .milliseconds(50)) }
        #expect(hosted.firstResponder is UITextField, "\(String(describing: hosted.firstResponder))")
        #expect(!hosted.stops(labelContaining: "already has a reading order").isEmpty, "\(hosted.tree)")
    }

    @Test func aBookPutBackScrollsIntoView() async throws {
        let observer = Fixture.observer(Fixture.ready(rows: Array(Self.manyRows.dropLast())))
        observer.handle(ReadingOrderEditorEventRemoved(title: "Book 30", undo: RemovedBookToken()))
        let hosted = await HostedView(
            ReadingOrderEditorContent(observer: observer), size: CGSize(width: 393, height: 700)
        )
        defer { hosted.close() }
        observer.undo()
        observer.apply(Fixture.ready(rows: Self.manyRows))
        for _ in 0..<40 where hosted.stops(labelContaining: "30, Book 30").isEmpty {
            try await Task.sleep(for: .milliseconds(50))
        }
        #expect(!hosted.stops(labelContaining: "30, Book 30").isEmpty, "\(hosted.tree)")
    }

    @Test func aNameHalfTypedIsSavedWhenTheAppLeavesTheScreen() async {
        let edits = RecordedEdits()
        let observer = Fixture.observer(edits: edits)
        let app = AppPhase()
        let hosted = await HostedView(PhasedEditor(app: app, observer: observer), size: Self.phone)
        defer { hosted.close() }
        observer.typeName("Cosmere in or")
        app.phase = .inactive
        await hosted.settle()
        app.phase = .background
        await hosted.settle()
        #expect(edits.calls == [.commitName("Cosmere in or")])
    }

    @Test func theListIsInEditModeFromTheStart() async {
        let hosted = await editor()
        defer { hosted.close() }
        #expect(hosted.stops(labelContaining: "Reorder").count == 4, "\(hosted.tree)")
    }

    @Test func thereIsDoneAndNoCancel() async {
        let hosted = await editor()
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Done")?.isButton == true, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Cancel") == nil)
        #expect(hosted.stops(labelContaining: "Undo").isEmpty)
    }

    @Test func theSeriesNoteMentionsSubSeriesOnlyWhereThereAreSome() async {
        let parent = await editor()
        defer { parent.close() }
        let everyone = "Everyone who can see Cosmere can choose this order."
        #expect(parent.stop(labelled: "Books can come from Cosmere and its sub-series. \(everyone)") != nil,
                "\(parent.tree)")
        let flat = await editor(Fixture.ready(hasSubSeries: false))
        defer { flat.close() }
        #expect(flat.stop(labelled: everyone) != nil, "\(flat.tree)")
    }

    @Test func theOfflineNoteReadsAsOneStopAndOnlyOffline() async {
        let online = await editor()
        defer { online.close() }
        #expect(online.stops(labelContaining: "You're Offline").isEmpty)
        let offline = await editor(Fixture.ready(isOnline: false))
        defer { offline.close() }
        #expect(
            offline.stop(labelled: "You're Offline, This order is saved on this device. "
                + "Others see it once you're back online.") != nil,
            "\(offline.tree)"
        )
    }

    @Test func theDeleteButtonSaysItIsWaitingToHearWhoFollows() async {
        let counting = Fixture.ready(deletion: Fixture.deletion(OrderFollowersUiCounting.shared))
        let hosted = await HostedView(
            ReadingOrderEditorContent(observer: Fixture.observer(counting)), size: Self.phone
        )
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Delete Reading Order")?.value == "Loading", "\(hosted.tree)")
    }

    @Test func whileDeletingTheEditorSaysSoAndOffersNothingElse() async {
        let hosted = await editor(Fixture.ready(
            deletion: Fixture.deletion(OrderFollowersUiUnknown.shared, isDeleting: true)
        ))
        defer { hosted.close() }
        #expect(!hosted.stops(labelContaining: "Deleting…").isEmpty, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Delete Reading Order") == nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Add Books…")?.traits.contains(.notEnabled) == true, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "1, Elantris, Elantris")?.customActionNames.isEmpty == true, "\(hosted.tree)")
        #expect(hosted.stops(labelContaining: "Reorder").isEmpty, "\(hosted.tree)")
    }

    @Test func atTheLargestTextEverythingIsThereInOrderInsideANarrowScreen() async {
        let hosted = await editor(
            Fixture.ready(isOnline: false), size: CGSize(width: 320, height: 5000), dynamicTypeSize: .accessibility5
        )
        defer { hosted.close() }
        let expected = [
            "You're Offline", "Name", "Books can come from Cosmere", "In This Order · 4", "Add Books…", "1, Elantris",
            "2, The Final Empire", "3, The Hero of Ages", "4, Warbreaker", "Delete Reading Order"
        ]
        let found = expected.compactMap { hosted.stops(labelContaining: $0).last }
        #expect(found.count == expected.count, "\(hosted.tree)")
        for (above, below) in zip(found, found.dropFirst()) {
            #expect(above.frame.maxY <= below.frame.minY + 1, "\(above) overlaps \(below)")
        }
        #expect(hosted.stops.allSatisfy { $0.frame.minX >= -0.5 && $0.frame.maxX <= 320.5 }, "\(hosted.tree)")
    }

    // MARK: - Adding books

    private func addBooks(
        _ state: any AddBooksUiState = Fixture.addBooks(), onToggle: @escaping (String) -> Void = { _ in },
        onAdd: @escaping () -> Void = {}
    ) async -> HostedView {
        await HostedView(
            NavigationStack {
                AddBooksToOrderView(
                    list: AddBooksList(state), onSearch: { _ in },
                    onToggle: onToggle, onAdd: onAdd
                )
            },
            size: Self.phone
        )
    }

    @Test func aBookInTheOrderCannotBeChosenAndTheRestCan() async throws {
        var toggled: [String] = []
        let hosted = await addBooks(onToggle: { toggled.append($0) })
        defer { hosted.close() }
        let inOrder = try #require(hosted.stop(labelled: "The Final Empire, In the order · 2"), "\(hosted.tree)")
        #expect(!inOrder.isButton || inOrder.traits.contains(.notEnabled))
        let chosen = try #require(
            hosted.stop(labelled: "Secret History, Book 3.5 · added at the end"), "\(hosted.tree)"
        )
        #expect(chosen.isSelected && chosen.isButton)
        #expect(hosted.stop(labelled: "The Lost Metal, Book 4")?.isSelected == false, "\(hosted.tree)")
        hosted.activate(labelled: "The Lost Metal, Book 4")
        #expect(toggled == ["lm"])
    }

    @Test func theAddButtonCountsAndWaitsForAChoice() async {
        var added = 0
        let one = await addBooks(onAdd: { added += 1 })
        defer { one.close() }
        #expect(one.stop(labelled: "Add (1)") != nil, "\(one.tree)")
        one.activate(labelled: "Add (1)")
        #expect(added == 1)
        let none = await addBooks(Fixture.addBooks([], query: "zzz", selected: 0))
        defer { none.close() }
        #expect(none.stop(labelled: "Add")?.traits.contains(.notEnabled) == true, "\(none.tree)")
        #expect(!none.stops(labelContaining: "No books match that search.").isEmpty, "\(none.tree)")
    }

    // MARK: - The series page

    private func page(
        _ state: SeriesDetailUiStateReady, onSheet: @escaping (ShellSheet) -> Void = { _ in }
    ) async -> HostedView {
        let observer = SeriesOrderFixture.observer(state)
        return await HostedView(
            NavigationStack { List { SeriesBooksSections(observer: observer) }.listStyle(.insetGrouped) }
                .environment(\.presentShellSheet, onSheet),
            size: CGSize(width: 393, height: 1400)
        )
    }

    @Test func theMakerOpensTheEditorFromTheNoteAboutNewBooks() async {
        let nudge = NewBooksNudgeUi(orderId: "ultimate", seriesName: "Cosmere", count: 2)
        var opened: [ShellSheet] = []
        let hosted = await page(
            SeriesOrderFixture.ready(order: SeriesOrderFixture.following(), nudge: nudge),
            onSheet: { opened.append($0) }
        )
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "2 new books in Cosmere aren't in this order") != nil, "\(hosted.tree)")
        #expect(hosted.activate(labelled: "Add Them"), "\(hosted.tree)")
        #expect(opened == [.readingOrderEdit(orderId: "ultimate")])
        let quiet = await page(SeriesOrderFixture.ready(order: SeriesOrderFixture.following()))
        defer { quiet.close() }
        #expect(quiet.stop(labelled: "Add Them") == nil)
    }

    private func nameSheet(_ form: NewOrderForm) async -> HostedView {
        await HostedView(
            NewReadingOrderSheet(
                form: form, seriesName: "Cosmere", hasSubSeries: true, onCreate: { _ in }, onType: {}, onCancel: {}
            ),
            size: CGSize(width: 393, height: 700)
        )
    }

    @Test func aNameIsNeededBeforeAnOrderCanBeMade() async {
        let hosted = await nameSheet(NewOrderForm())
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Create")?.traits.contains(.notEnabled) == true, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Cancel")?.traits.contains(.notEnabled) == false, "\(hosted.tree)")
        #expect(!hosted.stops(labelContaining: "Books can come from Cosmere and its sub-series.").isEmpty)
    }

    @Test func whileTheOrderIsBeingMadeTheSheetCannotBeLeft() async {
        let hosted = await nameSheet(NewOrderForm(isCreating: true))
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Cancel")?.traits.contains(.notEnabled) == true, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Create") == nil, "\(hosted.tree)")
    }
}

/// The app going to the background and back, as the editor's environment tells it.
@Observable
private final class AppPhase {
    var phase = ScenePhase.active
}

private struct PhasedEditor: View {
    let app: AppPhase
    let observer: ReadingOrderEditorObserver

    var body: some View {
        ReadingOrderEditorContent(observer: observer).environment(\.scenePhase, app.phase)
    }
}
