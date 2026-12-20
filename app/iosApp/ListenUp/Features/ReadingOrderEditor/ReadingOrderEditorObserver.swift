import Foundation
import ListenupContract
import Shared

/// Observes `ReadingOrderEditorViewModel`: one reading order's name, books and deletion, and the books to add to it.
/// Every change saves as it is made, so there is nothing here to save or discard.
@Observable
final class ReadingOrderEditorObserver {
    private(set) var isLoading = true
    /// The name field's own text, until it is committed.
    private(set) var name = ReadingOrderNameDraft()
    /// Why the last name was refused; the saved one stays.
    private(set) var nameError: String?
    private(set) var seriesName = ""
    private(set) var hasSubSeries = false
    private(set) var rows: [ReadingOrderRow] = []
    private(set) var isOnline = true
    private(set) var deletion: ReadingOrderDeletion?
    /// The list of books to add is open.
    private(set) var isAddingBooks = false
    private(set) var booksToAdd = AddBooksList()
    /// The sheet should close: the order is gone, or the reader is done.
    private(set) var didFinish = false

    /// The removals that can still be undone, newest last.
    private var removals: [Removal] = []
    /// The order's saved name, for the word that it was deleted.
    private var orderName = ""
    private var deleteNews = DeleteNews.none

    var canUndo: Bool { !removals.isEmpty }
    /// Delete was pressed, and the question waits to hear who follows the order: an open dialog keeps the sentence it
    /// opened with.
    var isCountingFollowers: Bool { deletion?.step == .counting }
    /// The question is open. Once deleting begins the dialog goes, and the sheet itself says so.
    var isConfirmingDelete: Bool { deletion?.step == .asking }
    var isDeleting: Bool { deletion?.step == .deleting }

    /// The reader's own delete, said once: whichever comes first of the order going and the event saying so. The sheet
    /// closes on the one and may never hear the other.
    private enum DeleteNews { case none, awaited, told }

    private struct Removal {
        let title: String
        let token: RemovedBookToken
    }

    private let viewModel: ReadingOrderEditorViewModel
    private let announce: @MainActor (String) -> Void
    private let bridge = FlowBridge()
    /// Subscribed only while the list is open: the shared code works the list out only for a collector.
    private let booksBridge = FlowBridge()

    convenience init(viewModel: ReadingOrderEditorViewModel) {
        self.init(
            viewModel: viewModel,
            states: viewModel.state.asAsyncSequence(),
            events: viewModel.events.asAsyncSequence(),
            announce: VoiceOverAnnouncement.post
        )
    }

    /// Over `states` and `events` of the caller's own, so a test can send them the way the ViewModel does.
    init<States: AsyncSequence, Events: AsyncSequence>(
        viewModel: ReadingOrderEditorViewModel, states: States, events: Events,
        announce: @escaping @MainActor (String) -> Void
    ) where States.Element == any ReadingOrderEditorUiState, Events.Element == any ReadingOrderEditorEvent {
        self.viewModel = viewModel
        self.announce = announce
        bridge.own(viewModel)
        bridge.bind(states) { [weak self] in self?.apply($0) }
        bridge.bind(events) { [weak self] in self?.handle($0) }
    }

    // MARK: - Name

    func typeName(_ text: String) {
        guard text != name.text else { return }
        name.type(text)
        if nameError != nil { viewModel.clearNameError() }
    }

    /// Saves a name typed since the last time, on leaving the field.
    func commitName() {
        if let typed = name.commit() { viewModel.commitName(name: typed) }
    }

    /// Done. The name is saved first, and `Finished` closes the sheet; refused, the sheet stays open to say so. Before
    /// the order is read, or while it is being deleted, there is nothing to save and no `Finished` to wait for.
    func finish() {
        guard !isLoading, !isDeleting else {
            didFinish = true
            return
        }
        // Committed: the field losing focus as the sheet closes must not save it a second time.
        _ = name.commit()
        viewModel.finish(name: name.text)
    }

    /// The sheet went some other way, swiped down for one: a name still being typed is saved too.
    func leave() {
        if !isLoading, !didFinish { viewModel.commitNameOnLeaving(name: name.text) }
    }

    // MARK: - Books

