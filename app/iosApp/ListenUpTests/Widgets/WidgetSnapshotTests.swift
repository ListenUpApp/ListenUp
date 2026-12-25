import Foundation
import ListenUpActivityKit
import Testing

@Suite("The widgets' snapshot")
struct WidgetSnapshotTests {
    private let written = Date(timeIntervalSinceReferenceDate: 1_000)

    // MARK: - Store

    @Test(arguments: [
        WidgetContent.signedOut,
        WidgetContent.chooseProfile,
        WidgetContent.nothingPlayed,
        WidgetContent.fixture(.fixture(cover: "c.jpg"), isPlaying: true, upNext: [.fixture("b2")]),
    ])
    func whatIsWrittenIsRead(content: WidgetContent) throws {
        let files = TemporaryWidgetStore()
        let snapshot = WidgetSnapshot(content: content, writtenAt: written)

        try files.store.write(snapshot)

        #expect(files.store.read() == snapshot)
    }

    @Test func nothingWrittenReadsAsNothing() {
        #expect(TemporaryWidgetStore().store.read() == nil)
    }

    /// A file another version wrote, or a damaged one, is no snapshot: the widget waits for the app.
    @Test func anUnreadableFileReadsAsNothing() throws {
        let files = TemporaryWidgetStore()
        try FileManager.default.createDirectory(at: files.directory, withIntermediateDirectories: true)
        try Data("{\"content\":1}".utf8).write(to: files.directory.appending(path: "snapshot.json"))
        #expect(files.store.read() == nil)
    }

    @Test func aSnapshotKeepsOnlyTheCoversItShows() throws {
        let files = TemporaryWidgetStore()
        for name in ["a.jpg", "b.jpg", "old.jpg"] { try files.store.writeCover(Data([1]), named: name) }

        let content = WidgetContent.fixture(.fixture(cover: "a.jpg"), upNext: [.fixture("b2", cover: "b.jpg")])
        try files.store.write(WidgetSnapshot(content: content, writtenAt: written))
        #expect(files.coverNames == ["a.jpg", "b.jpg"])
        #expect(files.store.hasCover("a.jpg"))

        try files.store.write(WidgetSnapshot(content: .signedOut, writtenAt: written))
        #expect(files.coverNames.isEmpty)
    }

    @Test func removingEverythingLeavesNoFile() throws {
        let files = TemporaryWidgetStore()
        try files.store.write(WidgetSnapshot(content: .fixture(), writtenAt: written))
        try files.store.removeAll()
        try files.store.removeAll()
        #expect(!FileManager.default.fileExists(atPath: files.directory.path))
    }

    /// The id and hash come from a server, so neither may lead out of the covers' directory.
    @Test func aCoversNameIsAlwaysAPlainFileName() {
        #expect(WidgetSnapshotStore.coverName(bookId: "b-1", version: "h1") == "b-1-h1.jpg")
        #expect(WidgetSnapshotStore.coverName(bookId: "../b", version: nil) == "___b-0.jpg")
    }

    // MARK: - What counts as a change

    @Test func timePassingIsTheOnlyDifferenceUntilSomethingElseChanges() {
        let before = WidgetContent.fixture(upNext: [.fixture("b2")])
        let later = WidgetContent.fixture(
            .fixture(progress: 0.5, minutesLeft: 300), upNext: [.fixture("b2", minutesLeft: 10)]
        )
        #expect(later.differsOnlyInTime(from: before))
        #expect(!before.differsOnlyInTime(from: before))
        #expect(!WidgetContent.fixture(isPlaying: true).differsOnlyInTime(from: .fixture()))
        #expect(!WidgetContent.fixture(chapter: "Aphelion").differsOnlyInTime(from: .fixture()))
        #expect(!WidgetContent.fixture(.fixture("b2")).differsOnlyInTime(from: .fixture()))
        #expect(!WidgetContent.signedOut.differsOnlyInTime(from: .nothingPlayed))
    }

    @Test func voiceOverHearsTitleAuthorAndTimeLeftInOneGo() {
        #expect(WidgetBook.fixture(minutesLeft: 65).spokenSummary == "The Long Orbit, Mara Ellison, 1h 5m to go")
    }

    // MARK: - Timeline

    @Test func aPausedBookIsOnePicture() {
        let now = written.addingTimeInterval(5)
        let timeline = WidgetMoment.timeline(for: WidgetSnapshot(content: .fixture(), writtenAt: written), at: now)
        #expect(timeline == [WidgetMoment(date: now, content: .fixture())])
    }

    /// An app that died while playing cannot say so, so "playing" runs out by itself.
    @Test func aPlayingBookStopsBeingBelievedAfterAWhile() {
        let now = written.addingTimeInterval(5)
        let snapshot = WidgetSnapshot(content: .fixture(isPlaying: true), writtenAt: written)
        let doubted = written.addingTimeInterval(WidgetMoment.playingIsTrustedFor)

        #expect(WidgetMoment.timeline(for: snapshot, at: now) == [
            WidgetMoment(date: now, content: .fixture(isPlaying: true)),
            WidgetMoment(date: doubted, content: .fixture(isPlaying: false)),
        ])
        #expect(WidgetMoment.timeline(for: snapshot, at: doubted) == [
            WidgetMoment(date: doubted, content: .fixture(isPlaying: false)),
        ])
    }

    @Test func beforeTheAppHasWrittenThereIsNothingToSay() {
        #expect(WidgetMoment.timeline(for: nil, at: written) == [WidgetMoment(date: written, content: nil)])
    }

    // MARK: - Taps

    @Test(arguments: [
        WidgetTap.book(id: "b 1&x=2"), WidgetTap.play(bookId: "b2"), WidgetTap.library, WidgetTap.signIn,
        WidgetTap.chooseProfile,
    ])
    func aTapSurvivesItsURL(tap: WidgetTap) {
        #expect(WidgetTap(url: tap.url) == tap)
    }

    @Test(arguments: [
        "https://link.listenup.audio/o?t=book", "listenup-widget://book", "listenup-widget://elsewhere?id=b1",
    ])
    func anyOtherURLIsNoTap(link: String) throws {
        let url = try #require(URL(string: link))
        #expect(WidgetTap(url: url) == nil)
    }
}
