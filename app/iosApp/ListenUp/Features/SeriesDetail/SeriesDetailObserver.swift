import ListenupContract
import SwiftUI
import Shared

/// Observes `SeriesDetailViewModel`, flattening `SeriesDetailUiState` into flat
/// `@Observable` properties, and drives playback via `PlayerCoordinator`.
@Observable
final class SeriesDetailObserver {
    private(set) var isLoading: Bool = true
    private(set) var error: String?
    private(set) var seriesName: String = ""
    private(set) var seriesDescription: String?
    /// Every author across the series' books, deduped server-side by id in first-appearance order.
    /// Mapped to a native value type at the observer boundary so it never re-bridges in a `ForEach`.
    private(set) var seriesAuthors: [SeriesAuthor] = []
    private(set) var coverPath: String?
    private(set) var totalDuration: String = ""
    private(set) var books: [BookRow] = []
    private(set) var bookProgress: [String: ListeningProgress] = [:]
    private(set) var finishedBookIds: Set<String> = []
    /// How far the reader is with each place of a user-made order, by its id; one they haven't started is not there.
    /// `bookProgress` and `finishedBookIds` are about whole books only.
    private(set) var entryProgress: [String: EntryProgress] = [:]
    private(set) var finishedCount: Int = 0
    private(set) var resumeTarget: String?

    /// The part of a book whose sheet is open, by its place in the order.
    private(set) var openedPart: OpenPart?
    /// Plays the parts, for the page and the sheet.
    let partStarter: PartStarterObserver

    // MARK: - Hierarchy

    /// The series above this one, root first — the breadcrumb. Empty on a top-level series.
    private(set) var ancestors: [SeriesCrumbItem] = []
    /// The direct sub-series, in sibling order.
    private(set) var childSeries: [ChildSeriesCard] = []
    /// The book list's groups, in reading order. A flat page has one, shown without a heading.
    private(set) var bookGroups: [SeriesBookGroup] = []
    /// The book Continue resumes, with the series it is listed under and its place in the order showing.
    private(set) var resume: SeriesResumeInfo?
    /// The order switcher, and the books as the chosen order lists them. `books` stays in Series order.
    private(set) var order = SeriesOrderPage()
    /// The shared order `order` was built from. The ViewModel keeps the one instance through every playback position.
    @ObservationIgnored private var sharedOrder: SeriesOrderUi?
    /// What a reader who may make orders finds here, beside `order`.
    private(set) var making = SeriesOrderMaking()
    private var handover = MadeOrderHandover()
    /// What to say once the name sheet has gone: said sooner, VoiceOver's move back to the page talks over it.
    private var wordsAfterNameSheet: String?
    /// The order just made, once its editor can open.
    var orderToEdit: String? { handover.orderToEdit }
    /// What the reader may change here: Edit series and Add sub-series follow Edit metadata.
    private(set) var editAccess: SeriesEditAccess = .none
    /// The "Add sub-series" sheet.
    private(set) var addSubSeries = AddSubSeriesSheetModel()

    /// True when the page has sub-series — its books are grouped, and Continue names the book.
    var isGrouped: Bool { !childSeries.isEmpty }

    /// "4 series · 23 books" on a grouped page; "4 books" otherwise.
    var countLine: String {
        isGrouped
            ? SeriesHierarchyText.seriesAndBooks(seriesCount: childSeries.count, bookCount: bookCount)
            : SeriesHierarchyText.books(bookCount)
    }

    /// The line under Continue when it names the book: its place in the order showing ("Ultimate Read Order ·
    /// 8 of 12"), else in its series ("Mistborn Era 1 · Book 3") — which is also where a book outside that order sits.
    /// Nil on a flat page in a built-in order.
    var continueSubtitle: String? {
        guard continueNamesTheBook, let resume else { return nil }
        if let place = resume.order {
            return SeriesHierarchyText.continueWhere(orderName: place.name, number: place.number, total: place.total)
        }
        return SeriesHierarchyText.continueWhere(seriesName: resume.seriesName, sequence: resume.sequence)
    }

