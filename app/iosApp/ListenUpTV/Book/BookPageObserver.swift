import Foundation
import ListenupContract
@preconcurrency import Shared

/// One book as the shared view models know it, copied into Swift values.
@Observable
final class BookPageObserver {
    enum State: Equatable {
        case loading
        /// It left the library, or never was in it.
        case gone
        case ready(BookPage)

        var page: BookPage? { if case .ready(let page) = self { page } else { nil } }
    }

    private(set) var state: State = .loading
    private(set) var shelves: [ShelfChoice]?
    /// The part of it that Play goes on with, if not the book itself.
    private(set) var picked: PickedPartValue?
    /// Whether the last change to a shelf couldn't be saved.
    private(set) var hasShelfFailed = false

    @ObservationIgnored private var ready: BookDetailUiStateReady?
    @ObservationIgnored private var series: SeriesDetailUiStateReady?
    @ObservationIgnored private var seriesId: String?
    @ObservationIgnored private var mine: [ShelfChoice]?
    @ObservationIgnored private var holding: Set<String> = []
    private let viewModel: BookDetailViewModel
    private let seriesViewModel: SeriesDetailViewModel
    private let bridge = FlowBridge()

    init(
        bookId: String, viewModel: BookDetailViewModel = KoinHelper.shared.getBookDetailViewModel(),
        series: SeriesDetailViewModel = KoinHelper.shared.getSeriesDetailViewModel()
    ) {
        self.viewModel = viewModel
        seriesViewModel = series
        bridge.own(viewModel)
        bridge.own(series)
        viewModel.loadBook(bookId: bookId)
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
        bridge.bind(series.state) { [weak self] state in
            guard case .ready(let ready) = state.sealedType() else { return }
            self?.series = ready.value
            self?.show()
        }
        TelevisionPlayer.current.observePicked(bookId, with: bridge) { [weak self] in self?.picked = $0 }
        bridge.bind(viewModel.myShelves) { [weak self] shelves in
            self?.mine = shelves.map {
                ShelfChoice(id: $0.idString, name: $0.name, bookCount: Int($0.bookCount), hasBook: false)
            }
            self?.showShelves()
        }
        bridge.bind(viewModel.shelvesContainingBook) { [weak self] shelves in
            self?.holding = Set(shelves.map(\.idString))
            self?.showShelves()
        }
    }

    /// Asks the server again.
    func tryAgain() { viewModel.retryConnection() }

    func toggle(_ shelf: ShelfChoice) {
        viewModel.clearShelfError()
        if shelf.hasBook {
            viewModel.removeBookFromShelf(shelfId: shelf.id)
        } else {
            viewModel.addBookToShelf(shelfId: shelf.id)
        }
    }

    private func apply(_ state: any BookDetailUiState) {
        switch state.sealedType() {
        case .loading: if ready == nil { self.state = .loading }
        case .error:
            ready = nil
            self.state = .gone
        case .ready(let type):
            let next = type.value
            ready = next
            if hasShelfFailed != (next.shelfError != nil) { hasShelfFailed = next.shelfError != nil }
            if let id = next.seriesPaths.first?.seriesId, id != seriesId {
                seriesId = id
                seriesViewModel.loadSeries(seriesId: id)
            }
            show()
        }
    }

    private func show() {
        guard let ready else { return }
        let next = State.ready(BookPage(ready, series: series))
        if next != state { state = next }
    }

    private func showShelves() {
        guard let mine else { return }
        let next = mine.map { shelf in
            var shelf = shelf
            shelf.hasBook = holding.contains(shelf.id)
            return shelf
        }
        if next != shelves { shelves = next }
    }
}

// MARK: - From the shared types

private extension BookPage {
    init(_ ready: BookDetailUiStateReady, series: SeriesDetailUiStateReady?) {
        let book = BookRow(
            id: ready.book.idString, title: ready.book.title, authorNames: ready.book.authorNames, hasDocuments: false,
            coverPath: ready.book.coverPath, coverHash: ready.book.coverHash
        )
        self.init(
            book: book, durationMs: ready.book.duration, narrators: ready.narrators.isEmpty ? nil : ready.narrators,
            narratedByAi: ready.book.narratedByAi,
            series: ready.seriesPaths.first.map { path in
                let page = series?.seriesId == path.seriesId ? series : nil
                let books = page?.books ?? []
                return SeriesOfBook(
                    name: path.seriesName, number: path.sequence,
                    total: SeriesOfBook.total(numbers: books.map { book in
                        book.series.first { $0.seriesId == path.seriesId }?.sequenceLabel
                    }),
                    others: SeriesOfBook.others(
                        than: book.id, in: books.map { BookRow($0) }, isFinished: ready.isComplete
                    )
                )
            },
            about: ready.descriptionText.isEmpty ? nil : ready.descriptionText, year: ready.year.map { Int($0) },
            progress: ready.progress.map(Double.init), leftMs: ready.timeRemainingMs, isFinished: ready.isComplete,
            action: Action(ready.primaryAction),
            chapters: ChapterStop.stops(
                of: ready.chapters.map {
                    ChapterStop(
                        id: $0.id, title: $0.title, startMs: $0.startMs, durationMs: $0.durationMs,
                        isCurrent: $0.isCurrent
                    )
                },
                outline: ready.groupedChapters.map { BookGroupedChapters($0).rows }
            )
        )
    }
}

private extension BookPage.Action {
    init(_ action: any PrimaryAction) {
        self = switch action.sealedType() {
        case .play: .play
        case .resume: .resume
        case .listenAgain: .listenAgain
        case .unavailableOffline: .unavailable
        }
    }
}
