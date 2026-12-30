import ListenupContract
import Shared
import SwiftUI
import Testing
@testable import ListenUp

private typealias Fixture = PartChooserFixture

/// A collection opens on its stories, and the chapters are one tap on.
@Suite("Part stories")
struct PartStoriesTests {
    private let rig = ChooserRig()
    private var chooser: PartChooserObserver { rig.chooser }

    @Test func aCollectionOpensOnItsStories() throws {
        chooser.apply(PartChooserUiStateLoading.shared)
        chooser.apply(Fixture.stories())
        let page = try #require(chooser.stories)
        #expect(page.stories.map(\.name) == ["The Ferryman", "Low Water"])
        #expect(page.areAllChosen && page.canFinish && page.bookLeaves == true)
        #expect(!chooser.showsChapters)
        #expect(rig.asked.isEmpty)
    }

    @Test func storiesAreTakenOneByOneOrAllAtOnce() throws {
        chooser.apply(Fixture.stories())
        chooser.toggle(try #require(chooser.stories?.stories.last))
        chooser.toggleAll()
        chooser.apply(Fixture.stories(chosen: [0]))
        chooser.toggleAll()
        chooser.takeBookOut(false)
        #expect(chooser.stories?.bookLeaves == false)
        chooser.finish()
        #expect(rig.asked == [
            .toggleStory(1), .selectAll(false), .selectAll(true), .takeBookOut(false), .done
        ])
    }

    @Test func theChaptersAreOneTapOnAndBackReturnsToTheStories() {
        chooser.apply(Fixture.stories())
        chooser.chooseChapters()
        chooser.apply(Fixture.chapters(hasStories: true))
        #expect(chooser.showsChapters)
        chooser.chooseStories()
        #expect(!chooser.showsChapters)
        // Sent before Back got there: it must not push the page again.
        chooser.apply(Fixture.chapters(first: 4, hasStories: true))
        #expect(!chooser.showsChapters)
        chooser.apply(Fixture.stories())
        chooser.chooseChapters()
        chooser.apply(Fixture.chapters(hasStories: true))
        #expect(chooser.showsChapters)
        #expect(rig.asked == [.chapters, .stories, .chapters])
    }

    @Test func otherStoriesTickedOrChaptersChosenWouldBeLost() {
        chooser.apply(Fixture.stories())
        #expect(!chooser.hasChanges)
        chooser.apply(Fixture.stories(chosen: [0]))
        #expect(chooser.hasChanges)
        chooser.apply(Fixture.stories())
        #expect(!chooser.hasChanges)
        chooser.chooseChapters()
        chooser.apply(Fixture.chapters(hasStories: true))
        #expect(!chooser.hasChanges)
        chooser.apply(Fixture.chapters(first: 4, hasStories: true))
        chooser.chooseStories()
        chooser.apply(Fixture.stories())
        #expect(chooser.hasChanges, "the chapters are still chosen behind the stories")
    }

    /// The chapters are a new page each time, which must not jump, or take VoiceOver, where the last one did.
    @Test func backAtTheChaptersNoOldJumpIsMadeAgain() {
        chooser.apply(Fixture.stories())
        chooser.chooseChapters()
        chooser.apply(Fixture.chapters(first: 4, last: 6, marker: PartEnd.Last, hasStories: true))
        chooser.choose(.last)
        #expect(chooser.reveal?.chapterId == 6 && chooser.reveal?.takesFocus == true)
        chooser.chooseStories()
        chooser.apply(Fixture.stories())
        chooser.chooseChapters()
        #expect(chooser.reveal?.chapterId == 4 && chooser.reveal?.takesFocus == false)
    }

    /// Chapters chosen by hand open on the chapters, with the stories still to be had.
    @Test func openedOnTheChaptersTheStoriesTakeTheirPlace() {
        chooser.apply(Fixture.chapters(first: 5, hasStories: true))
        #expect(chooser.stories == nil && chooser.chapters?.hasStories == true)
        chooser.chooseStories()
        #expect(chooser.showsChapters, "they stay until the stories are there")
        chooser.apply(Fixture.stories(chosen: []))
        #expect(!chooser.showsChapters && chooser.stories != nil)
    }

    @Test func theNextBookStartsAfresh() {
        chooser.apply(Fixture.stories())
        chooser.apply(PartChooserUiStateClosed.shared)
        chooser.apply(PartChooserUiStateLoading.shared)
        #expect(chooser.stories == nil && chooser.isOpen)
    }

    @Test func theWords() throws {
        #expect(PartChooserText.finish(.add, count: 9) == "Add 9")
        #expect(PartChooserText.finish(.use, count: 2) == "Use 2")
        #expect(PartChooserText.finish(.add, count: 0) == "Add")
        #expect(PartChooserText.stories(1) == "1 Story in This Book")
        #expect(PartChooserText.stories(9) == "9 Stories in This Book")
        let story = try #require(PartStories(Fixture.stories()).stories.last)
        #expect(PartChooserText.spoken(story) == "Low Water, chapters 4 to 6, 2 hours 18 minutes")
    }
}

