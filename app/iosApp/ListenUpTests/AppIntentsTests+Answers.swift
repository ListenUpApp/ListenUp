import Foundation
import ListenupContract
import Shared
import Testing
@testable import ListenUp
@testable import ListenUpActivityKit

// The App Intents suite, continued: Swift Testing runs an extension's tests as the suite's own, so these stay
// in its one serialized run. They install no App Intents dependency (each hands its fake straight to the
// type under test); a test that installs one belongs in AppIntentsTests.swift.
extension AppIntentsTests {

    // MARK: - The shared facade's answers, on their real path

    /// Every answer that carries a refusal throws it in the shared error's own words, so Siri never reports
    /// success on something the shared rules refused.
    @Test func everyAssistantAnswerCarryingARefusalThrowsItsSharedMessage() async throws {
        let answers = FakeAssistantAnswers()
        answers.bookList = AssistantBookList(books: [], refusal: sharedRefusal)
        answers.week = AssistantWeek(stats: nil, refusal: sharedRefusal)
        answers.shelfList = AssistantShelfList(shelves: [], refusal: sharedRefusal)
        answers.addition = AssistantShelfAddition(shelf: nil, wasAlreadyOnShelf: false, refusal: sharedRefusal)
        answers.change = AssistantPlayerChange(bookId: nil, bookTitle: nil, refusal: sharedRefusal)
        answers.chapterMove = AssistantChapterMove(chapter: nil, bookTitle: nil, refusal: sharedRefusal)
        let assistant = KotlinListeningAssistant { answers }
        let refused = IntentRefusal(message: sharedRefusal.message)

        await #expect(throws: refused) { _ = try await assistant.searchBooks(matching: "dune") }
        await #expect(throws: refused) { _ = try await assistant.booksInProgress(limit: nil) }
        await #expect(throws: refused) { _ = try await assistant.listeningWeek() }
        await #expect(throws: refused) { _ = try await assistant.ownShelves() }
        await #expect(throws: refused) { _ = try await assistant.shelve(bookId: "b1", onShelf: "s1") }
        await #expect(throws: refused) { _ = try await assistant.changeSpeed(to: 4) }
        await #expect(throws: refused) { _ = try await assistant.moveToChapter(9) }
    }

    @Test func theAssistantsBookAnswersMapToEntities() async throws {
        let answers = FakeAssistantAnswers()
        answers.bookList = AssistantBookList(books: [libraryBook("b1", title: "Dune")], refusal: nil)
        answers.playable = [libraryBook("b2", title: "Piranesi")]
        let assistant = KotlinListeningAssistant { answers }

        #expect(try await assistant.searchBooks(matching: "dune").map(\.title) == ["Dune"])
        #expect(try await assistant.booksInProgress(limit: 3).map(\.id) == ["b1"])
        #expect(try await assistant.playableBooks(ids: ["b2", "held"]).map(\.id) == ["b2"])
        #expect(answers.requests == ["search dune", "inProgress 3", "playable b2,held"])
    }

