import AppIntents

/// "Add to Shelf" — puts an audiobook on one of the listener's own shelves. The counterpart of Android's
/// `addToShelf`: the shelf is offered only from the listener's own (`ShelfEntityQuery`), a book held for
/// review is refused by the shared shelf write, and a book already on the shelf is an answer that says so,
/// not an error.
struct AddToShelfIntent: AppIntent {
    static let title: LocalizedStringResource = "intents.add_to_shelf_title"
    static let description = IntentDescription("intents.add_to_shelf_description")

    @Parameter(title: "intents.add_to_shelf_book")
    var book: BookEntity

    @Parameter(title: "intents.add_to_shelf_shelf")
    var shelf: ShelfEntity

    @Dependency var assistant: any ListeningAssistant

    /// How the intent reads in the Shortcuts editor (https://developer.apple.com/documentation/appintents/parametersummary).
    static var parameterSummary: some ParameterSummary {
        Summary("Add \(\.$book) to \(\.$shelf)")
    }

    @MainActor
    func perform() async throws -> some ReturnsValue<ShelfEntity> & ProvidesDialog {
        let addition = try await assistant.shelve(bookId: book.id, onShelf: shelf.id)
        let dialog = Self.dialog(
            bookTitle: book.title, shelfName: addition.shelf.name, wasAlreadyOn: addition.wasAlreadyOnShelf
        )
        return .result(value: addition.shelf, dialog: IntentDialog(dialog))
    }

    /// What Siri says: the book by title, or "the audiobook" when it has none, and whether it was already there.
    static func dialog(bookTitle: String?, shelfName: String, wasAlreadyOn: Bool) -> LocalizedStringResource {
        switch (bookTitle, wasAlreadyOn) {
        case let (title?, true): .intentsAddToShelfAlready(title, shelfName)
        case let (title?, false): .intentsAddToShelfAdded(title, shelfName)
        case (nil, true): .intentsAddToShelfAlreadyUntitled(shelfName)
        case (nil, false): .intentsAddToShelfAddedUntitled(shelfName)
        }
    }
}
