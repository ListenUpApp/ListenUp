import AppIntents
import Testing
@testable import ListenUp
@testable import ListenUpActivityKit

/// Records which control method the intent invoked.
final class FakePlaybackController: PlaybackControlling {
    var toggled = false
    var skippedForward = false
    var skippedBackward = false
    var playedBookId: String?
    var sleepTimerMinutes: Int?
    var sleepTimerUntilEndOfChapter: Bool?
    /// When set, the shared rules refused the timer: thrown, and nothing is set.
    var sleepTimerRefusal: IntentRefusal?
    /// Every control call in the order it happened, so a sequence ("resume, then set the timer") is assertable.
    private(set) var calls: [String] = []
    var hasLoadedBook = false

    func togglePlayPause() { toggled = true }
    func skipForward() { skippedForward = true }
    func skipBackward() { skippedBackward = true }
    func playBook(id: String) {
        playedBookId = id
        hasLoadedBook = true
        calls.append("playBook")
    }
    func setSleepTimer(minutes: Int?, untilEndOfChapter: Bool) async throws {
        if let sleepTimerRefusal { throw sleepTimerRefusal }
        sleepTimerMinutes = minutes
        sleepTimerUntilEndOfChapter = untilEndOfChapter
        calls.append("setSleepTimer")
    }
}

/// The assistant's requests, answered from canned values (or `refusal`, thrown by every request), with each
/// request recorded so a test can assert what the intent asked for.
final class FakeListeningAssistant: ListeningAssistant {
    var books: [BookEntity] = []
    var week = ListeningStatsEntity()
    var shelves: [ShelfEntity] = []
    var wasAlreadyOnShelf = false
    var chapterMove = ChapterMove(number: 1, title: "Chapter", count: 1)
    var refusal: IntentRefusal?
    private(set) var requests: [String] = []

    func searchBooks(matching query: String) async throws -> [BookEntity] {
        try answer("search \(query)", books)
    }

    func booksInProgress(limit: Int?) async throws -> [BookEntity] {
        try answer("inProgress \(limit.map(String.init) ?? "nil")", books)
    }

    func listeningWeek() async throws -> ListeningStatsEntity {
        try answer("week", week)
    }

    func ownShelves() async throws -> [ShelfEntity] {
        try answer("shelves", shelves)
    }

    func shelve(bookId: String, onShelf shelfId: String) async throws -> ShelfAddition {
        let shelf = shelves.first { $0.id == shelfId }
            ?? ShelfEntity(id: shelfId, name: "", bookCount: 0, isPrivate: false)
        let addition = ShelfAddition(shelf: shelf, wasAlreadyOnShelf: wasAlreadyOnShelf)
        return try answer("shelve \(bookId) \(shelfId)", addition)
    }

    func changeSpeed(to speed: Double) async throws {
        try answer("speed \(speed)", ())
    }

    func moveToChapter(_ number: Int) async throws -> ChapterMove {
        try answer("chapter \(number)", chapterMove)
    }

    private func answer<T>(_ request: String, _ value: T) throws -> T {
        requests.append(request)
        if let refusal { throw refusal }
        return value
    }
}

/// Supplies a canned "last-played book id" for `ResumePlaybackIntent` routing tests.
final class FakeLastPlayedBookProvider: LastPlayedBookProviding {
    var bookId: String?
    init(bookId: String?) { self.bookId = bookId }
    func mostRecentBookId() async -> String? { bookId }
}

