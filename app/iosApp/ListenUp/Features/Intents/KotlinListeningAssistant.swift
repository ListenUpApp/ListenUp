import Foundation
import ListenUpActivityKit
import ListenupContract
@preconcurrency import Shared

/// The app's `ListeningAssistant`: the shared `AssistantIntents`, whose every answer is a plain value or the
/// `AppError` that refused it (an `AppResult` can't be awaited across Swift Export), mapped to native values
/// at this one boundary. Registered with `AppDependencyManager` at launch (see `ListenUpApp`).
struct KotlinListeningAssistant: ListeningAssistant {

    private var intents: AssistantIntents { KoinHelper.shared.getAssistantIntents() }

    func searchBooks(matching query: String) async throws -> [BookEntity] {
        let answer = try await intents.searchBooks(query: query)
        try refuse(answer.refusal)
        return answer.books.map(BookEntity.from)
    }

    func booksInProgress(limit: Int?) async throws -> [BookEntity] {
        let answer = try await intents.continueListening(limit: limit.map { Int32(clamping: $0) })
        try refuse(answer.refusal)
        return answer.books.map(BookEntity.from)
    }

    func listeningWeek() async throws -> ListeningStatsEntity {
        let answer = try await intents.listeningStats()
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
        let answer = try await intents.myShelves()
        try refuse(answer.refusal)
        return answer.shelves.map(ShelfEntity.from)
    }

    func shelve(bookId: String, onShelf shelfId: String) async throws -> ShelfAddition {
        let answer = try await intents.addToShelf(bookId: bookId, shelfId: shelfId)
        try refuse(answer.refusal)
        guard let shelf = answer.shelf else { throw IntentRefusal.unanswered }
        return ShelfAddition(shelf: ShelfEntity.from(shelf), wasAlreadyOnShelf: answer.wasAlreadyOnShelf)
    }

    func changeSpeed(to speed: Double) async throws {
        try refuse(try await intents.setPlaybackSpeed(speed: Float(speed)))
    }

    func moveToChapter(_ number: Int) async throws -> ChapterMove {
        let answer = try await intents.goToChapter(chapterNumber: Int32(clamping: number))
        try refuse(answer.refusal)
        guard let move = answer.chapter else { throw IntentRefusal.unanswered }
        return ChapterMove(number: Int(move.number), title: move.chapter.title, count: Int(move.chapterCount))
    }

    /// Throws the shared refusal, told in its own words.
    private func refuse(_ refusal: (any AppError)?) throws {
        if let refusal { throw IntentRefusal(message: refusal.message) }
    }
}

extension IntentRefusal {
    /// An answer that carried neither a value nor a refusal: the shared contract rules it out, and Siri is
    /// told what any unexpected failure tells the listener.
    static var unanswered: IntentRefusal {
        IntentRefusal(message: String(localized: "error.unknown"))
    }
}
