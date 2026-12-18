import ListenUpActivityKit

/// What the assistant App Intents ask of the app: the requests Android's assistant functions make, over the
/// same shared rules (`AssistantIntents` in `:app:sharedLogic`), answered in native values. A refusal is thrown
/// as an `IntentRefusal` carrying the shared error's message, so Siri says what Android's assistant is told.
///
/// The app registers its Kotlin-backed implementation (`KotlinListeningAssistant`) with
/// `AppDependencyManager` at launch; tests install a fake through the intents' `@Dependency`.
@MainActor
protocol ListeningAssistant: Sendable {
    /// The playable books best matching `query`, best first; never a book held for review.
    func searchBooks(matching query: String) async throws -> [BookEntity]

    /// Up to `limit` books in progress (5 when nil), most recently played first.
    func booksInProgress(limit: Int?) async throws -> [BookEntity]

    /// The listener's own streaks, this week's listening and top genres.
    func listeningWeek() async throws -> ListeningStatsEntity

    /// The listener's own shelves, most recently changed first; never a collection.
    func ownShelves() async throws -> [ShelfEntity]

    /// Put the book on one of the listener's own shelves.
    func shelve(bookId: String, onShelf shelfId: String) async throws -> ShelfAddition

    /// Play the loaded book at `speed`, refused outside 0.5–3.0 rather than clamped.
    func changeSpeed(to speed: Double) async throws

    /// Move the loaded book to the start of chapter `number`, counted from 1.
    func moveToChapter(_ number: Int) async throws -> ChapterMove
}

/// A book on one of the listener's shelves, after it was asked to be added.
struct ShelfAddition: Equatable, Sendable {
    let shelf: ShelfEntity
    /// The book was already there, so nothing changed.
    let wasAlreadyOnShelf: Bool
}

/// The chapter the loaded book moved to.
struct ChapterMove: Equatable, Sendable {
    /// Counted from 1, as a person says it.
    let number: Int
    let title: String
    let count: Int
}