    @Test func theAssistantsWeekAndShelfAnswersMapToEntities() async throws {
        let answers = FakeAssistantAnswers()
        let stats = WeeklyStats(
            dailyBuckets: [],
            currentStreakDays: 4,
            longestStreakDays: 9,
            topGenres: [GenreShare(genreName: "Fantasy", totalSeconds: 60)],
            totalSecondsThisWeek: 7_200
        )
        answers.week = AssistantWeek(stats: stats, refusal: nil)
        let shelf = Shelf(
            id: ShelfId(value: "s1"), name: "Want to Read", description: nil, isPrivate: true, ownerId: "me",
            ownerDisplayName: "Me", bookCount: 2, totalDurationSeconds: 0, createdAtMs: 0, updatedAtMs: 0, covers: []
        )
        answers.shelfList = AssistantShelfList(shelves: [shelf], refusal: nil)
        answers.addition = AssistantShelfAddition(shelf: shelf, wasAlreadyOnShelf: true, refusal: nil)
        let assistant = KotlinListeningAssistant { answers }

        #expect(try await assistant.listeningWeek() == ListeningStatsEntity(
            currentStreakDays: 4, longestStreakDays: 9, secondsThisWeek: 7_200, topGenres: ["Fantasy"]
        ))
        let expected = ShelfEntity(id: "s1", name: "Want to Read", bookCount: 2, isPrivate: true)
        #expect(try await assistant.ownShelves() == [expected])
        #expect(try await assistant.shelve(bookId: "b1", onShelf: "s1")
            == ShelfAddition(shelf: expected, wasAlreadyOnShelf: true))
    }

    /// The player's book may be one restored after a restart, which the listener didn't open: each answer
    /// names it, and "the audiobook" stands in for a book with no title.
    @Test func theAssistantsPlayerAnswersNameTheBookTheyActedOn() async throws {
        let answers = FakeAssistantAnswers()
        let title = "The Girl Who Kicked the Hornet's Nest"
        answers.change = AssistantPlayerChange(bookId: "b1", bookTitle: title, refusal: nil)
        answers.chapterMove = AssistantChapterMove(
            chapter: validatedChapter(number: 2, title: "Track 2", of: 30),
            bookTitle: "The Girl Who Kicked the Hornet's Nest",
            refusal: nil
        )
        let assistant = KotlinListeningAssistant { answers }

        #expect(try await assistant.changeSpeed(to: 1.5) == "The Girl Who Kicked the Hornet's Nest")
        #expect(try await assistant.moveToChapter(2) == ChapterMove(
            number: 2, title: "Track 2", count: 30, bookTitle: "The Girl Who Kicked the Hornet's Nest"
        ))
        #expect(answers.requests == ["speed 1.5", "chapter 2"])

        answers.change = AssistantPlayerChange(bookId: "b1", bookTitle: nil, refusal: nil)
        #expect(try await assistant.changeSpeed(to: 1.5) == String(localized: "intents.the_audiobook"))
    }

    @Test func thePlayersPlayAndResumeThrowTheSharedRefusal() async throws {
        let answers = FakeAssistantAnswers()
        answers.started = AssistantStart(bookId: nil, bookTitle: nil, isStillStarting: false, refusal: sharedRefusal)
        answers.resumption = answers.started
        let controller = PlaybackController { answers }
        let refused = IntentRefusal(message: sharedRefusal.message)

        await #expect(throws: refused) { _ = try await controller.play(bookId: "held") }
        await #expect(throws: refused) { _ = try await controller.resume() }
    }

    @Test func thePlayersPlayAndResumeAnswerWhatPlays() async throws {
        let answers = FakeAssistantAnswers()
        let controller = PlaybackController { answers }

        #expect(try await controller.play(bookId: "b1") == StartedBook(
            bookId: "b1", spokenTitle: "Dune", isStillStarting: false
        ))
        #expect(try await controller.resume() == nil)
        answers.resumption = AssistantStart(bookId: "b2", bookTitle: nil, isStillStarting: true, refusal: nil)
        #expect(try await controller.resume() == StartedBook(
            bookId: "b2", spokenTitle: String(localized: "intents.the_audiobook"), isStillStarting: true
        ))
        #expect(answers.requests == ["play b1", "resume", "resume"])
    }

    @Test func thePlayersSleepTimerThrowsTheSharedRefusalOrNamesItsBook() async throws {
        let answers = FakeAssistantAnswers()
        answers.change = AssistantPlayerChange(bookId: nil, bookTitle: nil, refusal: sharedRefusal)
        let controller = PlaybackController { answers }

        await #expect(throws: IntentRefusal(message: sharedRefusal.message)) {
            _ = try await controller.setSleepTimer(minutes: nil, untilEndOfChapter: true, resumedBookId: nil)
        }

        answers.change = AssistantPlayerChange(bookId: "b7", bookTitle: "Dune", refusal: nil)
        let title = try await controller.setSleepTimer(minutes: 20, untilEndOfChapter: false, resumedBookId: "b7")
        #expect(title == "Dune")
        #expect(answers.requests == ["sleep nil true nil", "sleep 20 false b7"])
    }
}
