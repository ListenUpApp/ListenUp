import AppIntents
import Foundation

/// Resolves `BookEntity` values for App Intents / Siri — the "Play <book>" and "Add to Shelf" path.
///
/// A spoken or typed phrase is matched by the assistant's own search (`ListeningAssistant.searchBooks`), the
/// shared playable search Android's assistant uses: offline-first, best match first, capped at 10 so Siri's
/// disambiguation list stays usable, and never a book held for review, which can be neither played nor
/// shelved.
struct BookEntityQuery: EntityStringQuery {
    @Dependency var assistant: any ListeningAssistant

    /// Title-or-author match for a spoken/typed phrase. A blank phrase matches nothing (the shared search
    /// refuses one; resolution simply has no candidates).
    func entities(matching string: String) async throws -> [BookEntity] {
        guard !string.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return [] }
        return try await assistant.searchBooks(matching: string)
    }

    /// Re-hydrate known entity ids (Shortcuts persists the selected book by id). Missing ids — a book
    /// deleted since the shortcut was built — drop out, and so does a book held for review since, which
    /// can be neither played nor shelved.
    func entities(for identifiers: [String]) async throws -> [BookEntity] {
        try await assistant.playableBooks(ids: identifiers)
    }

    /// Suggestions shown in the Shortcuts editor: the books in progress, as Continue Listening lists them.
    func suggestedEntities() async throws -> [BookEntity] {
        try await assistant.booksInProgress(limit: 5).books
    }
}
