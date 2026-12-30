import Foundation
import ListenUpActivityKit
import ListenupContract
@preconcurrency import Shared

/// The app's `ListeningAssistant`: the shared `AssistantIntents` (through `AssistantAnswering`), whose every
/// answer is a plain value or the `AppError` that refused it, mapped to native values at this one boundary.
/// Registered with `AppDependencyManager` at launch (see `ListenUpApp`).
struct KotlinListeningAssistant: ListeningAssistant {

    /// The answers' source, resolved per call: Koin is started after the dependency is registered.
    private let answers: @MainActor @Sendable () async throws -> any AssistantAnswering

    init(answers: @escaping @MainActor @Sendable () async throws -> any AssistantAnswering = {
        try ProfileHost.shared.requireLibrary()
        return Dependencies.shared.assistantIntents
    }) {
        self.answers = answers
    }

    func searchBooks(matching query: String) async throws -> [BookEntity] {
        let answer = try await answers().searchBooks(query: query)
        try refuse(answer.refusal)
        return answer.books.map(BookEntity.from)
    }

    func booksInProgress(limit: Int?) async throws -> BooksInProgress {
        let answer = try await answers().continueListening(limit: limit.map { Int32(clamping: $0) })
        try refuse(answer.refusal)
        return BooksInProgress(books: answer.books.map(BookEntity.from), names: answer.names)
    }

    func playableBooks(ids: [String]) async throws -> [BookEntity] {
        try await answers().playableBooks(bookIds: ids).map(BookEntity.from)
    }

    func listeningWeek() async throws -> ListeningStatsEntity {
        let answer = try await answers().listeningStats()
        try refuse(answer.refusal)
        guard let week = answer.stats else { throw IntentRefusal.unanswered }
        return ListeningStatsEntity(
            currentStreakDays: Int(week.currentStreakDays),
            longestStreakDays: Int(week.longestStreakDays),
            secondsThisWeek: Int(week.totalSecondsThisWeek),
            topGenres: week.topGenres.map(\.genreName)
        )
    }

    func ownShelves() async throws -> [ShelfEntity] {
        let answer = try await answers().myShelves()
        try refuse(answer.refusal)
        return answer.shelves.map(ShelfEntity.from)
    }

    func shelve(bookId: String, onShelf shelfId: String) async throws -> ShelfAddition {
        let answer = try await answers().addToShelf(bookId: bookId, shelfId: shelfId)
        try refuse(answer.refusal)
        guard let shelf = answer.shelf else { throw IntentRefusal.unanswered }
        return ShelfAddition(shelf: ShelfEntity.from(shelf), wasAlreadyOnShelf: answer.wasAlreadyOnShelf)
    }

    func changeSpeed(to speed: Double) async throws -> String {
        let answer = try await answers().setPlaybackSpeed(speed: Float(speed))
        try refuse(answer.refusal)
        return spokenTitle(answer.bookTitle)
    }

    func moveToChapter(_ number: Int) async throws -> ChapterMove {
        let answer = try await answers().goToChapter(chapterNumber: Int32(clamping: number))
        try refuse(answer.refusal)
        guard let move = answer.chapter else { throw IntentRefusal.unanswered }
        return ChapterMove(
            number: Int(move.number),
            title: move.chapter.title,
            count: Int(move.chapterCount),
            bookTitle: spokenTitle(answer.bookTitle)
        )
    }
}
