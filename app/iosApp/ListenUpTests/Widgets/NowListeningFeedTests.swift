import Foundation
import ListenUpActivityKit
import Testing
import UIKit
@preconcurrency import Shared
@testable import ListenUp

/// The app's half of the widgets: what it writes for them, when it has iOS redraw them, and what it leaves behind.
@Suite("NowListeningFeed")
struct NowListeningFeedTests {
    /// The feed's surroundings: a store of its own, a clock to move, and what it asked iOS to redraw.
    private final class Surroundings {
        let files = TemporaryWidgetStore()
        var now = Date(timeIntervalSinceReferenceDate: 0)
        var redraws: [NowListeningFeed.Redraw] = []
        var requestedCovers: [String] = []
        var jpeg: Data? = Data([1, 2, 3])
        /// Runs while a cover is on its way.
        var whileLoading: () -> Void = {}

        func makeFeed() -> NowListeningFeed {
            NowListeningFeed(
                store: files.store,
                loadCover: { [self] cover in
                    requestedCovers.append(cover.name)
                    whileLoading()
                    return jpeg
                },
                redraw: { [self] in redraws.append($0) },
                now: { [self] in now }
            )
        }
    }

    private func makeCover(_ hash: String) throws -> WidgetCover {
        try #require(WidgetCover(NowListeningBook.fixture(coverHash: hash)))
    }

    // MARK: - Writing and redrawing

    @Test func aChangeIsWrittenAndRedrawn() {
        let around = Surroundings()
        let feed = around.makeFeed()

        feed.show(.fixture())
        feed.show(.fixture(isPlaying: true))
        feed.show(.fixture(chapter: "Aphelion", isPlaying: true))

        #expect(around.files.store.read()?.content == .fixture(chapter: "Aphelion", isPlaying: true))
        #expect(around.redraws == [.widgetsAndControl, .widgetsAndControl, .widgetsAndControl])
    }

    /// A minute of listening is written, for whenever iOS next draws, but asks for nothing until enough have passed.
    @Test func whilePlayingTimeAloneIsRedrawnOnlyNowAndThen() {
        let around = Surroundings()
        let feed = around.makeFeed()
        feed.show(.fixture(isPlaying: true))
        around.redraws = []

        around.now += 60
        feed.show(.fixture(.fixture(minutesLeft: 335), isPlaying: true))
        #expect(around.redraws.isEmpty)
        #expect(around.files.store.read()?.content.listening?.book.timeLeft.shortest == "5h 35m")

        around.now += NowListeningFeed.playingIsRedrawnAfter
        feed.show(.fixture(.fixture(minutesLeft: 320), isPlaying: true))
        #expect(around.redraws == [.widgets])
    }

    /// The redraws that keep "playing" believed come before it stops being believed.
    @Test func aPlayingBookIsRedrawnBeforeItIsDoubted() {
        #expect(NowListeningFeed.playingIsRedrawnAfter < WidgetMoment.playingIsTrustedFor)
    }

    /// At rest the place moves only when someone moves it, here or on another device.
    @Test func aMoveWhilePausedIsRedrawnAtOnce() {
        let around = Surroundings()
        let feed = around.makeFeed()
        feed.show(.fixture())
        around.redraws = []

        feed.show(.fixture(.fixture(minutesLeft: 300)))

        #expect(around.redraws == [.widgets])
    }

    /// A new process starts from what the last one left: the same picture is not drawn again, and a "playing" that a
    /// crash left behind is taken back.
    @Test func aNewProcessCorrectsWhatTheLastOneLeft() {
        let around = Surroundings()
        around.makeFeed().show(.fixture(isPlaying: true))
        around.redraws = []

        around.makeFeed().show(.fixture())
        #expect(around.redraws == [.widgetsAndControl])

        around.makeFeed().show(.fixture())
        #expect(around.redraws == [.widgetsAndControl])
    }

    // MARK: - Clearing

    @Test func signingOutLeavesNoBookAndNoCover() async throws {
        let around = Surroundings()
        let feed = around.makeFeed()
        let cover = try makeCover("h1")
        feed.show(.fixture(.fixture(cover: cover.name)), covers: [cover])
        await awaitUntil { around.files.coverNames == [cover.name] }

        feed.show(.signedOut)

        #expect(around.files.store.read()?.content == .signedOut)
        #expect(around.files.coverNames.isEmpty)
        #expect(around.redraws.last == .widgetsAndControl)
    }

    @Test func anotherListenersBookReplacesTheLastOnesEntirely() async throws {
        let around = Surroundings()
        let feed = around.makeFeed()
        let first = try makeCover("h1")
        let second = try makeCover("h2")
        feed.show(.fixture(.fixture("mine", cover: first.name)), covers: [first])
        await awaitUntil { around.files.coverNames == [first.name] }

        feed.show(.signedOut)
        feed.show(.fixture(.fixture("theirs", cover: second.name)), covers: [second])
        await awaitUntil { around.files.coverNames == [second.name] }

        #expect(around.files.store.read()?.content.listening?.book.id == "theirs")
        #expect(around.files.coverNames == [second.name])
    }

