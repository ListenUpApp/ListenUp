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
    /// Whether the connected server takes books added, moved and removed.
    private(set) var booksEditing = OptionAvailability.available
    /// Whether it takes parts of books.
    private(set) var partsEditing = OptionAvailability.available
    private(set) var deletion: ReadingOrderDeletion?
    /// The list of books to add is open.
    private(set) var isAddingBooks = false
    private(set) var booksToAdd = AddBooksList()
    /// The sheet should close: the order is gone, or the reader is done.
    private(set) var didFinish = false
    /// Where the list should go, and VoiceOver with it: a name Done was refused, or a book put back.
    private(set) var reveal: ReadingOrderReveal?

    /// The order's books as they are now. `rows` is what the list shows, which waits while a row is being dragged.
    private var latestRows: [ReadingOrderRow] = []
    private var dropWait: Task<Void, Never>?
    /// Whether a row is being dragged, which only the list knows.
    @ObservationIgnored var isDragging: () -> Bool = { false }
    /// The changes that can still be undone, newest last.
    private var undoable: [Change] = []
    /// The title of a book being put back, until its row is here to show.
    private var returningTitle: String?
    /// Done was pressed, and the name is on its way to being saved or refused.
    private var isFinishing = false
    /// The order's saved name, whatever is being typed: for the delete question, and the word that it was deleted.
    private(set) var orderName = ""
    private var deleteNews = DeleteNews.none

    var canUndo: Bool { !undoable.isEmpty }
    /// What Undo takes back: "Undo removing Elantris".
    var undoLabel: String? {
        switch undoable.last {
        case .removal(let title, _): ReadingOrderEditorText.undoRemoving(title)
        case .addition(let undoWords, _): undoWords
        case nil: nil
        }
    }
    /// Delete was pressed, and the question waits to hear who follows the order: an open dialog keeps the sentence it
    /// opened with.
    var isCountingFollowers: Bool { deletion?.step == .counting }
    /// The question is open. Once deleting begins the dialog goes, and the sheet itself says so.
    var isConfirmingDelete: Bool { deletion?.step == .asking }
    var isDeleting: Bool { deletion?.step == .deleting }
    /// Not while the followers are counted either: the list of books would cover the button the question opens from.
    var canAddBooks: Bool { !isCountingFollowers && !isDeleting }
    /// Whether the books can be moved and removed.
    var canEditBooks: Bool { booksEditing.isAvailable && !isDeleting }
    /// Whether a part of a book can be added, and one in the order changed.
    var canEditParts: Bool { canEditBooks && partsEditing.isAvailable }

    /// The reader's own delete, said once: whichever comes first of the order going and the event saying so. The sheet
    /// closes on the one and may never hear the other.
    private enum DeleteNews { case none, awaited, told }

    private enum Change {
        case removal(title: String, token: RemovedBookToken)
        case addition(undoWords: String, token: PartsAddedToken)
    }

    /// The chooser of a part's chapters, over the order or the list of books to add.
    let partChooser: PartChooserObserver

    private let editing: any ReadingOrderEditing
    private let announce: @MainActor (String) -> Void
    private let bridge = FlowBridge()
    /// Subscribed only while the list is open: the shared code works the list out only for a collector.
    private let booksBridge = FlowBridge()
    private let bindBooks: (FlowBridge, @escaping @MainActor (any AddBooksUiState) -> Void) -> Void

    convenience init(viewModel: ReadingOrderEditorViewModel) {
        self.init(
            editing: viewModel,
            states: viewModel.state.asAsyncSequence(),
            events: viewModel.events.asAsyncSequence(),
            books: { viewModel.addBooks.asAsyncSequence() },
            announce: VoiceOverAnnouncement.post
        )
        bridge.own(viewModel)
        bridge.bind(viewModel.partChooser) { [weak self] in self?.partChooser.apply($0) }
        bridge.bind(viewModel.partsAdded) { [weak self] in self?.handle($0) }
    }

    /// Over flows of the caller's own, so a test can send what the ViewModel does and see what it is asked.
    init<States: AsyncSequence, Events: AsyncSequence, Books: AsyncSequence>(
        editing: any ReadingOrderEditing, states: States, events: Events, books: @escaping () -> Books,
        announce: @escaping @MainActor (String) -> Void
    ) where States.Element == any ReadingOrderEditorUiState, Events.Element == any ReadingOrderEditorEvent,
        Books.Element == any AddBooksUiState {
        self.editing = editing
        self.announce = announce
        partChooser = PartChooserObserver(editing: editing, announce: announce)
        bindBooks = { bridge, show in bridge.bind(books(), to: show) }
        bridge.bind(states) { [weak self] in self?.apply($0) }
        bridge.bind(events) { [weak self] in self?.handle($0) }
    }

    // MARK: - Name

    func typeName(_ text: String) {
        guard text != name.text else { return }
        name.type(text)
        isFinishing = false
        if nameError != nil { editing.clearNameError() }
    }

    /// Saves a name typed since the last time, on leaving the field.
    func commitName() {
        if let typed = name.commit() { editing.commitName(name: typed) }
    }

    /// Done. The name is saved first, and `Finished` closes the sheet; refused, the sheet stays open to say so. Before
    /// the order is read, or while it is being deleted, there is nothing to save and no `Finished` to wait for.
    func finish() {
        guard !isLoading, !isDeleting else {
            didFinish = true
            return
        }
        // Committed: the field losing focus as the sheet closes must not save it a second time.
        let isSameName = name.commit() == nil
        if let nameError, isSameName {
            // The same name again: the shared state won't change, so this press has to be answered here.
            announce(nameError)
            show(.name)
        } else {
            isFinishing = true
        }
        editing.finish(name: name.text)
    }

    /// The sheet went some other way, swiped down for one: a name still being typed is saved too.
    func leave() {
        if !isLoading, !didFinish { editing.commitNameOnLeaving(name: name.text) }
    }

    // MARK: - Books

    /// A row was dropped. Shown moved at once, because `onMove` expects its data changed when it returns.
    ///
    /// It was dropped in the list as it was when the drag began, and books may have come or gone since.
    func move(fromOffsets source: IndexSet, toOffset destination: Int) {
        guard let move = rows.move(fromOffsets: source, toOffset: destination, in: latestRows) else { return }
        latestRows = latestRows.applying(move)
        rows = latestRows
        editing.moveEntry(entryId: move.id, toIndex: Int32(move.toIndex))
    }

    func moveUp(_ id: String) { editing.moveUp(entryId: id) }
    func moveDown(_ id: String) { editing.moveDown(entryId: id) }
    func moveToTop(_ id: String) { editing.moveToTop(entryId: id) }
    func moveToBottom(_ id: String) { editing.moveToBottom(entryId: id) }
    func remove(_ id: String) { editing.removeEntry(entryId: id) }

    /// Takes back the last change: a removed book goes back where it was, and the list to it once it is there. Parts
    /// that were added go, with the books added together with them.
    func undo() {
        switch undoable.popLast() {
        case .removal(let title, let token):
            returningTitle = title
            editing.undoRemove(token: token)
        case .addition(_, let token):
            editing.undoPartsAdded(token: token)
        case nil:
            break
        }
    }

    // MARK: - Adding books

    func openAddBooks() {
        booksToAdd = AddBooksList()
        isAddingBooks = true
        bindBooks(booksBridge) { [weak self] in self?.booksToAdd = AddBooksList($0) }
    }

    /// The reader left the list without adding, which forgets the choice.
    func closeAddBooks() {
        guard isAddingBooks else { return }
        hideAddBooks()
        editing.clearBookPicker()
    }

    /// The list goes, and what it showed stays until it has slid away. The choice is the shared code's: books that
    /// couldn't be added are chosen again.
    private func hideAddBooks() {
        guard isAddingBooks else { return }
        isAddingBooks = false
        partChooser.close()
        booksBridge.cancelAll()
    }

    func searchBooks(_ query: String) { editing.changeBookQuery(query: query) }
    func toggleBook(_ id: String) { editing.toggleBook(bookId: id) }
    /// The whole book again, instead of the parts chosen of it.
    func chooseWholeBook(_ id: String) { editing.chooseWholeBook(bookId: id) }
    func addSelectedBooks() { editing.addSelectedBooks() }

    // MARK: - Deleting

    func openDelete() { editing.openDelete() }
    func dismissDelete() { editing.dismissDelete() }

    /// The reader's yes. SwiftUI may report the dialog closed before it runs its button, which would have withdrawn
    /// the question; opening it again does nothing when it is still open.
    func confirmDelete() {
        deleteNews = .awaited
        editing.openDelete()
        editing.confirmDelete()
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
        let before = latestRows
        latestRows = ready.rows.map { ReadingOrderRow($0, offersPart: ready.offersPartOf(row: $0)) }
        showLatestRows()
        showReturned(since: before)
        isOnline = ready.isOnline
        booksEditing = OptionAvailability(ready.editing)
        partsEditing = OptionAvailability(ready.partsSupport)
        let (wasDeleting, wasCounting) = (isDeleting, isCountingFollowers)
        deletion = ready.deletion.map { ReadingOrderDeletion($0, orderName: savedName) }
        if isCountingFollowers, !wasCounting { announce(String(localized: "common.accessibility_loading")) }
        if isDeleting {
            deleteNews = .awaited
        } else if wasDeleting {
            // It failed, and the app has said why.
            deleteNews = .none
        }
    }

    /// The list holds still under a dragged row: a book arriving or going would leave it drawing, and dropping,
    /// another. It catches up once the row is down.
    private func showLatestRows() {
        guard isDragging() else {
            rows = latestRows
            return
        }
        guard dropWait == nil else { return }
        dropWait = Task { [weak self] in
            while self?.isDragging() == true { try? await Task.sleep(for: .milliseconds(100)) }
            self?.dropWait = nil
            self?.showLatestRows()
        }
    }

    private func tellDeleted(_ name: String) {
        deleteNews = .told
        announce(ReadingOrderEditorText.deleted(name))
    }

    private func showNameError(_ message: String?) {
        guard message != nameError else { return }
        nameError = message
        guard let message else { return }
        announce(message)
        if isFinishing { show(.name) }
        isFinishing = false
    }

    /// The book Undo put back has a row again, by a new entry.
    private func showReturned(since before: [ReadingOrderRow]) {
        guard let title = returningTitle else { return }
        let known = Set(before.map(\.id))
        guard let row = latestRows.first(where: { $0.title == title && !known.contains($0.id) }) else { return }
        returningTitle = nil
        announce(ReadingOrderEditorText.moved(
            title: row.title, position: Int32(row.number), total: Int32(latestRows.count)
        ))
        show(.row(row.id))
    }

    private func show(_ place: ReadingOrderReveal.Place) {
        reveal = ReadingOrderReveal(place: place, count: (reveal?.count ?? 0) + 1)
    }

    /// Parts are in the order, from the chooser or the list of books; or an Undo of them couldn't be saved.
    func handle(_ added: PartsAdded) {
        hideAddBooks()
        let (names, bookCount) = (Array(added.names), Int(added.bookCount))
        undoable.append(.addition(
            undoWords: ReadingOrderEditorText.undoAdding(partNames: names, bookCount: bookCount), token: added.undo
        ))
        announce(PartChooserText.added(partNames: names, bookCount: bookCount))
    }

    func handle(_ event: any ReadingOrderEditorEvent) {
        switch event.sealedType() {
        case .moved(let movedType):
            let moved = movedType.value
            announce(ReadingOrderEditorText.moved(title: moved.title, position: moved.position, total: moved.total))
        case .removed(let removedType):
            let removed = removedType.value
            // Or it is an Undo that couldn't be saved, and the book isn't coming.
            returningTitle = nil
            undoable.append(.removal(title: removed.title, token: removed.undo))
            announce(ReadingOrderEditorText.removed(removed.title))
        case .booksAdded(let addedType):
            hideAddBooks()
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
