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
    /// How far each book is, for a list that shows it.
    private(set) var status: [String: LibraryCardState] = [:]

    @ObservationIgnored private var contentRevision = ContentRevisionGate()
    private let viewModel: LibraryViewModel
    private let showsStatus: Bool
    private let list: (LibraryUiStateLoaded) -> [Row]
    private let bridge = FlowBridge()

    init(
        viewModel: LibraryViewModel = KoinHelper.shared.getLibraryViewModel(), showsStatus: Bool = false,
        list: @escaping (LibraryUiStateLoaded) -> [Row]
    ) {
        self.viewModel = viewModel
        self.showsStatus = showsStatus
        self.list = list
        bridge.own(viewModel)
        bridge.bind(viewModel.uiState) { [weak self] in self?.apply($0) }
    }

    func onScreenVisible() { viewModel.onScreenVisible() }

    func refresh() { viewModel.onEvent(event: LibraryUiEventRefreshRequested.shared) }

    private func apply(_ state: LibraryUiState) {
        switch state.sealedType() {
        case .loading: page = .loading
        case .error(let failure): page = .failed(failure.value.message)
        case .loaded(let loadedType):
            let loaded = loadedType.value
            if contentRevision.advance(to: loaded.contentRevision) { rows = list(loaded) }
            if showsStatus {
                let next = loaded.bookStatus.reduce(into: [String: LibraryCardState]()) { result, entry in
                    result[entry.key.value] = LibraryCardState.from(entry.value)
                }
                if next != status { status = next }
            }
            let next = LibraryListPage(
                hasRows: !rows.isEmpty, isLibraryEmpty: loaded.isEmpty, isArriving: loaded.isLibraryArriving
            )
            if next != page { page = next }
        }
    }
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
    case rows
    case failed(String)

    init(hasRows: Bool, isLibraryEmpty: Bool, isArriving: Bool) {
        self = if hasRows {
            .rows
        } else if isArriving {
            .arriving
        } else {
            isLibraryEmpty ? .empty : .nothingHere
        }
    }
}
