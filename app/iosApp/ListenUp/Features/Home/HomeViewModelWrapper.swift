import Foundation
import ListenupContract
@preconcurrency import Shared

/// Observes `HomeViewModel` — flattens the sealed `HomeUiState` into a SwiftUI-native
/// `HomePhase`, and surfaces a Continue Listening failure as a clearable inline error.
/// Thin over `FlowBridge`; all mapping logic lives in pure, testable initializers.
@Observable
final class HomeViewModelWrapper {
    // MARK: - State

    private(set) var phase: HomePhase = .loading

    /// The Continue Listening failure carried on `Ready` (a part of Home that failed to load while
    /// the rest stayed up). iOS shows it inline, where the missing content would be, until the next
    /// refresh — not as a snackbar (iosApp rule 10).
    private(set) var inlineError: String?

    // MARK: - Dependencies

    private let viewModel: HomeViewModel
    private let bridge = FlowBridge()

    // MARK: - Init

    init(viewModel: HomeViewModel = Dependencies.shared.makeHomeViewModel()) {
        self.viewModel = viewModel
        bridge.own(viewModel)
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
    }

    // MARK: - Actions

    /// Refresh, clearing the last inline failure — a retry that fails again says so again.
    func refresh() {
        inlineError = nil
        viewModel.refresh()
    }

    /// `refresh()` for a pull-to-refresh: returns when the sync has finished, so the spinner stays up exactly that long.
    func refreshNow() async {
        inlineError = nil
        try? await viewModel.refreshNow()
    }

    /// Dismiss a book's just-finished card on every device.
    func dismissFinished(bookId: String) {
        viewModel.dismissFinished(bookId: bookId)
    }

    /// Back in the foreground: if Home was blocked by Local Network privacy, check again and reconnect, since the
    /// person may have just turned access on in Settings. Does nothing otherwise, so it can run on every return.
    func retryAfterLocalNetworkGrant() {
        viewModel.retryAfterLocalNetworkGrant()
    }

    /// Rate a book from its just-finished card, in half stars (2...10).
    func rateFinished(bookId: String, halfStars: Int) {
        viewModel.rateFinished(bookId: bookId, halfStars: Int32(halfStars))
    }

    // MARK: - State mapping

    private func apply(_ state: HomeUiState) {
        switch state.sealedType() {
        case .loading:
            phase = .loading
        case .ready(let readyType):
            let ready = HomeReady(from: readyType.value)
            phase = .ready(ready)
            inlineError = ready.continueListeningError
        case .error(let errorType):
            phase = HomePhase(error: errorType.value)
        }
    }
}

// MARK: - Phase

/// Flattened Home state for a SwiftUI `switch` — the screen has three distinct surfaces.
enum HomePhase: Equatable {
    case loading
    case ready(HomeReady)
    /// Home could not load; the greeting stays, from the part of the day.
    case error(message: String, timeOfDay: HomeTimeOfDay)

    init(error: HomeUiStateError) {
        self = .error(message: error.error.message, timeOfDay: HomeTimeOfDay(kmp: error.timeOfDay))
    }
}

// MARK: - Ready content

/// Everything the Home screen renders when `HomeUiState.Ready` is active.
struct HomeReady: Equatable {
    let shelves: [ShelfItem]
    let isSyncing: Bool
    /// The library's first population or this device's first catch-up is running.
    let isLibraryArriving: Bool
    /// "412 of 1,280 books", only while a scan knows both numbers.
    let arrivalCount: ArrivalCount?
    /// The device or the server is out of reach (the shared rule); independent of a failed row.
    let isOffline: Bool
    /// The library-arriving strip shows above the slot (the shared rule).
    let showsArrivalStrip: Bool
    /// My Shelves shows its loading state, not the invitation, while the library arrives (the shared rule).
    let showsShelvesLoading: Bool
    let timeOfDay: HomeTimeOfDay
    let firstName: String?
    let slot: HomeSlotItem
    /// Every book in progress, the loaded one first (the shared rule): Continue Listening.
    let continueListening: [ContinueItem]
    /// The next book in each reading order you follow, drawn before `continueListening` in the same row.
    let upNext: [UpNextItem]
    let connectivity: HomeConnectivityState
    /// The Continue Listening failure's message while the rest of Home loaded, or nil.
    let continueListeningError: String?
    /// Home's sections top to bottom in one column, decided by the shared `homeBlocks`.
    private let columnBlocks: [HomeBlock]
    /// The same, for a wide window (the slot beside the stats).
    private let wideBlocks: [HomeBlock]

