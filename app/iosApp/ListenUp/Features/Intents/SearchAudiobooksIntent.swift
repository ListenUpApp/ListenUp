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

    /// How the intent reads in the Shortcuts editor (https://developer.apple.com/documentation/appintents/parametersummary).
    static var parameterSummary: some ParameterSummary {
        Summary("Search audiobooks for \(\.$query)")
    }

    @MainActor
    func perform() async throws -> some ReturnsValue<[BookEntity]> & ProvidesDialog {
        let books = try await assistant.searchBooks(matching: query)
        let dialog: LocalizedStringResource = books.isEmpty
            ? .intentsSearchNone(query)
            : Self.found(books.map { spokenTitle($0.title) })
        return .result(value: books, dialog: IntentDialog(dialog))
    }

    /// How many titles Siri reads out; the rest are counted, and every match is still in the returned value.
    static let spokenTitleCount = 3

    /// What Siri says about the books found: the first few by title, and how many more there are.
    static func found(_ titles: [String]) -> LocalizedStringResource {
        guard titles.count > spokenTitleCount else {
            return .intentsSearchFound(ListFormatter.localizedString(byJoining: titles))
        }
        let spoken = titles.prefix(spokenTitleCount).joined(separator: ", ")
        return .intentsSearchFoundMore(spoken, Int32(clamping: titles.count - spokenTitleCount))
    }
}