    /// "Continue Book 3" is ambiguous across several series, and in an order with numbers of its own.
    private var continueNamesTheBook: Bool { isGrouped || (resume != nil && order.numbered != nil) }

    var bookCount: Int { books.count }

    /// The book the Continue CTA will start, with its sequence (for the title).
    private var resumeBook: BookRow? { books.first { $0.id == resumeTarget } }

    /// Continue-CTA label, derived from resume + progress state.
    var continueButtonTitle: String {
        if continueNamesTheBook { return Self.namedContinueLabel(resume) }
        return Self.continueLabel(
            hasBooks: !books.isEmpty,
            resumeTargetIsNil: resumeTarget == nil,
            resume: resume,
            sequence: resumeBook?.sequence
        )
    }

    /// The CTA that names its book — "Continue The Hero of Ages", or "Start The Final Empire" on a series not yet
    /// begun. The line underneath says where. A finished page reads "Listen again".
    static func namedContinueLabel(_ resume: SeriesResumeInfo?) -> String {
        guard let resume else { return String(localized: "series.listen_again") }
        return resume.hasStarted
            ? SeriesHierarchyText.continueTitle(bookTitle: resume.title)
            : SeriesHierarchyText.startTitle(bookTitle: resume.title)
    }

    /// Pure CTA-label decision, extracted so it is unit-testable without constructing the
    /// observer (which needs live KMP state). Start or Continue is the ViewModel's word —
    /// `resume.hasStarted`, true once any book is begun or finished — shared with Android and web,
    /// so a never-started series reads "Start Book N" / "Start listening" even though a
    /// [resumeTarget] (the first book) always exists, and one with Book 1 finished reads
    /// "Continue Book 2" though Book 2 has no progress of its own.
    static func continueLabel(
        hasBooks: Bool,
        resumeTargetIsNil: Bool,
        resume: SeriesResumeInfo?,
        sequence: String?
    ) -> String {
        let hasStarted = resume?.hasStarted ?? false
        if !hasBooks { return String(localized: "series.start_listening") }
        if resumeTargetIsNil { return String(localized: "series.listen_again") }
        if let seq = sequence, !seq.isEmpty {
            return String(format: String(localized: hasStarted ? "series.continue_book" : "series.start_book"), seq)
        }
        return String(localized: hasStarted ? "series.continue" : "series.start_listening")
    }

    /// True when `bookId` is the active book (playing OR buffering toward playing), so the row's
    /// glyph shows "pause" during the startup buffer instead of a play button that pauses.
    func isPlaying(_ bookId: String) -> Bool {
        playerObserver.currentBookId == bookId && playerObserver.isPlaybackActive
    }

    func progress(for bookId: String) -> ListeningProgress? { bookProgress[bookId] }
    func isFinished(_ bookId: String) -> Bool { finishedBookIds.contains(bookId) }

    /// The reader followed the order they were looking at, picked another, or it left the page. Can be called twice for
    /// one look, and for a page that was never looking.
    @ObservationIgnored var onLookEnded: () -> Void = {}

    private let viewModel: SeriesDetailViewModel
    private let opener: any SeriesPageOpening
    private let playerObserver: PlayerObserver
    private let announce: @MainActor (String) -> Void
    private let bridge = FlowBridge()

    convenience init(
        viewModel: SeriesDetailViewModel,
        playerObserver: PlayerObserver,
        partStarter: PartStarterObserver? = nil,
        announce: @escaping @MainActor (String) -> Void = VoiceOverAnnouncement.post
    ) {
        self.init(
            viewModel: viewModel,
            events: viewModel.events.asAsyncSequence(),
            ordersMade: viewModel.orderMade.asAsyncSequence(),
            playerObserver: playerObserver,
            partStarter: partStarter,
            announce: announce
        )
    }