    /// Home's sections for a window that is, or is not, wide.
    func blocks(isWide: Bool) -> [HomeBlock] {
        isWide ? wideBlocks : columnBlocks
    }

    init(from ready: HomeUiStateReady) {
        self.shelves = ready.myShelves.map(ShelfItem.init(from:))
        self.isSyncing = ready.isSyncing
        self.isLibraryArriving = ready.isLibraryArriving
        self.arrivalCount = ready.scanProgress.flatMap { scan in
            scan.booksTotal > 0 ? ArrivalCount(done: Int(scan.books), total: Int(scan.booksTotal)) : nil
        }
        self.isOffline = ready.isOffline
        self.showsArrivalStrip = ready.showsArrivalStrip
        self.showsShelvesLoading = ready.showsShelvesLoading
        self.timeOfDay = HomeTimeOfDay(kmp: ready.timeOfDay)
        self.firstName = ready.firstName
        self.slot = HomeSlotItem(from: ready.slot)
        let connectivity = ready.connectivity
        self.continueListening = ready.continueListening.map {
            ContinueItem(from: $0, connectivity: connectivity)
        }
        self.upNext = ready.upNext.map { UpNextItem(from: $0, connectivity: connectivity) }
        self.connectivity = HomeConnectivityState(kmp: ready.connectivity)
        self.continueListeningError = ready.continueListeningError?.message
        func order(isWide: Bool) -> [HomeBlock] {
            HomeBlock.order(
                slot: ready.slot,
                isOffline: ready.isOffline,
                continueListeningFailed: ready.continueListeningError != nil,
                showsStrip: ready.showsArrivalStrip,
                hasInProgressRow: ready.hasInProgressRow,
                isWide: isWide
            )
        }
        self.columnBlocks = order(isWide: false)
        self.wideBlocks = order(isWide: true)
    }
}

extension HomeBlock {
    /// Home's section order from the shared rule, mapped once to the native enum the view switches on.
    static func order(
        slot: HomeSlot,
        isOffline: Bool,
        continueListeningFailed: Bool,
        showsStrip: Bool,
        hasInProgressRow: Bool,
        isWide: Bool
    ) -> [HomeBlock] {
        let rules = ExportedKotlinPackages.com.calypsan.listenup.client.presentation.home.self
        return rules.homeBlocks(
            slot: slot,
            isOffline: isOffline,
            continueListeningFailed: continueListeningFailed,
            showsStrip: showsStrip,
            hasInProgressRow: hasInProgressRow,
            isWide: isWide
        ).map { HomeBlock($0) }
    }

    /// Native projection of the shared sealed `HomeBlock`.
    init(_ block: Shared.HomeBlock) {
        switch block.sealedType() {
        case .offline: self = .offline
        case .firstSyncStrip: self = .firstSyncStrip
        case .finished: self = .finished
        case .nothingInProgress: self = .nothingInProgress
        case .welcome: self = .welcome
        case .firstSync: self = .firstSync
        case .continueListeningFailed: self = .continueListeningFailed
        case .slotBesideStats: self = .slotBesideStats
        case .continueListening: self = .continueListening
        case .stats: self = .stats
        case .shelves: self = .shelves
        case .statsBesideShelves: self = .statsBesideShelves
        }
    }
}

/// How far a scan has got, when it knows both numbers.
struct ArrivalCount: Equatable {
    let done: Int
    let total: Int
}

// MARK: - Continue Listening item

/// One Continue-Listening card. A `Ready` KMP item maps to a fully-populated card;
/// a `Loading` item (sync in-flight) maps to a skeleton card (`isLoading == true`).
struct ContinueItem: Identifiable, Equatable {
    let id: String
    /// What it goes by: the story they are in, or the book.
    let title: String
    let author: String
    /// "from Low Water": the book a story is from, or nil for a book.
    let from: String?
    let coverPath: String?
    let coverHash: String?
    let progress: Double
    let progressPercent: Int
    let timeLeft: String
    /// What is left to hear, and the whole length (the hero's "11% of 45 hr, 30 min").
    let remainingMs: Int64
    let totalMs: Int64
    /// The narrators joined with ", ", or nil when the book names none.
    let narrators: String?
    /// An AI voice reads it.
    let narratedByAi: Bool
    /// When the reader last played it; nil for a skeleton.
    let lastPlayedAt: Date?
    /// Every file is on this device, so it plays with no server.
    let isDownloaded: Bool
    let isLoading: Bool
    /// Out of reach and not downloaded: the card dims and reads "Needs a connection" (the shared rule).
    var needsConnection = false