    /// A row was dropped. Shown moved at once, because `onMove` expects its data changed when it returns.
    func move(fromOffsets source: IndexSet, toOffset destination: Int) {
        guard let move = rows.move(fromOffsets: source, toOffset: destination) else { return }
        rows = rows.applying(move)
        viewModel.moveEntry(entryId: move.id, toIndex: Int32(move.toIndex))
    }

    func moveUp(_ id: String) { viewModel.moveUp(entryId: id) }
    func moveDown(_ id: String) { viewModel.moveDown(entryId: id) }
    func remove(_ id: String) { viewModel.removeEntry(entryId: id) }

    /// Puts the last removed book back where it was, and returns its title.
    @discardableResult
    func undoRemoval() -> String? {
        guard let removal = removals.popLast() else { return nil }
        viewModel.undoRemove(token: removal.token)
        return removal.title
    }

    // MARK: - Adding books

    func openAddBooks() {
        booksToAdd = AddBooksList()
        isAddingBooks = true
        booksBridge.bind(viewModel.addBooks) { [weak self] in self?.booksToAdd = AddBooksList($0) }
    }

    /// The list closed, with books added or without. What it showed stays until it has slid away.
    func closeAddBooks() {
        guard isAddingBooks else { return }
        isAddingBooks = false
        booksBridge.cancelAll()
        viewModel.clearBookPicker()
    }

    func searchBooks(_ query: String) { viewModel.changeBookQuery(query: query) }
    func toggleBook(_ id: String) { viewModel.toggleBook(bookId: id) }
    func addSelectedBooks() { viewModel.addSelectedBooks() }

    // MARK: - Deleting

    func openDelete() { viewModel.openDelete() }
    func dismissDelete() { viewModel.dismissDelete() }

    /// The reader's yes. SwiftUI may report the dialog closed before it runs its button, which would have withdrawn
    /// the question; opening it again does nothing when it is still open.
    func confirmDelete() {
        deleteNews = .awaited
        viewModel.openDelete()
        viewModel.confirmDelete()
    }

    // MARK: - State mapping

    func apply(_ state: any ReadingOrderEditorUiState) {
        switch state.sealedType() {
        case .loading: isLoading = true
        case .gone:
            if deleteNews == .awaited { tellDeleted(orderName) }
            didFinish = true
        case .ready(let readyType): show(readyType.value)
        }
    }

    private func show(_ ready: ReadingOrderEditorUiStateReady) {
        isLoading = false
        let savedName = ready.name
        orderName = savedName
        name.saved(savedName)
        showNameError(ready.nameError?.message)
        seriesName = ready.seriesName
        hasSubSeries = ready.hasSubSeries
        rows = ready.rows.map(ReadingOrderRow.init)
        isOnline = ready.isOnline
        let wasDeleting = isDeleting
        deletion = ready.deletion.map { ReadingOrderDeletion($0, orderName: savedName) }
        if isDeleting {
            deleteNews = .awaited
        } else if wasDeleting {
            // It failed, and the app has said why.
            deleteNews = .none
        }
    }

    private func tellDeleted(_ name: String) {
        deleteNews = .told
        announce(ReadingOrderEditorText.deleted(name))
    }

    private func showNameError(_ message: String?) {
        guard message != nameError else { return }
        nameError = message
        if let message { announce(message) }
    }

    func handle(_ event: any ReadingOrderEditorEvent) {
        switch event.sealedType() {
        case .moved(let movedType):
            let moved = movedType.value
            announce(ReadingOrderEditorText.moved(title: moved.title, position: moved.position, total: moved.total))
        case .removed(let removedType):
            let removed = removedType.value
            removals.append(Removal(title: removed.title, token: removed.undo))
            announce(ReadingOrderEditorText.removed(removed.title))
        case .booksAdded(let addedType):
            closeAddBooks()
            let count = Int(addedType.value.count)
            if count > 0 { announce(ReadingOrderEditorText.added(count)) }
        case .deleted(let deletedType):
            if deleteNews != .told { tellDeleted(deletedType.value.orderName) }
        case .finished:
            didFinish = true
        case .lifted, .dropped, .liftCancelled:
            // A drag here is the List's own: the shared lift is for platforms that draw theirs.
            break
        }
    }
}