/// The whole App Intents surface, in **one** serialized suite — and it has to be one.
///
/// `@Dependency` resolves through the process-wide `AppDependencyManager`, keyed by the protocol
/// type. Its setter is `nonmutating`, which is the tell: `intent.playback = fake` on a `let` does
/// not write to that instance, it writes to a slot every `any PlaybackControlling` dependency in
/// the process shares. `dependencySlotIsProcessWideNotPerInstance` below proves it.
///
/// So two tests that each install their own fake cannot overlap in time, whichever suites they
/// live in. These tests used to sit in two files, `PlaybackIntentsTests` and `AppIntentsTests`,
/// each carrying `@Suite(.serialized)` — which orders tests *within* a suite and does nothing
/// between them. Under xcodebuild's parallel clones the two raced: one suite's fake replaced the
/// other's between its `intent.playback = fake` and its `perform()`, so the call landed on the
/// wrong fake and the assertion failed. It surfaced as
/// `skipBackwardIntentRoutesToSkipBackward()` failing in 0.135s on an unrelated CI PR.
///
/// ⛔ A new test that installs an App Intents dependency belongs in **this suite**, not a new
/// file. A second serialized suite reintroduces exactly the race this one exists to remove.
@Suite(.serialized)
struct AppIntentsTests {

    // MARK: - The constraint this file is shaped by

    /// Pins the reason everything lives in one suite: the dependency slot is shared, so a fake
    /// installed through one intent is what a *different* intent resolves.
    ///
    /// If Apple ever makes `@Dependency` storage per-instance this test fails, and that is the
    /// signal that these tests are free to be split up again.
    @Test func dependencySlotIsProcessWideNotPerInstance() async throws {
        let installed = FakePlaybackController()
        let installer = SkipBackwardIntent()
        installer.playback = installed

        // A different intent instance, never handed the fake.
        _ = try await SkipForwardIntent().perform()

        #expect(installed.skippedForward, "expected the shared slot to hand this fake to the other intent")
    }

    // MARK: - BookEntity mapping

    @Test func bookEntityCarriesIdTitleAuthorSeries() {
        let entity = BookEntity(
            id: "book-1",
            title: "Dungeon Crawler Carl",
            seriesTitle: "Dungeon Crawler Carl",
            author: "Matt Dinniman"
        )

        #expect(entity.id == "book-1")
        #expect(entity.title == "Dungeon Crawler Carl")
        #expect(entity.author == "Matt Dinniman")
        #expect(entity.seriesTitle == "Dungeon Crawler Carl")
    }

    /// `id` is the stable book id — the value Shortcuts persists and later
    /// re-hydrates through `entities(for:)`.
    @Test func bookEntityIdIsStableBookId() {
        let entity = BookEntity(id: "abc-123", title: "Title", author: "Author")
        #expect(entity.id == "abc-123")
    }

    // MARK: - Transport intent routing

    @Test func togglePlaybackIntentRoutesToTogglePlayPause() async throws {
        let fake = FakePlaybackController()
        let intent = TogglePlaybackIntent()
        intent.playback = fake

        _ = try await intent.perform()

        #expect(fake.toggled)
    }

    @Test func skipForwardIntentRoutesToSkipForward() async throws {
        let fake = FakePlaybackController()
        let intent = SkipForwardIntent()
        intent.playback = fake

        _ = try await intent.perform()

        #expect(fake.skippedForward)
    }

    @Test func skipBackwardIntentRoutesToSkipBackward() async throws {
        let fake = FakePlaybackController()
        let intent = SkipBackwardIntent()
        intent.playback = fake

        _ = try await intent.perform()

        #expect(fake.skippedBackward)
    }

    // MARK: - Book intent routing

    @Test func playBookIntentRoutesToPlayBook() async throws {
        let fake = FakePlaybackController()
        let intent = PlayBookIntent()
        intent.target = BookEntity(id: "book-42", title: "Mistborn", author: "Brandon Sanderson")
        intent.playback = fake

        _ = try await intent.perform()

        #expect(fake.playedBookId == "book-42")
    }

    @Test func resumeIntentPlaysTheMostRecentBook() async throws {
        let playback = FakePlaybackController()
        let intent = ResumePlaybackIntent()
        intent.playback = playback
        intent.lastPlayed = FakeLastPlayedBookProvider(bookId: "book-99")

        _ = try await intent.perform()

        #expect(playback.playedBookId == "book-99")
    }