    /// Over `events` and `ordersMade` of the caller's own, so a test can send one the way the ViewModel does, and an
    /// `opener` that can note what the page asked for.
    init<Events: AsyncSequence, OrdersMade: AsyncSequence>(
        viewModel: SeriesDetailViewModel,
        events: Events,
        ordersMade: OrdersMade,
        opener: (any SeriesPageOpening)? = nil,
        playerObserver: PlayerObserver,
        partStarter: PartStarterObserver? = nil,
        announce: @escaping @MainActor (String) -> Void
    ) where Events.Element == any SeriesDetailEvent, OrdersMade.Element == OrderMade {
        self.viewModel = viewModel
        self.opener = opener ?? viewModel
        self.announce = announce
        self.partStarter = partStarter
            ?? PartStarterObserver(viewModel: Dependencies.shared.createPartStarterViewModel())
        bridge.own(viewModel)
        self.playerObserver = playerObserver
        bridge.bind(viewModel.state) { [weak self] in self?.apply($0) }
        bridge.bind(viewModel.addSubSeries) { [weak self] in self?.applyAddSubSeries($0) }
        bridge.bind(events) { [weak self] in self?.handle($0) }
        bridge.bind(ordersMade) { [weak self] in self?.handle($0) }
    }

    // MARK: - Actions

    /// Show a series, on the order `orderId` when there is one: a look at it, which follows nothing.
    func open(seriesId: String, lookingAt orderId: String? = nil) {
        if let orderId {
            opener.lookAtOrder(seriesId: seriesId, orderId: orderId)
        } else {
            opener.loadSeries(seriesId: seriesId)
        }
    }

    func openPart(_ entryId: String) { openedPart = OpenPart(id: entryId) }
    func closePart() { openedPart = nil }

    /// Start/resume the series at its resume target: a book, or a part of one.
    func continueSeries() {
        if let part = resume?.partEntryId {
            partStarter.play(part, of: order.numbered?.books.first { $0.id == part }?.book.title)
            return
        }
        guard let resumeTarget else { return }
        playerObserver.play(bookId: resumeTarget)
    }

    /// Play `bookId`, or pause/resume it if it's already the current book.
    func playBook(_ bookId: String) {
        if playerObserver.currentBookId == bookId {
            playerObserver.togglePlayback()
        } else {
            playerObserver.play(bookId: bookId)
        }
    }

    /// Fold or unfold a sub-series' group of books.
    func toggleGroup(_ seriesId: String) { viewModel.toggleSection(seriesId: seriesId) }

    /// List the books in another order, on every device.
    func chooseOrder(_ pick: SeriesOrderPick) { viewModel.chooseOrder(choice: pick.kotlinChoice) }

    // MARK: Making an order

    func openNewOrder() { viewModel.openNewOrder() }
    func dismissNewOrder() { viewModel.dismissNewOrder() }
    func createOrder(_ name: String) { viewModel.createOrder(name: name) }
    /// The name is being typed again: take the refusal away.
    func clearNewOrderError() { viewModel.clearNewOrderError() }
    /// The name sheet has left the screen.
    func newOrderSheetClosed() {
        handover.isNameSheetUp = false
        if let words = wordsAfterNameSheet { announce(words) }
        wordsAfterNameSheet = nil
    }
    /// The editor of `orderToEdit` is on its way.
    func editorOpened() { handover.madeOrderId = nil }
    func handle(_ made: OrderMade) { handover.madeOrderId = made.orderId }

    /// Fold or unfold the books outside the order showing.
    func toggleNotInOrder() { viewModel.toggleNotInOrder() }

    /// Drive the "Add sub-series" sheet.
    func send(_ action: AddSubSeriesAction) { viewModel.onAddSubSeriesEvent(event: action.kotlinEvent) }

    // MARK: - State mapping

