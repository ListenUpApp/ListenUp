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
        #expect(Set(first.customActionNames) == ["Move Down", "Remove"])
        let middle = try #require(
            hosted.stop(labelled: "Remove, 2, The Final Empire, Mistborn Era 1 · Book 1"), "\(hosted.tree)"
        )
        #expect(Set(middle.customActionNames) == ["Move Up", "Move Down", "Remove"])
        let last = try #require(hosted.stop(labelled: "Remove, 4, Warbreaker, Also in Cosmere"), "\(hosted.tree)")
        #expect(Set(last.customActionNames) == ["Move Up", "Remove"])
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
        #expect(hosted.stop(labelled: "Undo") == nil)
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

    @Test func atTheLargestTextEverythingStaysInsideANarrowScreen() async {
        let hosted = await editor(Fixture.ready(isOnline: false), size: Self.narrow, dynamicTypeSize: .accessibility5)
        defer { hosted.close() }
        #expect(hosted.stops(labelContaining: "The Final Empire").count >= 1, "\(hosted.tree)")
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
                    list: AddBooksList(state), seriesName: "Cosmere", onSearch: { _ in },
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

    private func page(_ state: SeriesDetailUiStateReady) async -> HostedView {
        let observer = SeriesOrderFixture.observer(state)
        return await HostedView(
            NavigationStack { List { SeriesBooksSections(observer: observer) }.listStyle(.insetGrouped) },
            size: CGSize(width: 393, height: 1400)
        )
    }

    @Test func theMakerOpensTheEditorFromTheNoteAboutNewBooks() async {
        let nudge = NewBooksNudgeUi(orderId: "ultimate", seriesName: "Cosmere", count: 2)
        let hosted = await page(SeriesOrderFixture.ready(order: SeriesOrderFixture.following(), nudge: nudge))
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "2 new books in Cosmere aren't in this order") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Add Them")?.isButton == true, "\(hosted.tree)")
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
