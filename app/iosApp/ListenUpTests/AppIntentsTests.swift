import AppIntents
import Foundation
import Testing
@testable import ListenUp
@testable import ListenUpActivityKit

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

        #expect(fake.calls == ["play"])
        #expect(fake.playedBookId == "book-42")
    }

    /// A held book is refused by the shared starter; Siri says so rather than reporting it played.
    @Test func playBookIntentSpeaksTheSharedRefusal() async throws {
        let fake = FakePlaybackController()
        let refusal = IntentRefusal(message: "This book is held for review.")
        fake.startRefusal = refusal
        let intent = PlayBookIntent()
        intent.target = BookEntity(id: "held", title: "Held", author: nil)
        intent.playback = fake

        await #expect(throws: refusal) {
            _ = try await intent.perform()
        }
        #expect(fake.playedBookId == nil)
    }

    /// A slow stream Siri started keeps loading and plays when ready, so Siri says it's starting, not that it failed.
    @Test func aSlowStartIsToldAsStartingAndAQuickOneAsPlaying() async throws {
        let playback = FakePlaybackController()
        playback.startsSlowly = true
        let intent = PlayBookIntent()
        intent.target = BookEntity(id: "book-42", title: "Mistborn", author: nil)
        intent.playback = playback

        _ = try await intent.perform()

        #expect(playback.calls == ["play"])
        let slow = StartedBook(bookId: "book-42", spokenTitle: "Dune", isStillStarting: true)
        let quick = StartedBook(bookId: "book-42", spokenTitle: "Dune", isStillStarting: false)
        #expect(String(localized: slow.spokenAnswer) == "Starting Dune…")
        #expect(String(localized: quick.spokenAnswer) == "Playing Dune.")
    }

    @Test func resumeIntentPlaysTheMostRecentBook() async throws {
        let playback = FakePlaybackController()
        playback.resumableBookId = "book-99"
        let intent = ResumePlaybackIntent()
        intent.playback = playback

        _ = try await intent.perform()

        #expect(playback.calls == ["resume"])
        #expect(playback.playedBookId == "book-99")
    }

    @Test func resumeIntentSpeaksTheSharedRefusal() async throws {
        let playback = FakePlaybackController()
        playback.resumableBookId = "book-99"
        let refusal = IntentRefusal(message: "This book couldn't be started.")
        playback.startRefusal = refusal
        let intent = ResumePlaybackIntent()
        intent.playback = playback

        await #expect(throws: refusal) {
            _ = try await intent.perform()
        }
    }

    @Test func resumeIntentThrowsWhenNothingToResume() async throws {
        let playback = FakePlaybackController()
        let intent = ResumePlaybackIntent()
        intent.playback = playback

        await #expect(throws: ResumePlaybackError.nothingToResume) {
            _ = try await intent.perform()
        }

        #expect(playback.playedBookId == nil)
    }

    // MARK: - Sleep timer intent

    @Test func sleepTimerWithNothingLoadedResumesTheMostRecentBookThenSetsTheTimer() async throws {
        let playback = FakePlaybackController()
        playback.hasLoadedBook = false
        playback.resumableBookId = "book-7"
        let intent = SleepTimerIntent()
        intent.minutes = 45
        intent.playback = playback

        _ = try await intent.perform()

        #expect(playback.calls == ["resume", "setSleepTimer"])
        #expect(playback.playedBookId == "book-7")
        #expect(playback.sleepTimerMinutes == 45)
        // The timer waits for the resumed book, never landing on the one the player held before.
        #expect(playback.sleepTimerResumedBookId == "book-7")
    }

    @Test func sleepTimerWithABookLoadedOnlySetsTheTimer() async throws {
        let playback = FakePlaybackController()
        playback.hasLoadedBook = true
        playback.resumableBookId = "book-7"
        let intent = SleepTimerIntent()
        intent.minutes = 15
        intent.playback = playback

        _ = try await intent.perform()

        #expect(playback.calls == ["setSleepTimer"])
        #expect(playback.playedBookId == nil)
        #expect(playback.sleepTimerMinutes == 15)
        #expect(playback.sleepTimerResumedBookId == nil)
    }

    @Test func sleepTimerWithNothingToPlaySetsNothingAndSaysSo() async throws {
        let playback = FakePlaybackController()
        playback.hasLoadedBook = false
        let intent = SleepTimerIntent()
        intent.playback = playback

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

        await #expect(throws: refusal) {
            _ = try await intent.perform()
        }

        #expect(playback.calls.isEmpty)
    }

    // MARK: - Widget and Control Center intents

    @Test func theWidgetsPlayStartsItsOwnBookInPlace() async throws {
        let playback = FakePlaybackController()
        let intent = PlayWidgetBookIntent(bookId: "book-7")
        intent.playback = playback

        _ = try await intent.perform()

        #expect(playback.calls == ["playInPlace"])
        #expect(playback.playedBookId == "book-7")
    }

    /// iOS is told a refused tap failed, rather than that the book plays.
    @Test func theWidgetsPlayPassesOnARefusal() async throws {
        let playback = FakePlaybackController()
        let refusal = IntentRefusal(message: "This book is held for review.")
        playback.startRefusal = refusal
        let intent = PlayWidgetBookIntent(bookId: "held")
        intent.playback = playback

        await #expect(throws: refusal) {
            _ = try await intent.perform()
        }
        #expect(playback.playedBookId == nil)
    }

    @Test func theWidgetsPausePausesInPlace() async throws {
        let playback = FakePlaybackController()
        let intent = PauseWidgetBookIntent()
        intent.playback = playback

        _ = try await intent.perform()

        #expect(playback.calls == ["pauseInPlace"])
    }

    @Test func theControlPlaysItsBookWhenTurnedOnAndPausesWhenTurnedOff() async throws {
        let playback = FakePlaybackController()
        let intent = SetListeningIntent(bookId: "book-7")
        intent.playback = playback

        intent.value = true
        _ = try await intent.perform()
        intent.value = false
        _ = try await intent.perform()

        #expect(playback.calls == ["playInPlace", "pauseInPlace"])
        #expect(playback.playedBookId == "book-7")
    }

    // MARK: - Assistant intents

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
        assistant.chapterMove = ChapterMove(number: 2, title: "One", count: 3, bookTitle: "Dune")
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

    /// Siri, Spotlight and Shortcuts offer these nine: play, resume, play/pause, skip forward and back, search,
    /// Continue Listening, listening stats and the sleep timer.
    @Test func theShortcutsProviderOffersNineShortcuts() {
        #expect(ListenUpShortcuts.appShortcuts.count == 9)
    }
}

