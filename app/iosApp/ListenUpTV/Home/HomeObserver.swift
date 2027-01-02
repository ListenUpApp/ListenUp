import Foundation
import ListenupContract
@preconcurrency import Shared

/// Home as the shared view models fill it, copied into Swift values.
@Observable
final class HomeObserver {
    private(set) var page: HomePage = .loading

    @ObservationIgnored private var sources = HomeSources() {
        didSet {
            guard sources != oldValue else { return }
            let next = HomePage(sources, shown: page.coversSoFar)
            if next != page { page = next }
        }
    }
    private let home: HomeViewModel
    private let discover: DiscoverViewModel
    private let bridge = FlowBridge()

    init(home: HomeViewModel, discover: DiscoverViewModel) {
        self.home = home
        self.discover = discover
        bridge.own(home)
        bridge.own(discover)
        bridge.bind(home.state) { [weak self] in self?.apply($0) }
        bridge.bind(discover.discoverBooksState) { [weak self] in self?.sources.fresh = Self.fresh($0) }
        bridge.bind(discover.recentlyAddedState) { [weak self] in self?.sources.recent = Self.recent($0) }
        bridge.bind(discover.currentlyListeningState) { [weak self] in self?.sources.others = Self.others($0) }
    }

    /// The book in the player, or nil without one to go on with.
    func follow(loaded card: HomeCard?) { sources.loaded = card }

    func tryAgain() {
        home.retryConnection()
        home.refresh()
        discover.retryListeningNow()
        discover.retryRecentlyAdded()
    }

    private func apply(_ state: HomeUiState) {
        switch state.sealedType() {
        case .loading: sources.listening = .loading
        case .error(let failed):
            sources.failure = failed.value.error.message
            sources.listening = .failed
        case .ready(let ready): sources.listening = .ready(Self.listening(ready.value))
        }
    }

    private static func listening(_ home: HomeUiStateReady) -> HomeSources.Listening {
        var listening = HomeSources.Listening()
        listening.inProgress = home.continueListening.compactMap { item in
            guard case .ready(let ready) = item.sealedType() else { return nil }
            return HomeCard(ready.value.book)
        }
        switch home.slot.sealedType() {
        case .justFinished(let finished): listening.next = finished.value.card.next.map { HomeCard(follows: $0) }
        case .nothingInProgress(let nothing):
            listening.candidate = nothing.value.candidate.map { HomeCard(follows: $0) }
        case .absent, .firstSync, .newListener: break
        }
        listening.upNext = home.upNext.map { HomeCard($0) }
        listening.shelves = home.myShelves.map { HomeShelf($0) }
        listening.isArriving = home.isLibraryArriving
        listening.arrived = home.scanProgress.flatMap {
            $0.booksTotal > 0 ? .init(books: Int($0.books), total: Int($0.booksTotal)) : nil
        }
        listening.notice = if home.connectivity == HomeConnectivity.Offline {
            .offline
        } else if home.isOffline {
            .serverUnreachable
        } else if home.continueListeningError != nil {
            .listeningNotLoaded
        } else {
            nil
        }
        return listening
    }

    private static func fresh(_ state: DiscoverBooksUiState) -> HomeSources.Part<[HomeCard]> {
        switch state.sealedType() {
        case .loading: .loading
        case .ready(let ready): .ready(ready.value.books.map { HomeCard($0) })
        case .allStarted: .ready([])
        case .error: .failed
        }
    }

    private static func recent(_ state: RecentlyAddedUiState) -> HomeSources.Part<[HomeCard]> {
        switch state.sealedType() {
        case .loading: .loading
        case .ready(let ready): .ready(ready.value.books.map { HomeCard($0) })
        case .error: .failed
        }
    }

    private static func others(_ state: CurrentlyListeningUiState) -> HomeSources.Part<[HomeCard]> {
        switch state.sealedType() {
        case .loading: .loading
        case .ready(let ready): .ready(ready.value.sessions.map { HomeCard($0) })
        case .error: .failed
        }
    }
}

// MARK: - From the shared types

private extension BookRow {
    init(id: String, title: String, authors: String?, coverPath: String?, coverHash: String?) {
        self.init(
            id: id, title: title, authorNames: authors ?? "", hasDocuments: false, coverPath: coverPath,
            coverHash: coverHash
        )
    }
}

extension HomeCard {
    init(_ book: ContinueListeningBook) {
        self.init(
            book: BookRow(
                id: book.bookId, title: book.title, authors: book.authorNames, coverPath: book.coverPath,
                coverHash: book.coverHash
            ),
            part: book.part?.part.name,
            line: DurationFormatting.timeLeft(ms: book.part?.remainingMs ?? book.timeRemainingMs),
            fraction: book.part.map { Double($0.percent) / 100 } ?? Double(book.progress)
        )
    }

    init(follows next: NextInSeries) {
        self.init(
            book: BookRow(
                id: next.bookId, title: next.title, authors: nil, coverPath: next.coverPath, coverHash: next.coverHash
            ),
            part: next.part?.name, entryId: next.part?.entryId, isNext: true,
            line: String(localized: .homeNextInOrderIos(next.order?.name ?? next.seriesName))
        )
    }

    init(_ card: UpNextCard) {
        self.init(
            book: BookRow(
                id: card.bookId, title: card.title, authors: card.authorNames, coverPath: card.coverPath,
                coverHash: card.coverHash
            ),
            part: card.part?.name, entryId: card.part?.entryId, line: card.orderName,
            fraction: card.inProgress.map { Double($0.percent) / 100 }
        )
    }

    init(_ book: DiscoverUiBook) {
        self.init(
            book: BookRow(
                id: book.id, title: book.title, authors: book.authorName, coverPath: book.coverPath,
                coverHash: book.coverHash
            ),
            line: book.authorName
        )
    }

    init(_ book: RecentlyAddedUiBook) {
        self.init(
            book: BookRow(
                id: book.id, title: book.title, authors: book.authorName, coverPath: book.coverPath,
                coverHash: book.coverHash
            ),
            line: book.authorName
        )
    }

    init(_ session: CurrentlyListeningUiSession) {
        let listener = Listener(userId: session.userId, name: session.displayName)
        self.init(
            book: BookRow(
                id: session.bookId, title: session.bookTitle, authors: session.authorName,
                coverPath: session.coverPath, coverHash: session.coverHash
            ),
            line: listener.firstName, listener: listener
        )
    }
}

extension HomeShelf {
    init(_ shelf: Shelf) {
        self.init(
            id: shelf.idString, name: shelf.name, bookCount: Int(shelf.bookCount),
            covers: shelf.covers.map {
                BookRow(id: $0.bookId, title: "", authors: nil, coverPath: $0.coverPath, coverHash: $0.coverHash)
            }
        )
    }
}
