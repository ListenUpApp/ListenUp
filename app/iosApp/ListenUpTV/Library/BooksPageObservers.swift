import Foundation
import ListenupContract
@preconcurrency import Shared

/// One series, in the order that they follow.
@Observable
final class SeriesPageObserver {
    private(set) var state: BooksPageState = .loading

    private let seriesId: String
    private let viewModel: SeriesDetailViewModel
    private let bridge = FlowBridge()

    init(seriesId: String, viewModel: SeriesDetailViewModel = KoinHelper.shared.getSeriesDetailViewModel()) {
        self.seriesId = seriesId
        self.viewModel = viewModel
        bridge.own(viewModel)
        load()
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
    }

    func load() { viewModel.loadSeries(seriesId: seriesId) }

    private func apply(_ state: any SeriesDetailUiState) {
        let next: BooksPageState = switch state.sealedType() {
        // What is shown stays while the page loads again.
        case .idle, .loading: self.state.page.map { .ready($0) } ?? .loading
        case .error(let failure): .failed(failure.value.message)
        case .ready(let ready): .ready(BooksPage(ready.value))
        }
        if next != self.state { self.state = next }
    }
}

/// An author or a narrator, and what they wrote or read.
@Observable
final class ContributorPageObserver {
    private(set) var state: BooksPageState = .loading

    @ObservationIgnored private var person: ContributorCard?
    @ObservationIgnored private var isGone = false
    @ObservationIgnored private var failure: String?
    @ObservationIgnored private var books: ContributorBooksUiStateReady?
    /// What they did, once it is known.
    @ObservationIgnored private var role: String?
    private let contributorId: String
    private let viewModel: ContributorDetailViewModel
    private let booksViewModel: ContributorBooksViewModel
    private let bridge = FlowBridge()

    init(
        contributorId: String, role: String?,
        viewModel: ContributorDetailViewModel = KoinHelper.shared.getContributorDetailViewModel(),
        books: ContributorBooksViewModel = KoinHelper.shared.getContributorBooksViewModel()
    ) {
        self.contributorId = contributorId
        self.role = role
        self.viewModel = viewModel
        booksViewModel = books
        bridge.own(viewModel)
        bridge.own(books)
        load()
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
        bridge.bind(books.state) { [weak self] in self?.apply($0) }
    }

    func load() {
        failure = nil
        viewModel.loadContributor(contributorId: contributorId)
        if let role { booksViewModel.loadBooks(contributorId: contributorId, role: role) }
    }

    private func apply(_ state: any ContributorDetailUiState) {
        switch state.sealedType() {
        case .idle, .loading: return
        case .notFound: isGone = true
        case .error(let error): failure = error.value.message
        case .ready(let type):
            let ready = type.value
            isGone = false
            person = ContributorCard(ready.contributor, bookCount: nil)
            if role == nil, let most = ready.roleSections.max(by: { $0.bookCount < $1.bookCount }) {
                role = most.role
                booksViewModel.loadBooks(contributorId: contributorId, role: most.role)
            }
        }
        show()
    }

    private func apply(_ state: any ContributorBooksUiState) {
        switch state.sealedType() {
        case .idle, .loading: return
        case .error(let error): failure = error.value.message
        case .ready(let ready): books = ready.value
        }
        show()
    }

    private func show() {
        let next: BooksPageState = if isGone {
            .gone
        } else {
            .ofPerson(
                person, hasRole: role != nil,
                books: person.flatMap { person in books.map { BooksPage($0, person: person) } }, failure: failure
            )
        }
        if next != state { state = next }
    }
}

/// One shelf, as the server has it, with how far each book is.
@Observable
final class ShelfPageObserver {
    private(set) var state: BooksPageState = .loading

    @ObservationIgnored private var shelf: ShelfDetail?
    @ObservationIgnored private var status: [String: LibraryCardState] = [:]
    private let shelfId: String
    private let viewModel: ShelfDetailViewModel
    private let bridge = FlowBridge()