    /// Under the title: the book a story is from, or who wrote the book.
    var byline: String { from ?? author }

    /// "Read by …" or "Narrated by AI".
    var narratorLine: String? { NarratorLine.text(names: narrators, narratedByAi: narratedByAi) }

    /// A card online, as CarPlay and every other caller without a connectivity reads it.
    init(from item: ContinueListeningItem) {
        self.init(from: item, connectivity: HomeConnectivity.Online)
    }

    init(from item: ContinueListeningItem, connectivity: HomeConnectivity) {
        switch item.sealedType() {
        case .ready(let readyType):
            let book = readyType.value.book
            self.init(book: book)
            let rules = ExportedKotlinPackages.com.calypsan.listenup.client.presentation.home.self
            self.needsConnection = rules.needsConnection(book, connectivity: connectivity)
        case .loading(let loadingType):
            let loading = loadingType.value
            self.init(
                id: loading.bookId,
                title: "",
                author: "",
                coverPath: nil,
                coverHash: nil,
                progress: 0,
                progressPercent: 0,
                timeLeft: "",
                isLoading: true
            )
        }
    }

    init(
        id: String,
        title: String,
        author: String,
        coverPath: String?,
        coverHash: String?,
        progress: Double,
        progressPercent: Int,
        timeLeft: String,
        from: String? = nil,
        remainingMs: Int64 = 0,
        totalMs: Int64 = 0,
        narrators: String? = nil,
        narratedByAi: Bool = false,
        lastPlayedAt: Date? = nil,
        isDownloaded: Bool = false,
        isLoading: Bool
    ) {
        self.id = id
        self.title = title
        self.author = author
        self.from = from
        self.coverPath = coverPath
        self.coverHash = coverHash
        self.progress = progress
        self.progressPercent = progressPercent
        self.timeLeft = timeLeft
        self.remainingMs = remainingMs
        self.totalMs = totalMs
        self.narrators = narrators
        self.narratedByAi = narratedByAi
        self.lastPlayedAt = lastPlayedAt
        self.isDownloaded = isDownloaded
        self.isLoading = isLoading
    }

    init(book: ContinueListeningBook) {
        self.init(
            id: book.bookId,
            title: book.shownTitle,
            author: book.authorNames,
            coverPath: book.coverPath,
            coverHash: book.coverHash,
            progress: Double(book.shownProgress),
            progressPercent: Int(book.shownPercent),
            timeLeft: book.shownTimeLeft,
            from: book.note.flatMap { PartLine.from($0) },
            remainingMs: book.shownRemainingMs,
            totalMs: book.totalDurationMs,
            narrators: book.narratorNames,
            narratedByAi: book.narratedByAi,
            lastPlayedAt: Date(timeIntervalSince1970: TimeInterval(book.lastPlayedAtMs) / 1000),
            isDownloaded: book.isDownloaded,
            isLoading: false
        )
    }
}

// MARK: - Up Next item

/// One Up Next card: the next book in a reading order you follow, or the next part of one, say a story of a collection.
struct UpNextItem: Identifiable, Equatable {
    /// The order: each has one card, and it keeps its place when its next book changes.
    let id: String
    let orderName: String
    let number: Int
    let total: Int
    /// The series page that shows the order.
    let seriesId: String
    let bookId: String
    /// A part goes by its own name.
    let title: String
    /// Nil for a whole book.
    let part: PartToPlay?
    /// How far the part was heard, if it was left halfway.
    let heard: Heard?
    let coverPath: String?
    let coverHash: String?
    /// Out of reach and not downloaded, by the rule a book in progress follows.
    let needsConnection: Bool

    /// "from Low Water and Other Stories": the book a part is from. Nil for a book.
    var from: String? { part.map { PartLine.from(part: title, book: $0.bookTitle) } }

    struct Heard: Equatable {
        let percent: Int
        let remainingMs: Int64

        /// As a progress line draws it, `0...1`.
        var fraction: Double { Double(percent) / 100 }
    }

