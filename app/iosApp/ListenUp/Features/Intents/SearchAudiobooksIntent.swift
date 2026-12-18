import AppIntents
import Foundation

/// "Search Audiobooks" — finds the playable books in the listener's library matching a phrase and returns
/// them, so a shortcut or Apple Intelligence can act on the result (play one, add one to a shelf). The
/// counterpart of Android's `searchAudiobooks`; `OpenSearchIntent` beside it opens the Search screen instead.
///
/// Held books never appear: the search is the shared playable one. A blank phrase is refused with the shared
/// rule's words rather than answered with nothing.
struct SearchAudiobooksIntent: AppIntent {
    static let title: LocalizedStringResource = "intents.search_title"
    static let description = IntentDescription("intents.search_description")

    @Parameter(title: "intents.search_query")
    var query: String

    @Dependency var assistant: any ListeningAssistant

    @MainActor
    func perform() async throws -> some ReturnsValue<[BookEntity]> & ProvidesDialog {
        let books = try await assistant.searchBooks(matching: query)
        let dialog: LocalizedStringResource = books.isEmpty
            ? .intentsSearchNone(query)
            : .intentsSearchFound(ListFormatter.localizedString(byJoining: books.compactMap(\.title)))
        return .result(value: books, dialog: IntentDialog(dialog))
    }
}