// The same serialized suite, continued: Swift Testing runs an extension's tests as the suite's own.
extension AppIntentsTests {

    // MARK: - Book resolution and what Siri says

    /// A shortcut keeps a book by id; finding it again goes through the shared playable lookup, so a book
    /// held for review since is never handed back.
    @Test func theBookQueryFindsKeptBooksThroughThePlayableLookupAndSuggestsBooksInProgress() async throws {
        let assistant = FakeListeningAssistant()
        assistant.books = [BookEntity(id: "b1", title: "Dune", author: "Frank Herbert")]
        let query = BookEntityQuery()
        query.assistant = assistant

        #expect(try await query.entities(for: ["b1", "held"]).map(\.id) == ["b1"])
        #expect(try await query.suggestedEntities().map(\.id) == ["b1"])
        #expect(assistant.requests == ["playable b1,held", "inProgress 5"])
    }

    /// Siri reads the first three titles and counts the rest; the returned value still carries all of them.
    @Test func aSearchSpeaksThreeTitlesAndCountsTheRest() async throws {
        let titles = (1...10).map { "Book \($0)" }

        #expect(String(localized: SearchAudiobooksIntent.found(titles)) == "Found Book 1, Book 2, Book 3, and 7 more.")
        #expect(String(localized: SearchAudiobooksIntent.found(["Dune", "Emma"])) == "Found Dune and Emma.")

        let assistant = FakeListeningAssistant()
        assistant.books = titles.map { BookEntity(id: $0, title: $0, author: nil) }
        let intent = SearchAudiobooksIntent()
        intent.query = "book"
        intent.assistant = assistant
        #expect(try await intent.perform().value?.count == 10)
    }

    // MARK: - Widget buttons

    /// Neither widget button may bring the app to the front: that they do not is what the widget is for.
    @Test func theWidgetsButtonsStayInTheBackground() {
        #expect(PlayWidgetBookIntent.supportedModes == .background)
        #expect(PauseWidgetBookIntent.supportedModes == .background)
    }
}