    init(from card: UpNextCard, connectivity: HomeConnectivity) {
        let rules = ExportedKotlinPackages.com.calypsan.listenup.client.presentation.home.self
        self.id = card.orderId
        self.orderName = card.orderName
        self.number = Int(card.number)
        self.total = Int(card.total)
        self.seriesId = card.seriesId
        self.bookId = card.bookId
        self.title = card.part?.name ?? card.title
        self.part = card.part.map { PartToPlay(entryId: $0.entryId, bookTitle: card.title) }
        self.heard = card.inProgress.map { Heard(percent: Int($0.percent), remainingMs: $0.remainingMs) }
        self.coverPath = card.coverPath
        self.coverHash = card.coverHash
        self.needsConnection = rules.needsConnection(card, connectivity: connectivity)
    }
}

// MARK: - Shelf item

/// One "My Shelves" card.
struct ShelfItem: Identifiable, Equatable {
    let id: String
    let name: String
    let bookCount: Int
    let durationLabel: String
    let covers: [DiscoverShelfCover]
    let isPrivate: Bool
    let totalSeconds: Int

    init(from shelf: Shelf) {
        self.id = shelf.idString
        self.name = shelf.name
        self.bookCount = Int(shelf.bookCount)
        self.durationLabel = shelf.formattedDuration
        self.covers = shelf.covers.map(DiscoverShelfCover.init(from:))
        self.isPrivate = shelf.isPrivate
        self.totalSeconds = Int(shelf.totalDurationSeconds)
    }
}

// MARK: - Slot

/// The one slot under Home's greeting, flattened from the sealed `HomeSlot`.
enum HomeSlotItem: Equatable {
    case absent
    case firstSync
    case justFinished(FinishedSlot)
    case nothingInProgress(NextBookItem?)
    case newListener(covers: [DiscoverShelfCover])

    init(from slot: HomeSlot) {
        switch slot.sealedType() {
        case .absent:
            self = .absent
        case .firstSync:
            self = .firstSync
        case .justFinished(let finishedType):
            self = .justFinished(FinishedSlot(from: finishedType.value.card))
        case .nothingInProgress(let nothingType):
            self = .nothingInProgress(nothingType.value.candidate.map(NextBookItem.init(from:)))
        case .newListener(let newType):
            self = .newListener(covers: newType.value.covers.map(DiscoverShelfCover.init(from:)))
        }
    }
}

/// The just-finished card.
struct FinishedSlot: Equatable {
    let bookId: String
    let title: String
    let author: String
    let coverPath: String?
    let coverHash: String?
    let durationMs: Int64
    let startedAt: Date?
    let finishedAt: Date
    /// Your rating on the 2...10 half-star scale, or nil.
    let yourHalfStars: Int?
    let next: NextBookItem?
    let alsoFinishedNames: [String]
    let alsoFinishedOthers: Int

    init(from card: FinishedCard) {
        self.bookId = card.book.bookId
        self.title = card.book.title
        self.author = card.book.authorNames
        self.coverPath = card.book.coverPath
        self.coverHash = card.book.coverHash
        self.durationMs = card.book.durationMs
        self.startedAt = card.startedAtMs.map { Date(timeIntervalSince1970: TimeInterval($0) / 1000) }
        self.finishedAt = Date(timeIntervalSince1970: TimeInterval(card.finishedAtMs) / 1000)
        self.yourHalfStars = card.yourHalfStars.map { Int($0) }
        self.next = card.next.map(NextBookItem.init(from:))
        self.alsoFinishedNames = card.alsoFinished.names
        self.alsoFinishedOthers = Int(card.alsoFinished.othersCount)
    }
}

/// The greeting's part of the day; the view words it from the string catalog.
enum HomeTimeOfDay: Equatable {
    case morning, afternoon, evening, night

    init(kmp: TimeOfDay) {
        if kmp == TimeOfDay.Morning {
            self = .morning
        } else if kmp == TimeOfDay.Afternoon {
            self = .afternoon
        } else if kmp == TimeOfDay.Evening {
            self = .evening
        } else {
            self = .night
        }
    }
}

/// Whether Home can reach anything.
enum HomeConnectivityState: Equatable {
    /// `localNetworkBlocked`: the server is out of reach because Local Network access is off for the app.
    case online, offline, serverUnreachable, localNetworkBlocked

    init(kmp: HomeConnectivity) {
        if kmp == HomeConnectivity.Offline {
            self = .offline
        } else if kmp == HomeConnectivity.ServerUnreachable {
            self = .serverUnreachable
        } else if kmp == HomeConnectivity.LocalNetworkBlocked {
            self = .localNetworkBlocked
        } else {
            self = .online
        }
    }
}