    private func applyAddSubSeries(_ state: AddSubSeriesUiState) {
        addSubSeries = AddSubSeriesSheetModel(state)
        // A refusal already reached the reader through the shared error bus (GlobalErrorObserver's
        // alert); presenting it again here would say it twice (iosApp rule 10).
        if AddSubSeriesSheetModel.hasError(state) { send(.errorDismissed) }
    }

    func handle(_ event: any SeriesDetailEvent) {
        switch event.sealedType() {
        case .orderFollowed(let followedType):
            // Also here, for a look the page never got to show: the reader has chosen, so it must not come back.
            onLookEnded()
            let followed = followedType.value
            announceFollowing(SeriesOrderPick(followed.choice), orderName: followed.orderName)
        }
    }

    /// Says a pick took effect. Sight gets it from the button's new name and the list re-sorting in place, so there
    /// is no toast and no Undo; picking the last order again takes it back.
    private func announceFollowing(_ pick: SeriesOrderPick, orderName: String?) {
        let words = SeriesOrderText.following(SeriesOrderText.name(of: pick, userMadeName: orderName))
        if handover.isNameSheetUp { wordsAfterNameSheet = words } else { announce(words) }
    }

    func apply(_ state: any SeriesDetailUiState) {
        switch state.sealedType() {
        case .idle, .loading:
            isLoading = true
            error = nil
        case .ready(let rType):
            let r = rType.value
            isLoading = false
            error = nil
            seriesName = r.seriesName
            seriesDescription = r.seriesDescription
            seriesAuthors = r.seriesAuthors.map { SeriesAuthor(id: $0.id, name: $0.name) }
            coverPath = r.coverPath
            totalDuration = r.formatTotalDuration()
            // The model holds a number; BookRow shows text. Formatted here, at the display
            // edge, exactly as the Compose side does.
            books = r.books.map { BookRow($0, sequence: SeriesSequenceFormatting.label($0.series.first?.sequence)) }
            bookProgress = ListeningProgress.byBookId(r.bookProgress)
            finishedBookIds = Set(r.finishedBookIds.map { String(describing: $0) })
            entryProgress = r.entryProgress.mapValues { EntryProgress($0) }
            finishedCount = Int(r.finishedCount)
            ancestors = r.ancestors.map(SeriesCrumbItem.init)
            childSeries = r.childSeries.map(ChildSeriesCard.init)
            bookGroups = r.bookSections.map(SeriesBookGroup.init)
            resume = r.resumeBook.map(SeriesResumeInfo.init)
            let newOrder = r.order
            if newOrder !== sharedOrder {
                sharedOrder = newOrder
                // Against the last order shown, so Loading in between (the page was out of sight) ends no look.
                let wasLooking = order.justLooking != nil
                order = SeriesOrderPage(r)
                if wasLooking, order.justLooking == nil { onLookEnded() }
            }
            let newMaking = SeriesOrderMaking(r)
            if newMaking != making { making = newMaking }
            if making.form != nil { handover.isNameSheetUp = true }
            editAccess = SeriesEditAccess(from: r)
            if let raw = r.resumeTarget {
                resumeTarget = String(describing: raw)
            } else {
                resumeTarget = nil
            }
        case .error(let eType):
            let e = eType.value
            isLoading = false
            error = e.message
        }
    }
}

/// The part of a book whose sheet is open.
struct OpenPart: Identifiable, Equatable {
    let id: String
}

/// The two ways to open a series' page: on what the reader follows, or on an order to look at.
protocol SeriesPageOpening {
    func loadSeries(seriesId: String)
    func lookAtOrder(seriesId: String, orderId: String)
}

extension SeriesDetailViewModel: SeriesPageOpening {}

/// A native, value-typed series author for SwiftUI. KMP `BookContributor` is Swift Export-bridged and must
/// never be fed into a `ForEach`/`List` (it re-bridges every diff), so it's mapped to this struct at
/// the observer boundary. Mirrors `BookRow`/`CastMember`.
struct SeriesAuthor: Identifiable, Hashable {
    let id: String
    let name: String
}
