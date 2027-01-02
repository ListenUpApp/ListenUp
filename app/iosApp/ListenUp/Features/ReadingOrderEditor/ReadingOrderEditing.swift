import Shared

/// What the editor asks of the shared code. `ReadingOrderEditorViewModel` is the one that answers; a test puts its own
/// in its place to see that each thing the reader does gets there.
protocol ReadingOrderEditing: AnyObject {
    func commitName(name: String)
    func commitNameOnLeaving(name: String)
    func finish(name: String)
    func clearNameError()

    func moveEntry(entryId: String, toIndex: Int32)
    func moveUp(entryId: String)
    func moveDown(entryId: String)
    func moveToTop(entryId: String)
    func moveToBottom(entryId: String)
    func removeEntry(entryId: String)
    func undoRemove(token: RemovedBookToken)

    func changeBookQuery(query: String)
    func toggleBook(bookId: String)
    func addSelectedBooks()
    func chooseWholeBook(bookId: String)
    func clearBookPicker()

    func onPartChooserEvent(event: any PartChooserEvent)
    func undoPartsAdded(token: PartsAddedToken)

    func openDelete()
    func dismissDelete()
    func confirmDelete()
}

extension ReadingOrderEditorViewModel: ReadingOrderEditing {}
