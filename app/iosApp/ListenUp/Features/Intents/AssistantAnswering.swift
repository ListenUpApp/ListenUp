import Foundation
import ListenUpActivityKit
@preconcurrency import ListenupContract
@preconcurrency import Shared

/// The shared assistant's answers, exactly as `AssistantIntents` (in `:app:sharedLogic`) gives them: each a
/// plain value carrying what was asked for or the `AppError` that refused it, since an `AppResult` can't be
/// awaited across Swift Export. The Kotlin facade conforms as it is; tests answer with canned values, so the
/// one place a refusal becomes a thrown `IntentRefusal` (`KotlinListeningAssistant`, `PlaybackController`)
/// is tested on its real path.
protocol AssistantAnswering {
    func searchBooks(query: String) async throws -> AssistantBookList
    func continueListening(limit: Int32?) async throws -> AssistantBooksInProgress
    func playableBooks(bookIds: [String]) async throws -> [BookListItem]
    func listeningStats() async throws -> AssistantWeek
    func myShelves() async throws -> AssistantShelfList
    func addToShelf(bookId: String, shelfId: String) async throws -> AssistantShelfAddition
    func setPlaybackSpeed(speed: Float) async throws -> AssistantPlayerChange
    func goToChapter(chapterNumber: Int32) async throws -> AssistantChapterMove
    func setSleepTimer(minutes: Int32?, untilEndOfChapter: Bool, resumedBookId: String?) async throws
        -> AssistantPlayerChange
    func playBook(bookId: String) async throws -> AssistantStart
    func resume() async throws -> AssistantStart
}

extension AssistantIntents: AssistantAnswering {}

/// Throws the shared refusal, told in its own words.
func refuse(_ refusal: (any AppError)?) throws {
    if let refusal { throw IntentRefusal(message: refusal.message) }
}

extension IntentRefusal {
    /// An answer that carried neither a value nor a refusal: the shared contract rules it out, and Siri is
    /// told what any unexpected failure tells the listener.
    static var unanswered: IntentRefusal {
        IntentRefusal(message: String(localized: "error.unknown"))
    }
}

/// A book's title as Siri says it, or "the audiobook" when this device has none for it.
func spokenTitle(_ title: String?) -> String {
    title ?? String(localized: "intents.the_audiobook")
}
