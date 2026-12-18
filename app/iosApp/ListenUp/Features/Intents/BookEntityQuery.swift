import AppIntents
import Foundation
@preconcurrency import Shared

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

    /// Re-hydrate known entity ids (Shortcuts persists the selected book by id).
    /// Missing ids — a book deleted since the shortcut was built — drop out.
    func entities(for identifiers: [String]) async throws -> [BookEntity] {
        var results: [BookEntity] = []
        for id in identifiers {
            if let item = try await Dependencies.shared.bookRepository.getBookListItem(id: id) {
                results.append(BookEntity.from(item))
            }
        }
        return results
    }

    /// Suggestions shown in the Shortcuts editor. The search treats a blank query as "no match", so this is
    /// intentionally empty rather than a catalog dump — title resolution happens on the spoken phrase.
    func suggestedEntities() async throws -> [BookEntity] {
        []
    }
}