@Suite("Part stories accessibility", .serialized)
struct PartStoriesAccessibilityTests {
    private func page(
        _ state: PartChooserUiStateStories, rig: ChooserRig = ChooserRig(),
        size: CGSize = CGSize(width: 393, height: 900), dynamicTypeSize: DynamicTypeSize = .large
    ) async -> HostedView {
        rig.chooser.apply(state)
        return await HostedView(
            NavigationStack { PartChooserView(chooser: rig.chooser) }, size: size, dynamicTypeSize: dynamicTypeSize
        )
    }

    @Test func eachStoryIsATickAndTheChaptersAreFirst() async throws {
        let rig = ChooserRig()
        let hosted = await page(Fixture.stories(chosen: [1]), rig: rig)
        defer { hosted.close() }
        let ferryman = try #require(hosted.stops(labelContaining: "The Ferryman").first, "\(hosted.tree)")
        #expect(ferryman.isButton && !ferryman.isSelected)
        #expect(hosted.stops(labelContaining: "Low Water, chapters").first?.isSelected == true, "\(hosted.tree)")
        let yourself = try #require(hosted.stops(labelContaining: "Choose Chapters Yourself").first, "\(hosted.tree)")
        #expect(yourself.isButton && yourself.frame.maxY <= ferryman.frame.minY, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "2 Stories in This Book")?.isHeader == true, "\(hosted.tree)")
        #expect(hosted.stop(labelled: "Add 1") != nil, "\(hosted.tree)")
        #expect(hosted.activate(labelled: ferryman.label))
        #expect(hosted.activate(labelled: "Select All"))
        #expect(hosted.activate(labelled: yourself.label))
        #expect(rig.asked == [.toggleStory(0), .selectAll(true), .chapters])
    }

    /// With something to lose, the chapters' Back is a plain button: holding the system's lists the pages under the
    /// stories, which leaves without asking.
    @Test func backFromChaptersChosenGoesOnlyToTheStories() async {
        let rig = ChooserRig()
        let hosted = await page(Fixture.stories(), rig: rig)
        defer { hosted.close() }
        rig.chooser.chooseChapters()
        rig.chooser.apply(Fixture.chapters(first: 4, hasStories: true))
        await hosted.settle()
        rig.chooser.apply(Fixture.chapters(first: 5, hasStories: true))
        // The system's button is called Back too, so wait until it has gone.
        for _ in 0..<20 where hosted.navigationBar?.topItem?.hidesBackButton != true { await hosted.settle() }
        #expect(hosted.navigationBar?.topItem?.hidesBackButton == true)
        await hosted.settle()
        // A bar's button declines `accessibilityActivate()` and VoiceOver taps it instead, which a hosted view can't do.
        let back = hosted.stops(labelled: "Back")
        #expect(back.count == 1 && back.first?.isButton == true, "\(hosted.tree)")
        rig.chooser.chooseStories()
        #expect(!rig.chooser.showsChapters && rig.chooser.isOpen)
    }

    @Test func theSwitchIsThereOnlyForABookInTheOrder() async {
        let inOrder = await page(Fixture.stories())
        defer { inOrder.close() }
        #expect(!inOrder.stops(labelContaining: "Take the Whole Book Out").isEmpty, "\(inOrder.tree)")
        let added = await page(Fixture.stories(purpose: PartChooserPurpose.Use, bookLeaves: nil))
        defer { added.close() }
        #expect(added.stops(labelContaining: "Take the Whole Book Out").isEmpty, "\(added.tree)")
        #expect(added.stop(labelled: "Use 2") != nil, "\(added.tree)")
    }

    @Test func atTheLargestTextTheStoriesFitTheScreen() async {
        let hosted = await page(
            Fixture.stories(), size: CGSize(width: 375, height: 3000), dynamicTypeSize: .accessibility5
        )
        defer { hosted.close() }
        #expect(hosted.stop(labelled: "Select None") != nil, "\(hosted.tree)")
        #expect(hosted.stops.allSatisfy { $0.frame.minX >= -0.5 && $0.frame.maxX <= 375.5 }, "\(hosted.tree)")
    }
}