    /// A cover still on its way when the listener signs out must not land after them.
    @Test func aCoverThatArrivesAfterSigningOutIsDropped() async throws {
        let around = Surroundings()
        let feed = around.makeFeed()
        let cover = try makeCover("h1")
        around.whileLoading = { feed.show(.signedOut) }

        feed.show(.fixture(.fixture(cover: cover.name)), covers: [cover])
        await awaitUntil { around.files.store.read()?.content == .signedOut }
        await awaitUntil(timeout: .milliseconds(200)) { !around.files.coverNames.isEmpty }

        #expect(around.files.coverNames.isEmpty)
    }

    // MARK: - Covers

    @Test func aMissingCoverIsFetchedOnceAndThenRedrawn() async throws {
        let around = Surroundings()
        let feed = around.makeFeed()
        let cover = try makeCover("h1")
        let content = WidgetContent.fixture(.fixture(cover: cover.name))

        feed.show(content, covers: [cover])
        await awaitUntil { around.redraws == [.widgetsAndControl, .widgets] }
        feed.show(content, covers: [cover])

        #expect(around.redraws == [.widgetsAndControl, .widgets])
        #expect(around.requestedCovers == [cover.name])
        #expect(around.files.store.hasCover(cover.name))
    }

    /// Offline, a cover that cannot be had is asked for again after a while, not every minute of the book.
    @Test func aCoverThatCannotBeHadIsNotAskedForAgainAtOnce() async throws {
        let around = Surroundings()
        around.jpeg = nil
        let feed = around.makeFeed()
        let cover = try makeCover("h1")

        feed.show(.fixture(.fixture(cover: cover.name)), covers: [cover])
        await awaitUntil { around.requestedCovers.count == 1 }
        feed.show(.fixture(.fixture(cover: cover.name, minutesLeft: 300)), covers: [cover])
        await awaitUntil(timeout: .milliseconds(200)) { around.requestedCovers.count > 1 }

        #expect(around.requestedCovers == [cover.name])

        around.now += NowListeningFeed.coverIsRetriedAfter
        feed.show(.fixture(.fixture(cover: cover.name)), covers: [cover])
        await awaitUntil { around.requestedCovers.count == 2 }
        #expect(around.requestedCovers == [cover.name, cover.name])
    }

    @Test func aCoverIsDrawnSquareAndSmall() async throws {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let wide = UIGraphicsImageRenderer(size: CGSize(width: 1_200, height: 800), format: format).image { context in
            UIColor.red.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 1_200, height: 800))
        }

        let jpeg = try #require(await WidgetCoverImage.square(wide))
        let image = try #require(UIImage(data: jpeg))

        #expect(image.size == CGSize(width: WidgetCoverImage.sidePixels, height: WidgetCoverImage.sidePixels))
    }

    // MARK: - Waiting for the snapshot

    @Test func aWaitEndsWhenTheSnapshotSaysSo() async {
        let around = Surroundings()
        let feed = around.makeFeed()
        feed.show(.fixture(isPlaying: true))
        await feed.waitUntilWritten(isPlaying: true, within: .seconds(60))
        #expect(around.files.store.read()?.content.isPlaying == true)
    }

    @Test func aWaitForWhatNeverComesGivesUp() async {
        let around = Surroundings()
        let feed = around.makeFeed()
        feed.show(.fixture())
        await feed.waitUntilWritten(isPlaying: true, within: .milliseconds(50))
        #expect(around.files.store.read()?.content.isPlaying == false)
    }

    // MARK: - From the shared snapshot

    @Test func theSharedStatesBecomeTheWidgets() {
        #expect(WidgetContent(NowListeningSignedOut.shared) == .signedOut)
        #expect(WidgetContent(NowListeningNothingPlayed.shared) == .nothingPlayed)
        #expect(WidgetCover.all(in: NowListeningSignedOut.shared).isEmpty)
    }

    @Test func aBookArrivesInTheAppsOwnWords() throws {
        let shared = NowListeningListening(
            book: .fixture(id: "b1", timeLeftMs: 20_160_000),
            chapter: ChapterNameUntitled(number: 8),
            isPlaying: true,
            upNext: [.fixture(id: "b2", coverHash: nil)]
        )

        let content = WidgetContent(shared)
        let listening = try #require(content.listening)

        #expect(listening.isPlaying)
        #expect(listening.chapter == NowPlayingInfo.chapterName(title: nil, number: 8, isWholeBook: false))
        #expect(listening.book.title == "The Long Orbit")
        #expect(listening.book.authors == "Mara Ellison")
        #expect(listening.book.progress == 0.5)
        #expect(listening.book.timeLeft.full == DurationFormatting.timeLeft(ms: 20_160_000))
        #expect(listening.book.timeLeft.shortest == "5h 36m")
        #expect(listening.book.cover == "b1-h1.jpg")
        #expect(listening.upNext.map { $0.id } == ["b2"])
        #expect(listening.upNext.first?.cover == nil)
        #expect(WidgetCover.all(in: shared).map { $0.name } == ["b1-h1.jpg"])
    }

    @Test func aBookWithoutChaptersHasNoChapterLine() {
        let shared = NowListeningListening(book: .fixture(), chapter: nil, isPlaying: false, upNext: [])
        #expect(WidgetContent(shared).listening?.chapter == nil)
    }
}