    init(
        shelfId: String, viewModel: ShelfDetailViewModel = KoinHelper.shared.getShelfDetailViewModel(),
        library: LibraryViewModel = KoinHelper.shared.getLibraryViewModel()
    ) {
        self.shelfId = shelfId
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.own(library)
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
        bridge.bind(library.uiState) { [weak self] state in
            guard case .loaded(let loaded) = state.sealedType() else { return }
            self?.status = LibraryCardState.byBook(loaded.value.bookStatus)
            self?.show()
        }
    }

    func load() { viewModel.loadShelf(shelfId: shelfId) }

    private func apply(_ state: any ShelfDetailUiState) {
        switch state.sealedType() {
        case .idle, .loading: self.state = .loading
        case .error(let failure): self.state = .failed(failure.value.message)
        case .ready(let ready):
            shelf = ready.value.detail
            show()
        }
    }

    private func show() {
        guard let shelf else { return }
        let next = BooksPageState.ready(BooksPage(shelf, status: status))
        if next != state { state = next }
    }
}

// MARK: - From the shared types

extension LibraryCardState {
    static func byBook(_ status: [BookId: any BookCardStatus]) -> [String: LibraryCardState] {
        status.reduce(into: [:]) { result, entry in result[entry.key.value] = from(entry.value) }
    }
}

private extension BooksPage {
    init(_ shelf: ShelfDetail, status: [String: LibraryCardState]) {
        let books = shelf.books.map { book in
            let authors = book.authorNames.joined(separator: ", ")
            return PlacedBook(
                book: BookRow(
                    id: book.idString, title: book.title, authorNames: authors, hasDocuments: false,
                    coverPath: book.coverPath, coverHash: book.coverHash
                ),
                line: authors, state: status[book.idString]
            )
        }
        // Nothing says that a shelf is heard in order, so it begins at its beginning.
        self.init(
            title: shelf.name, books: books, next: books.first?.id, emptyText: String(localized: "tv.shelf_empty")
        )
    }

    init(_ ready: SeriesDetailUiStateReady) {
        let marks = Marks(progress: ready.bookProgress, finished: ready.finishedBookIds)
        let books: [PlacedBook] = switch ready.order.list.sealedType() {
        // Not the sections: those fold a finished sub-series away, and here nothing could unfold it.
        case .sections: ready.books.map { marks.place($0, on: ready.seriesId) }
        case .byPublication(let list): list.value.rows.map { marks.place($0.book, on: ready.seriesId) }
        case .numbered(let list):
            list.value.rows.map {
                marks.place($0.book, line: PlacedBook.line(number: String($0.number), series: nil))
            } + list.value.notInOrder.map { marks.place($0, line: nil) }
        }
        self.init(title: ready.seriesName, books: books, next: ready.resumeTarget?.value)
    }

    init(_ ready: ContributorBooksUiStateReady, person: ContributorCard) {
        let marks = Marks(progress: ready.bookProgress, finished: ready.finishedBookIds)
        // Their series first, then the rest.
        let inSeries = ready.seriesGroups.flatMap { group in
            group.books.map {
                marks.place($0, line: PlacedBook.line(number: $0.seriesSequenceLabel, series: group.seriesName))
            }
        }
        self.init(
            title: ready.contributorName, person: person,
            books: inSeries + ready.standaloneBooks.map { marks.place($0, line: nil) }
        )
    }
}

/// How far each book of a page is.
private struct Marks {
    let progress: [BookId: BookProgressInProgress]
    let finished: Set<BookId>

    func place(_ item: BookListItem, line: String?) -> PlacedBook {
        let book = BookRow(item)
        let state: LibraryCardState? = if finished.contains(item.id) {
            .finished(durationMs: book.duration)
        } else {
            progress[item.id].map { .inProgress(fraction: $0.fraction, timeLeftMs: $0.remainingMs) }
        }
        return PlacedBook(book: book, line: line, state: state)
    }

    /// With its number in the series whose page this is, or in the sub-series it is in, which is then named.
    func place(_ item: BookListItem, on seriesId: String) -> PlacedBook {
        let own = item.series.first { $0.seriesId == seriesId }
        let shown = own ?? item.series.first
        let line = shown?.sequenceLabel.flatMap {
            PlacedBook.line(number: $0, series: own == nil ? shown?.seriesName : nil)
        }
        return place(item, line: line)
    }
}
