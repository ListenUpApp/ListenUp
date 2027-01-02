import ListenupContract
import Shared
import SwiftUI
import Testing
@testable import ListenUp

private typealias Fixture = PartChooserFixture
private typealias EditorFixture = ReadingOrderEditorFixture

/// The chapter chooser, and the ways to it, as VoiceOver and large text meet them.
@Suite("Part chooser accessibility", .serialized)
struct PartChooserAccessibilityTests {
    private static let phone = CGSize(width: 393, height: 1100)

    private func page(
        _ state: PartChooserUiStateChapters, rig: ChooserRig = ChooserRig(), size: CGSize = phone,
        dynamicTypeSize: DynamicTypeSize = .large
    ) async -> HostedView {
        rig.chooser.apply(PartChooserUiStateLoading.shared)
        rig.chooser.apply(state)
        return await HostedView(
            NavigationStack { PartChooserView(chooser: rig.chooser) }, size: size, dynamicTypeSize: dynamicTypeSize
        )
    }

    // MARK: - The chapters

    @Test func aChapterIsOneStopThatSaysWhatATapMakesIt() async throws {
        let hosted = await page(Fixture.chapters())
        defer { hosted.close() }
        let chapter = try #require(
            hosted.stop(labelled: "Low Water. Chapter 4 of 6, 46 minutes."), "\(hosted.tree)"
        )
        #expect(chapter.isButton && !chapter.isSelected)
        #expect(chapter.hint == "Makes it the first chapter.")
        #expect(hosted.stop(labelled: "Name") == nil, "there is nothing to name yet\n\(hosted.tree)")
        #expect(hosted.stop(labelled: "Add")?.traits.contains(.notEnabled) == true, "\(hosted.tree)")
    }

    @Test func aTapChoosesAndTheChosenChaptersSaySo() async throws {
        let rig = ChooserRig()
        let hosted = await page(Fixture.chapters(first: 4, last: 6, marker: PartEnd.Last), rig: rig)
        defer { hosted.close() }
        let first = try #require(hosted.stops(labelContaining: "Low Water. Chapter 4").first, "\(hosted.tree)")
        #expect(first.isSelected && first.value == "First")
        #expect(first.hint == "Makes it the last chapter.")
        let between = try #require(hosted.stops(labelContaining: "The Causeway. Chapter 5").first, "\(hosted.tree)")
        #expect(between.isSelected && between.value.isEmpty)
        #expect(hosted.stops(labelContaining: "Spring Tide. Chapter 6").first?.value == "Last", "\(hosted.tree)")
        #expect(hosted.activate(labelled: "The Causeway. Chapter 5 of 6, 46 minutes."))
        #expect(rig.asked == [.pick(5)])
    }

    @Test func theEndsAreButtonsThatSayWhatTheyHold() async throws {
        let rig = ChooserRig()
        let hosted = await page(Fixture.chapters(first: 4, marker: PartEnd.Last), rig: rig)
        defer { hosted.close() }
        let first = try #require(hosted.stop(labelled: "First Chapter"), "\(hosted.tree)")
        #expect(first.isButton && first.value == "4 · Low Water" && !first.isSelected)
        let last = try #require(hosted.stop(labelled: "Last Chapter"), "\(hosted.tree)")
        #expect(last.isSelected && last.value == "Choose One")
        #expect(last.frame.height >= TapTarget.minimum - 0.5, "\(last)")
        #expect(hosted.stop(labelled: "Tap the chapter it ends with") != nil, "\(hosted.tree)")
        #expect(hosted.activate(labelled: "First Chapter"))
        #expect(rig.asked == [.marker(.first)])
    }

    @Test func aChosenPartHasANameAndSaysWhatItShares() async {
        let overlap = PartOverlapUi(partName: "High Water", chapters: ShownChapters(first: 6, last: 6))
        let hosted = await page(Fixture.chapters(first: 4, last: 6, name: "Low Water", overlaps: [overlap]))
        defer { hosted.close() }
        #expect(hosted.stops.contains { $0.label == "Name" && $0.value == "Low Water" }, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "3 chapters · 2h 18m") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Chapter 6 is also in High Water. That’s fine.") != nil, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Add")?.traits.contains(.notEnabled) == false, "\(hosted.tree)")
    }

    /// The list opens at the part's own chapters, far down a long book, and the name is there all the same.
    @Test(arguments: [DynamicTypeSize.large, .accessibility3])
    func editingAPartOpensWithItsNameInView(dynamicTypeSize: DynamicTypeSize) async throws {
        let state = Fixture.chapters(first: 6, last: 6, purpose: PartChooserPurpose.Change, name: "Spring Tide")
        let hosted = await page(state, size: CGSize(width: 393, height: 640), dynamicTypeSize: dynamicTypeSize)
        defer { hosted.close() }
        await hosted.settle()
        let name = try #require(
            hosted.stops.first { $0.label == "Name" && $0.value == "Spring Tide" }, "\(hosted.tree)"
        )
        let save = try #require(hosted.stop(labelled: PartChooserText.finish(.change)), "\(hosted.tree)")
        #expect(name.frame.minY >= save.frame.maxY - 0.5 && name.frame.maxY <= 640, "\(hosted.tree)")
    }

    /// Only the last chapter is gone: the first is still marked, and nothing can be saved until another last is chosen.
    @Test(arguments: [DynamicTypeSize.large, .accessibility3])
    func aPartThatLostItsLastChapterAsksForAnother(dynamicTypeSize: DynamicTypeSize) async throws {
        let state = Fixture.chapters(
            first: 6, marker: PartEnd.Last, purpose: PartChooserPurpose.Change, hasLostChapters: true)
        let hosted = await page(state, size: CGSize(width: 393, height: 640), dynamicTypeSize: dynamicTypeSize)
        defer { hosted.close() }
        await hosted.settle()
        let note = try #require(hosted.stop(labelled: "Chapters changed."), "\(hosted.tree)")
        let save = try #require(hosted.stop(labelled: PartChooserText.finish(.change)), "\(hosted.tree)")
        #expect(note.frame.minY >= save.frame.maxY - 0.5 && note.frame.maxY <= 640, "\(hosted.tree)")
        #expect(save.traits.contains(.notEnabled), "\(hosted.tree)")
        if dynamicTypeSize == .large {
            #expect(hosted.stop(labelled: "Last Chapter")?.value == "Choose One", "\(hosted.tree)")
            #expect(hosted.stop(labelled: "Tap the chapter it ends with") != nil, "\(hosted.tree)")
        }
    }

    /// Cancel takes Back's place once there is something to lose, and asks before it goes.
    @Test func leavingWithChaptersChosenAsksFirst() async {
        let rig = ChooserRig()
        let hosted = await page(Fixture.chapters(), rig: rig)
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Cancel") == nil, "\(hosted.tree)")
        rig.chooser.apply(Fixture.chapters(first: 4, marker: PartEnd.Last))
        await hosted.settle()
        #expect(hosted.activate(labelled: "Cancel"), "\(hosted.tree)")
        await hosted.settle()
        #expect(rig.chooser.isOpen && !rig.asked.contains(.close))
    }

    @Test func theNameHoldsStillWhileItIsSaved() async {
        let hosted = await page(Fixture.chapters(first: 4, isSaving: true))
        defer { hosted.close() }
        let name = hosted.stops.first { $0.label == "Name" && $0.value == "Low Water" }
        #expect(name?.traits.contains(.notEnabled) == true, "\(hosted.tree)")
    }

    @Test func aNameThatIsTooLongSaysSoAndCannotBeAdded() async {
        let long = String(repeating: "a", count: 201)
        let hosted = await page(Fixture.chapters(first: 4, name: long, isNameTooLong: true))
        defer { hosted.close() }
        #expect(!hosted.stops(labelContaining: "Use 200 characters or fewer.").isEmpty, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Add")?.traits.contains(.notEnabled) == true, "\(hosted.tree)")
    }

    @Test func aSearchThatFindsNothingSaysSo() async {
        let hosted = await page(Fixture.chapters(query: "zzz", shown: []))
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "No chapters match that search.") != nil, "\(hosted.tree)")
    }

    /// The name and the two ends scroll with the chapters; Add stays in the bar.
    @Test func atTheLargestTextTheEndsScrollWithTheList() async throws {
        let hosted = await page(
            Fixture.chapters(first: 4, last: 6, marker: PartEnd.Last), size: CGSize(width: 375, height: 4000),
            dynamicTypeSize: .accessibility5
        )
        defer { hosted.close() }
        let first = try #require(hosted.stop(labelled: "First Chapter"), "\(hosted.tree)")
        let last = try #require(hosted.stop(labelled: "Last Chapter"), "\(hosted.tree)")
        let foreword = try #require(hosted.stops(labelContaining: "Foreword").first, "\(hosted.tree)")
        #expect(first.frame.maxY <= last.frame.minY + 1, "\(hosted.tree)")
        #expect(last.frame.maxY <= foreword.frame.minY + 1, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Add") != nil, "\(hosted.tree)")
        // The search field brings a nameless element that has no place on the screen.
        let onScreen = hosted.stops.filter { !$0.frame.isNull }
        #expect(onScreen.allSatisfy { $0.frame.minX >= -0.5 && $0.frame.maxX <= 375.5 }, "\(hosted.tree)")
    }

    // MARK: - The ways to it

    private static let rows = [
        SeriesOrderFixture.row(1, SeriesOrderFixture.elantris, series: "Elantris"),
        Fixture.row(2),
        SeriesOrderFixture.row(3, libraryBook("low", title: Fixture.book), series: "Tidewater")
    ]

    private func editor(
        rows: [OrderedBookRow] = rows, edits: RecordedEdits = RecordedEdits(),
        partsSupport: any FeatureAvailability = FeatureAvailabilityAvailable.shared
    ) async -> HostedView {
        await HostedView(
            ReadingOrderEditorContent(observer: EditorFixture.observer(
                EditorFixture.ready(rows: rows, partsSupport: partsSupport, dividable: [BookId(value: "low")]),
                edits: edits
            )),
            size: Self.phone
        )
    }

    @Test func aPartOpensFromItsRowAndItsActions() async throws {
        let edits = RecordedEdits()
        let hosted = await editor(edits: edits)
        defer { hosted.close() }
        let part = try #require(
            hosted.stops(labelContaining: "2, Low Water, from \(Fixture.book), chapters 4 to 6").first, "\(hosted.tree)"
        )
        #expect(part.isButton)
        #expect(part.customActionNames.contains("Edit Part…"))
        #expect(!part.customActionNames.contains("Add Part of This Book…"))
        #expect(hosted.activate(labelled: part.label))
        #expect(hosted.perform("Edit Part…", onStopLabelled: part.label))
        #expect(edits.calls == [.chooser(.openForRow("entry-2")), .chooser(.openForRow("entry-2"))])
    }

    @Test func aBookWithChaptersOffersAPartOfIt() async throws {
        let edits = RecordedEdits()
        let hosted = await editor(edits: edits)
        defer { hosted.close() }
        let book = try #require(hosted.stops(labelContaining: "3, \(Fixture.book)").first, "\(hosted.tree)")
        #expect(hosted.perform("Add Part of This Book…", onStopLabelled: book.label), "\(hosted.tree)")
        #expect(edits.calls == [.chooser(.openForRow("entry-3"))])
        let other = try #require(hosted.stops(labelContaining: "1, Elantris").first, "\(hosted.tree)")
        #expect(!other.customActionNames.contains("Add Part of This Book…"))
    }

    @Test func aPartWhoseChaptersChangedAsksForThemAgain() async {
        let hosted = await editor(rows: [Fixture.row(1, hasLostChapters: true)])
        defer { hosted.close() }
        #expect(
            !hosted.stops(labelContaining: "chapters 4 to 6. Chapters changed. Choose Again").isEmpty, "\(hosted.tree)"
        )
    }

    /// The menu leaves out what the server can't do; the list of books grays it and says why.
    @Test func onAnOlderServerPartsAreOutOfReachAndSayWhy() async throws {
        let old = FeatureAvailabilityNeedsNewerServer(
            neededVersion: "0.9.22", serverVersion: "0.9.21", isAdmin: true
        )
        let editor = await editor(partsSupport: old)
        defer { editor.close() }
        #expect(editor.stops.allSatisfy { !$0.customActionNames.contains("Edit Part…") }, "\(editor.tree)")
        #expect(
            editor.stops.allSatisfy { !$0.customActionNames.contains("Add Part of This Book…") }, "\(editor.tree)"
        )
        #expect(editor.stops(labelContaining: "2, Low Water").first?.isButton == false, "\(editor.tree)")

        let book = EditorFixture.book("low", Fixture.book, isSelected: true, hasParts: true)
        let list = await HostedView(NavigationStack {
            AddBooksToOrderView(
                list: AddBooksList(EditorFixture.addBooks(
                    [EditorFixture.group([], [book])], query: "tide", partsSupport: old,
                    restOfLibrary: RestOfLibraryUi(support: old, books: [])
                )),
                onSearch: { _ in }, onToggle: { _ in },
                onChooseParts: { _ in Issue.record("there are no parts to choose") }, onAdd: {}
            )
        }, size: Self.phone)
        defer { list.close() }
        let reason = "Needs ListenUp server 0.9.22 or newer"
        let parts = try #require(list.stop(labelled: "Choose Parts…"), "\(list.tree)")
        #expect(parts.isButton && parts.value == "\(Fixture.book), \(reason)")
        #expect(list.stop(labelled: "From the Rest of Your Library")?.isHeader == true, "\(list.tree)")
        #expect(
            list.stop(labelled: "Adding books from outside the series")?.value == reason, "\(list.tree)"
        )
        #expect(list.activate(labelled: "Choose Parts…"))
    }

    @Test func aChosenBookAsksHowMuchOfItGoesIn() async throws {
        var asked: [String] = []
        func list(_ book: AddableBookUi) async -> HostedView {
            await HostedView(NavigationStack {
                AddBooksToOrderView(
                    list: AddBooksList(EditorFixture.addBooks([EditorFixture.group([], [book])])),
                    onSearch: { _ in }, onToggle: { _ in },
                    onChooseWhole: { asked.append("whole \($0)") }, onChooseParts: { asked.append("parts \($0)") },
                    onAdd: {}
                )
            }, size: Self.phone)
        }
        let whole = await list(EditorFixture.book("low", Fixture.book, isSelected: true, hasParts: true))
        defer { whole.close() }
        #expect(whole.stop(labelled: "Whole Book")?.isSelected == true, "\(whole.tree)")
        #expect(whole.stop(labelled: "Choose Parts…")?.value == Fixture.book, "\(whole.tree)")
        #expect(whole.activate(labelled: "Choose Parts…"))
        let parts = await list(EditorFixture.book(
            "low", Fixture.book, isSelected: true, partNames: ["The Ferryman", "Low Water"], hasParts: true
        ))
        defer { parts.close() }
        #expect(parts.stop(labelled: "2 Parts, The Ferryman, Low Water")?.isSelected == true, "\(parts.tree)")
        #expect(parts.activate(labelled: "Whole Book"))
        #expect(asked == ["parts low", "whole low"])
        let inOrder = await list(EditorFixture.book("low", Fixture.book, numberInOrder: 3, hasParts: true))
        defer { inOrder.close() }
        #expect(inOrder.stop(labelled: "Whole Book") == nil, "\(inOrder.tree)")
        #expect(inOrder.stop(labelled: "Choose Parts…") != nil, "\(inOrder.tree)")
    }
}