    @Test func resumeIntentThrowsWhenNothingToResume() async throws {
        let playback = FakePlaybackController()
        let intent = ResumePlaybackIntent()
        intent.playback = playback
        intent.lastPlayed = FakeLastPlayedBookProvider(bookId: nil)

        await #expect(throws: ResumePlaybackError.nothingToResume) {
            _ = try await intent.perform()
        }

        #expect(playback.playedBookId == nil)
    }

    // MARK: - Sleep timer intent

    @Test func sleepTimerWithNothingLoadedResumesTheMostRecentBookThenSetsTheTimer() async throws {
        let playback = FakePlaybackController()
        playback.hasLoadedBook = false
        let intent = SleepTimerIntent()
        intent.minutes = 45
        intent.playback = playback
        intent.lastPlayed = FakeLastPlayedBookProvider(bookId: "book-7")

        _ = try await intent.perform()

        #expect(playback.calls == ["playBook", "setSleepTimer"])
        #expect(playback.playedBookId == "book-7")
        #expect(playback.sleepTimerMinutes == 45)
    }

    @Test func sleepTimerWithABookLoadedOnlySetsTheTimer() async throws {
        let playback = FakePlaybackController()
        playback.hasLoadedBook = true
        let intent = SleepTimerIntent()
        intent.minutes = 15
        intent.playback = playback
        intent.lastPlayed = FakeLastPlayedBookProvider(bookId: "book-7")

        _ = try await intent.perform()

        #expect(playback.calls == ["setSleepTimer"])
        #expect(playback.playedBookId == nil)
        #expect(playback.sleepTimerMinutes == 15)
    }

    @Test func sleepTimerWithNothingToPlaySetsNothingAndSaysSo() async throws {
        let playback = FakePlaybackController()
        playback.hasLoadedBook = false
        let intent = SleepTimerIntent()
        intent.playback = playback
        intent.lastPlayed = FakeLastPlayedBookProvider(bookId: nil)

        await #expect(throws: ResumePlaybackError.nothingToResume) {
            _ = try await intent.perform()
        }

        #expect(playback.calls.isEmpty)
        #expect(playback.sleepTimerMinutes == nil)
    }

    /// Android's launcher shortcut sets thirty minutes; a bare "set a sleep timer" must too.
    @Test func sleepTimerDefaultsToThirtyMinutes() async throws {
        let playback = FakePlaybackController()
        playback.hasLoadedBook = true
        let intent = SleepTimerIntent()
        intent.playback = playback
        intent.lastPlayed = FakeLastPlayedBookProvider(bookId: nil)

        _ = try await intent.perform()

        #expect(playback.sleepTimerMinutes == 30)
    }

    @Test func sleepTimerUntilTheEndOfTheChapterSendsNoMinutes() async throws {
        let playback = FakePlaybackController()
        playback.hasLoadedBook = true
        let intent = SleepTimerIntent()
        intent.minutes = 30
        intent.untilEndOfChapter = true
        intent.playback = playback
        intent.lastPlayed = FakeLastPlayedBookProvider(bookId: nil)

        _ = try await intent.perform()

        #expect(playback.sleepTimerUntilEndOfChapter == true)
        #expect(playback.sleepTimerMinutes == nil)
    }

    /// A chapterless book has no chapter end: the shared rule's refusal reaches Siri in its own words.
    @Test func sleepTimerRefusedByTheSharedRulesSaysWhy() async throws {
        let playback = FakePlaybackController()
        playback.hasLoadedBook = true
        let refusal = IntentRefusal(message: "This audiobook has no chapters.")
        playback.sleepTimerRefusal = refusal
        let intent = SleepTimerIntent()
        intent.untilEndOfChapter = true
        intent.playback = playback
        intent.lastPlayed = FakeLastPlayedBookProvider(bookId: nil)

        await #expect(throws: refusal) {
            _ = try await intent.perform()
        }

        #expect(playback.calls.isEmpty)
    }

    // MARK: - Assistant intents

    @Test func aRefusalIsToldInTheSharedErrorsOwnWords() {
        let refusal = IntentRefusal(message: "The speed must be from 0.5 to 3.0.")

        #expect(refusal.errorDescription == "The speed must be from 0.5 to 3.0.")
        #expect(String(localized: refusal.localizedStringResource) == "The speed must be from 0.5 to 3.0.")
    }

    @Test func searchAudiobooksAsksForThePhraseAndReturnsTheBooks() async throws {
        let assistant = FakeListeningAssistant()
        assistant.books = [BookEntity(id: "b1", title: "Dune", author: "Frank Herbert")]
        let intent = SearchAudiobooksIntent()
        intent.query = "dune"
        intent.assistant = assistant

        let result = try await intent.perform()

        #expect(assistant.requests == ["search dune"])
        #expect(result.value?.map(\.id) == ["b1"])
    }

    @Test func searchAudiobooksSurfacesTheSharedRefusal() async throws {
        let assistant = FakeListeningAssistant()
        let refusal = IntentRefusal(message: "A search needs some words to look for.")
        assistant.refusal = refusal
        let intent = SearchAudiobooksIntent()
        intent.query = "  "
        intent.assistant = assistant

        await #expect(throws: refusal) {
            _ = try await intent.perform()
        }
    }

    /// No limit given is the shared default's to fill (five), not the intent's.
    @Test func continueListeningLeavesTheLimitToTheSharedDefault() async throws {
        let assistant = FakeListeningAssistant()
        assistant.books = [BookEntity(id: "b2", title: "Ancillary Justice", author: "Ann Leckie")]
        let intent = ContinueListeningIntent()
        intent.assistant = assistant

        let result = try await intent.perform()

        #expect(assistant.requests == ["inProgress nil"])
        #expect(result.value?.map(\.id) == ["b2"])
    }

    @Test func continueListeningPassesAGivenLimit() async throws {
        let assistant = FakeListeningAssistant()
        let intent = ContinueListeningIntent()
        intent.limit = 3
        intent.assistant = assistant

        _ = try await intent.perform()

        #expect(assistant.requests == ["inProgress 3"])
    }

    @Test func listeningStatsReturnsTheListenersWeek() async throws {
        let assistant = FakeListeningAssistant()
        assistant.week = ListeningStatsEntity(
            currentStreakDays: 4, longestStreakDays: 9, secondsThisWeek: 7_200, topGenres: ["Science Fiction"]
        )
        let intent = ListeningStatsIntent()
        intent.assistant = assistant

        let result = try await intent.perform()

        #expect(result.value?.currentStreakDays == 4)
        #expect(result.value?.topGenres == ["Science Fiction"])
        #expect(result.value?.listeningThisWeek == Measurement(value: 7_200, unit: UnitDuration.seconds))
    }

    @Test func setPlaybackSpeedAsksForTheSpeedAsGiven() async throws {
        let assistant = FakeListeningAssistant()
        let intent = SetPlaybackSpeedIntent()
        intent.speed = 1.5
        intent.assistant = assistant

        _ = try await intent.perform()

        #expect(assistant.requests == ["speed 1.5"])
    }

    /// Out of range is refused by the shared rule, never clamped by the intent.
    @Test func setPlaybackSpeedOutOfRangeIsRefusedNotClamped() async throws {
        let assistant = FakeListeningAssistant()
        let refusal = IntentRefusal(message: "The speed must be from 0.5 to 3.0.")
        assistant.refusal = refusal
        let intent = SetPlaybackSpeedIntent()
        intent.speed = 4
        intent.assistant = assistant

        await #expect(throws: refusal) {
            _ = try await intent.perform()
        }
        #expect(assistant.requests == ["speed 4.0"])
    }

    @Test func goToChapterAsksForTheChapterCountedFromOne() async throws {
        let assistant = FakeListeningAssistant()
        assistant.chapterMove = ChapterMove(number: 2, title: "One", count: 3)
        let intent = GoToChapterIntent()
        intent.chapterNumber = 2
        intent.assistant = assistant

        _ = try await intent.perform()

        #expect(assistant.requests == ["chapter 2"])
    }

    @Test func goToChapterOnAFinishedBookSaysWhy() async throws {
        let assistant = FakeListeningAssistant()
        let refusal = IntentRefusal(message: "This audiobook is finished. Play it again, then choose a chapter.")
        assistant.refusal = refusal
        let intent = GoToChapterIntent()
        intent.chapterNumber = 1
        intent.assistant = assistant

        await #expect(throws: refusal) {
            _ = try await intent.perform()
        }
    }

    @Test func listShelvesReturnsTheListenersOwnShelves() async throws {
        let assistant = FakeListeningAssistant()
        assistant.shelves = [ShelfEntity(id: "s1", name: "Want to Read", bookCount: 3, isPrivate: true)]
        let intent = ListShelvesIntent()
        intent.assistant = assistant

        let result = try await intent.perform()

        #expect(result.value?.map(\.id) == ["s1"])
    }

    @Test func addToShelfPutsTheBookOnTheChosenShelf() async throws {
        let assistant = FakeListeningAssistant()
        let shelf = ShelfEntity(id: "s1", name: "Want to Read", bookCount: 3, isPrivate: true)
        assistant.shelves = [shelf]
        let intent = AddToShelfIntent()
        intent.book = BookEntity(id: "b1", title: "Dune", author: "Frank Herbert")
        intent.shelf = shelf
        intent.assistant = assistant

        let result = try await intent.perform()

        #expect(assistant.requests == ["shelve b1 s1"])
        #expect(result.value == shelf)
    }

    /// A held book is refused by the shared shelf write; Siri says so rather than claiming it was added.
    @Test func addToShelfOfAHeldBookSaysWhy() async throws {
        let assistant = FakeListeningAssistant()
        let refusal = IntentRefusal(message: "This book is held for review.")
        assistant.refusal = refusal
        let intent = AddToShelfIntent()
        intent.book = BookEntity(id: "held", title: "Held", author: nil)
        intent.shelf = ShelfEntity(id: "s1", name: "Want to Read", bookCount: 0, isPrivate: false)
        intent.assistant = assistant

        await #expect(throws: refusal) {
            _ = try await intent.perform()
        }
    }

    @Test func theShelfQueryOffersOnlyTheListenersOwnShelvesByIdAndByName() async throws {
        let assistant = FakeListeningAssistant()
        assistant.shelves = [
            ShelfEntity(id: "s1", name: "Want to Read", bookCount: 3, isPrivate: true),
            ShelfEntity(id: "s2", name: "Comfort Listens", bookCount: 1, isPrivate: false)
        ]
        let query = ShelfEntityQuery()
        query.assistant = assistant

        #expect(try await query.entities(for: ["s2", "theirs"]).map(\.id) == ["s2"])
        #expect(try await query.entities(matching: "comfort").map(\.id) == ["s2"])
        #expect(try await query.suggestedEntities().map(\.id) == ["s1", "s2"])
    }

    /// Siri's "Play <book>" resolves through the playable search, so a held book is never a candidate; a blank
    /// phrase has no candidates and asks nothing.
    @Test func theBookQueryMatchesThroughTheAssistantsPlayableSearch() async throws {
        let assistant = FakeListeningAssistant()
        assistant.books = [BookEntity(id: "b1", title: "Dune", author: "Frank Herbert")]
        let query = BookEntityQuery()
        query.assistant = assistant

        #expect(try await query.entities(matching: "  ").isEmpty)
        #expect(assistant.requests.isEmpty)
        #expect(try await query.entities(matching: "dune").map(\.id) == ["b1"])
        #expect(assistant.requests == ["search dune"])
    }

    // MARK: - Shortcuts surface

    /// Siri, Spotlight and Shortcuts offer these nine; Search and Sleep timer are the Android launcher's other two.
    @Test func theShortcutsProviderOffersNineShortcuts() {
        #expect(ListenUpShortcuts.appShortcuts.count == 9)
    }
}
