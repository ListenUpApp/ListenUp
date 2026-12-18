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

    @MainActor
    func perform() async throws -> some ReturnsValue<ShelfEntity> & ProvidesDialog {
        let addition = try await assistant.shelve(bookId: book.id, onShelf: shelf.id)
        let title = book.title ?? ""
        let dialog: LocalizedStringResource = addition.wasAlreadyOnShelf
            ? .intentsAddToShelfAlready(title, addition.shelf.name)
            : .intentsAddToShelfAdded(title, addition.shelf.name)
        return .result(value: addition.shelf, dialog: IntentDialog(dialog))
    }
}
