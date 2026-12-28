import Foundation
import ListenupContract
@preconcurrency import Shared

/// The books on this television, as the shared `LibraryViewModel` sorts them.
///
/// It copies them into Swift values only when `contentRevision` moves: the shared state comes again with every position
/// that is saved, and a library may hold thousands.
@Observable
final class BooksObserver {
    enum Page: Equatable {
        case loading
        /// The first books are on their way.
        case arriving
        case empty
        case books
        case failed(String)
    }

    private(set) var page: Page = .loading
    private(set) var books: [BookRow] = []
    private(set) var status: [String: LibraryCardState] = [:]

    @ObservationIgnored private var contentRevision = ContentRevisionGate()
    private let viewModel: LibraryViewModel
    private let bridge = FlowBridge()

    init(viewModel: LibraryViewModel) {
        self.viewModel = viewModel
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
            if contentRevision.advance(to: loaded.contentRevision) { books = loaded.books.map { BookRow($0) } }
            let next = loaded.bookStatus.reduce(into: [String: LibraryCardState]()) { result, entry in
                result[entry.key.value] = LibraryCardState.from(entry.value)
            }
            if next != status { status = next }
            page = Self.page(hasBooks: !books.isEmpty, isArriving: loaded.isLibraryArriving)
        }
    }

    static func page(hasBooks: Bool, isArriving: Bool) -> Page {
        if hasBooks { return .books }
        return isArriving ? .arriving : .empty
    }
}
