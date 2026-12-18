import AppIntents
import Foundation

/// "Continue Listening" — the books the listener is in the middle of, most recently played first, as Home's
/// Continue Listening lists them. The counterpart of Android's `getContinueListening`: up to `limit` books,
/// five when not given, a limit outside 1–20 refused by the shared rule.
struct ContinueListeningIntent: AppIntent {
    static let title: LocalizedStringResource = "intents.continue_listening_title"
    static let description = IntentDescription("intents.continue_listening_description")

    @Parameter(title: "intents.continue_listening_limit")
    var limit: Int?

    @Dependency var assistant: any ListeningAssistant

    @MainActor
    func perform() async throws -> some ReturnsValue<[BookEntity]> & ProvidesDialog {
        let books = try await assistant.booksInProgress(limit: limit)
        let dialog: LocalizedStringResource = books.isEmpty
            ? .intentsContinueListeningNone
            : .intentsContinueListeningSome(ListFormatter.localizedString(byJoining: books.compactMap(\.title)))
        return .result(value: books, dialog: IntentDialog(dialog))
    }
}
