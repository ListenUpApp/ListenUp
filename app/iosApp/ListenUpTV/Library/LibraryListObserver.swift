import Foundation
import ListenupContract
@preconcurrency import Shared

/// One list of the library on this television, as the shared `LibraryViewModel` sorts it.
///
/// It copies the list into Swift values only when `contentRevision` moves: the shared state comes again with every
/// position that is saved, and a library may hold thousands.
@Observable
final class LibraryListObserver<Row: Equatable> {
    private(set) var page: LibraryListPage = .loading
    private(set) var rows: [Row] = []
    /// Where each letter begins. Empty where the order isn't by name.
    private(set) var letters: [LetterRun] = []
    /// How far each book is, for a list that shows it.
    private(set) var status: [String: LibraryCardState] = [:]
    /// Which books are shown, and in what order.
    private(set) var choice = BookChoice()

    @ObservationIgnored private var contentRevision = ContentRevisionGate()
    private let viewModel: LibraryViewModel
    private let showsStatus: Bool
    private let list: (LibraryUiStateLoaded) -> [Row]
    private let runs: (LibraryUiStateLoaded) -> [LetterSection]
    private let bridge = FlowBridge()

    init(
        viewModel: LibraryViewModel = KoinHelper.shared.getLibraryViewModel(), showsStatus: Bool = false,
        list: @escaping (LibraryUiStateLoaded) -> [Row], letters: @escaping (LibraryUiStateLoaded) -> [LetterSection]
    ) {
        self.viewModel = viewModel
        self.showsStatus = showsStatus
        self.list = list
        runs = letters
        bridge.own(viewModel)
        bridge.bind(viewModel.uiState) { [weak self] in self?.apply($0) }
    }

    func onScreenVisible() { viewModel.onScreenVisible() }

    func refresh() { viewModel.onEvent(event: LibraryUiEventRefreshRequested.shared) }

    func show(_ filter: BookStatusFilter) {
        viewModel.onEvent(event: LibraryUiEventStatusFilterChanged(filter: filter))
    }

    /// Sorts the books by this, or turns the order round where they already are.
    func sort(by category: SortCategory) {
        viewModel.onEvent(
            event: category == choice.category
                ? LibraryUiEventBooksDirectionToggled.shared : LibraryUiEventBooksCategoryChanged(category: category)
        )
    }

    private func apply(_ state: LibraryUiState) {
        switch state.sealedType() {
        case .loading: page = .loading
        case .error(let failure): page = .failed(failure.value.message)
        case .loaded(let loadedType):
            let loaded = loadedType.value
            if contentRevision.advance(to: loaded.contentRevision) {
                rows = list(loaded)
                letters = runs(loaded).map { LetterRun($0) }
            }
            if showsStatus {
                let next = LibraryCardState.byBook(loaded.bookStatus)
                if next != status { status = next }
                let nextChoice = BookChoice(
                    filter: loaded.statusFilter, category: loaded.booksSortState.category,
                    direction: loaded.booksSortState.direction
                )
                if nextChoice != choice { choice = nextChoice }
            }
            let next = LibraryListPage(
                hasRows: !rows.isEmpty, isLibraryEmpty: loaded.isEmpty, isArriving: loaded.isLibraryArriving,
                isFiltered: showsStatus && loaded.statusFilter != .all
            )
            if next != page { page = next }
        }
    }
}

/// Which books are shown, and in what order.
struct BookChoice: Equatable {
    var filter: BookStatusFilter = .all
    var category: SortCategory = .title
    var direction: SortDirection = .ascending
}

/// What a list of the library shows.
enum LibraryListPage: Equatable {
    case loading
    /// The first books are on their way.
    case arriving
    /// No books on the server yet.
    case empty
    /// There are books, but nothing of this kind.
    case nothingHere
    /// There are books, but none like the ones they asked to see.
    case noMatch
    case rows
    case failed(String)

    init(hasRows: Bool, isLibraryEmpty: Bool, isArriving: Bool, isFiltered: Bool = false) {
        self = if hasRows {
            .rows
        } else if isFiltered, !isLibraryEmpty {
            // Before anything else: the choice has to stay in reach, or there is no way back out of it.
            .noMatch
        } else if isArriving {
            .arriving
        } else {
            isLibraryEmpty ? .empty : .nothingHere
        }
    }
}
