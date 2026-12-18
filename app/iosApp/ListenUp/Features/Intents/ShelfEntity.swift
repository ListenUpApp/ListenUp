import AppIntents
import Foundation
@preconcurrency import Shared

/// One of the listener's own shelves, as App Intents, Siri and Shortcuts see it: what "Add to Shelf" puts
/// a book on and "List My Shelves" answers. Never a collection, and never another listener's shelf — the
/// query offers only what `ListeningAssistant.ownShelves()` answers.
struct ShelfEntity: AppEntity, Equatable {
    static let typeDisplayRepresentation: TypeDisplayRepresentation = "intents.shelf_type"
    static let defaultQuery = ShelfEntityQuery()

    let id: String
    let name: String
    let bookCount: Int
    let isPrivate: Bool

    var displayRepresentation: DisplayRepresentation {
        DisplayRepresentation(
            title: "\(name)",
            subtitle: bookCount == 1 ? .commonBookCount(1) : .commonBooksCount(Int32(clamping: bookCount))
        )
    }
}

extension ShelfEntity {
    /// Pure projection of a shared `Shelf`; `idString` is `ShelfId.value` read as a plain `String`.
    static func from(_ shelf: Shelf) -> ShelfEntity {
        ShelfEntity(id: shelf.idString, name: shelf.name, bookCount: Int(shelf.bookCount), isPrivate: shelf.isPrivate)
    }
}

/// Resolves `ShelfEntity` values from the listener's own shelves: by id (Shortcuts persists the chosen shelf),
/// by name (Siri's spoken "add it to Want to Read"), and as the editor's suggestions.
struct ShelfEntityQuery: EntityStringQuery {
    @Dependency var assistant: any ListeningAssistant

    func entities(for identifiers: [String]) async throws -> [ShelfEntity] {
        let wanted = Set(identifiers)
        return try await assistant.ownShelves().filter { wanted.contains($0.id) }
    }

    func entities(matching string: String) async throws -> [ShelfEntity] {
        try await assistant.ownShelves().filter { $0.name.localizedStandardContains(string) }
    }

    func suggestedEntities() async throws -> [ShelfEntity] {
        try await assistant.ownShelves()
    }
}
