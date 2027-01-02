package com.calypsan.listenup.client.presentation.seriesdetail

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import com.calypsan.listenup.domain.BookProgress
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.domain.model.BookContributor
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.Series
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.ImageRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.readingorder.ReadingOrderResolver
import com.calypsan.listenup.client.domain.readingorder.ShownOrder
import com.calypsan.listenup.client.domain.readingorder.asChoice
import com.calypsan.listenup.client.domain.readingorder.isAboutTheName
import com.calypsan.listenup.client.domain.readingorder.observeReadingOrderAccess
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.SeriesEditRepository
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesEvent
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesUiState
import com.calypsan.listenup.client.presentation.seriesedit.SubSeriesAdder
import com.calypsan.listenup.core.error.ErrorBus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi

/**
 * ViewModel for the Series Detail screen.
 *
 * Observes series data reactively via `observeSeriesWithBooks` and
 * `observeSeriesLineage` so the UI tracks sync-driven updates without re-loading. The screen supplies the
 * series id via [loadSeries]; the flow pipeline uses `flatMapLatest` to
 * swap the upstream when the id changes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesDetailViewModel internal constructor(
    seriesRepository: SeriesRepository,
    private val readingOrderRepository: ReadingOrderRepository,
    private val bookRepository: BookRepository,
    private val imageRepository: ImageRepository,
    playbackPositionRepository: PlaybackPositionRepository,
    permissionsRepository: PermissionsRepository,
    userRepository: UserRepository,
    networkMonitor: NetworkMonitor,
    availabilities: FeatureAvailabilities,
    seriesEditRepository: SeriesEditRepository,
    private val errorBus: ErrorBus,
) : ViewModel() {
    private val seriesIdFlow = MutableStateFlow<String?>(null)

    /** The groups the reader has folded or unfolded on this page. */
    private val folds = MutableStateFlow(ReaderFolds())

    /** What the page had stored before the last pick, until [undoChoice] puts it back. */
    private var undoableChoice: UndoableChoice? = null

    /** The order the page shows without the reader following it; null when they are not just looking. */
    private val looking = MutableStateFlow<Looking?>(null)

    /** Which order each series shows. Rebuilt only when the hierarchy, an order or a choice changes. */
    private val orderResolver: Flow<ReadingOrderResolver> =
        combine(
            seriesRepository.observeHierarchy(),
            readingOrderRepository.observeReadingOrders(),
            ::ReadingOrderResolver,
        )

    /** What the reader may do with reading orders, live. */
    private val orderAccess = observeReadingOrderAccess(userRepository, permissionsRepository)

    /** The "New reading order" dialog, while it is open. */
    private val newOrderDialog = MutableStateFlow<NewOrderUi?>(null)

    /**
     * Whether the reader may edit the series (Edit metadata), whether the server can be reached to do it, and whether
     * it is up to making orders. An order can be made on a server that takes no books into it, so that is what is asked.
     */
    private val serverAccess: Flow<Triple<Boolean, Boolean, FeatureAvailability>> =
        combine(
            flow = permissionsRepository.observeCan(Permission.EDIT_METADATA),
            flow2 = networkMonitor.onlineFlow,
            flow3 = availabilities.observe(ServerFeature.EDIT_READING_ORDER),
            transform = ::Triple,
        )

    /**
     * Whether this screen has already asked for a missing series cover. Read and written only from
     * the state-building `combine` transform and [loadSeries], both on the main dispatcher
     * (`viewModelScope`), and `combine` runs its transform serially, so a plain `var` is enough.
     * One request per screen instance: a failed fetch is retried when the screen is next opened,
     * not on every playback-position emission.
     */
    private var coverFetchRequested = false

    val state: StateFlow<SeriesDetailUiState> =
        seriesIdFlow
            .flatMapLatest { id ->
                if (id == null) {
                    flowOf(SeriesDetailUiState.Idle)
                } else {
                    combine(
                        flow = observePage(seriesRepository, id).flatMapLatest(::withPartProgress),
                        flow2 = playbackPositionRepository.observeAll(),
                        flow3 = folds,
                        flow4 = serverAccess,
                        flow5 = newOrderDialog,
                    ) { [page, parts], positions, folds, [canEdit, online, makingOrders], newOrder ->
                        if (page != null) {
                            buildReadyState(page = page, positions = positions, parts = parts, folds = folds).copy(
                                canEditMetadata = canEdit,
                                isOnline = online,
                                makingOrders = makingOrders,
                                newOrder = newOrder?.takeIf { page.canMakeOrders },
                            )
                        } else {
                            SeriesDetailUiState.Error("Series not found")
                        }
                    }.onStart { emit(SeriesDetailUiState.Loading) }
                }
            }.stateIn(
                scope = viewModelScope,
                started = WhileSubscribedForUi,
                initialValue = SeriesDetailUiState.Idle,
            )

    /**
     * The page of series [id], or null when there is no such series. It leaves playback out on purpose: a
     * position arrives every few seconds, and none of them changes a book's place.
     */
    private fun observePage(
        seriesRepository: SeriesRepository,
        id: String,
    ): Flow<SeriesPage?> =
        combine(
            seriesRepository.observeSeriesWithBooks(id),
            seriesRepository.observeSeriesLineage(id),
            combine(orderResolver, orderAccess, looking) { resolver, access, look ->
                val seriesId = SeriesId(id)
                val here = look?.takeIf { it.seriesId == seriesId }
                resolver.ordersOn(seriesId, access, lookingAt = stillLooking(here, resolver.shownOn(seriesId)))
            }.distinctUntilChanged().flatMapLatest { orders ->
                bookRepository
                    .observeEntryBooks(orders.entries, ofSeries = orders.visible.mapTo(HashSet(), ::BookId))
                    .distinctUntilChanged()
                    .map { orders to it }
            },
        ) { seriesWithBooks, lineage, [orders, entryBooks] ->
            seriesWithBooks?.let {
                seriesPage(seriesWithBooks = it, lineage = lineage, orders = orders, entryBooks = entryBooks)
            }
        }

    /** [page] with how far the reader is with the parts of books it lists, which changes as they play. */
    private fun withPartProgress(page: SeriesPage?): Flow<Pair<SeriesPage?, Map<String, EntryProgressUi>>> =
        readingOrderRepository.observePartProgress(page?.parts.orEmpty()).map { progress ->
            page to
                page
                    ?.parts
                    .orEmpty()
                    .mapNotNull { part ->
                        progress[part.id]?.toEntryProgress(part.stretch.lengthMs)?.let { part.id.value to it }
                    }.toMap()
        }

    /**
     * The order to look at, or null once [shown] is the one that ends [look]: following ends it, whether that was done
     * here or on another device. Until then the page keeps showing the order looked at, so it never flashes the old one
     * between the pick and Room's word on it.
     */
    private fun stillLooking(
        look: Looking?,
        shown: ShownOrder,
    ): ReadingOrderId? {
        if (look == null) return null
        if (shown.asChoice() != look.endsWith) return look.orderId
        val _ = looking.compareAndSet(look, null)
        return null
    }

    /** Set the series to observe. Safe to call repeatedly with the same id. */
    fun loadSeries(seriesId: String) {
        open(seriesId, lookAt = null)
    }

    /**
     * Set the series to observe, showing the order [orderId] without following it, until the reader follows an order
     * here or leaves. [SeriesOrderUi.justLooking] is set meanwhile, and stays null when they already follow this one or
     * the page can't show it. Safe to call repeatedly with the same ids: a look that has ended does not start again.
     */
    fun lookAtOrder(
        seriesId: String,
        orderId: String,
    ) {
        open(seriesId, lookAt = ReadingOrderId(orderId))
    }

    /** The order the page was last opened to look at, so that opening it the same way again changes nothing. */
    private var openedToLookAt: ReadingOrderId? = null

    private fun open(
        seriesId: String,
        lookAt: ReadingOrderId?,
    ) {
        if (seriesIdFlow.value != seriesId || openedToLookAt != lookAt) {
            openedToLookAt = lookAt
            looking.value = lookAt?.let { Looking(SeriesId(seriesId), it, endsWith = ReadingOrderChoice.UserMade(it)) }
        }
        if (seriesIdFlow.value != seriesId) {
            folds.value = ReaderFolds()
            undoableChoice = null
            newOrderDialog.value = null
            coverFetchRequested = false
        }
        seriesIdFlow.value = seriesId
    }

    /**
     * Fold or unfold the sub-series [seriesId]'s group of books. The reader's choice beats the
     * default (a finished sub-series starts folded) for as long as the page is open.
     */
    fun toggleSection(seriesId: String) {
        val current =
            (state.value as? SeriesDetailUiState.Ready)?.run {
                bookSections.firstOrNull { section -> section.seriesId == seriesId && section.isCollapsible }
            }
        val expandedNow = current?.isCollapsed == false
        folds.update { it.copy(expandedSections = it.expandedSections + (seriesId to !expandedNow)) }
    }

    /** Fold or unfold the "not in this order" group of a user-made order. */
    fun toggleNotInOrder() {
        val ready = state.value as? SeriesDetailUiState.Ready ?: return
        val list = ready.order.numberedList ?: return
        folds.update { it.copy(isNotInOrderCollapsed = !list.isNotInOrderCollapsed) }
    }

    private val eventChannel = Channel<SeriesDetailEvent>(Channel.BUFFERED)

    /**
     * One-shot events: an order was followed, for a confirmation with Undo. One that nobody collected before a
     * later pick, or another series, made its Undo worthless is dropped.
     */
    val events: Flow<SeriesDetailEvent> =
        eventChannel.receiveAsFlow().filter { event ->
            when (event) {
                is SeriesDetailEvent.OrderFollowed -> event.undo === undoableChoice?.token
            }
        }

    /** One order change at a time, so a quick second tap sees what the first one stored. */
    private val orderChanges = Mutex()

    /**
     * Follow [choice] on this series, on every device. Picking what the series would inherit anyway clears its
     * own choice, so it follows the series above again. Picking the order already followed does nothing, except to
     * end [lookAtOrder].
     */
    fun chooseOrder(choice: SeriesOrderChoiceUi) {
        val id = seriesIdFlow.value ?: return
        val _ = viewModelScope.launch { orderChanges.withLock { follow(SeriesId(id), choice) } }
    }

    private suspend fun follow(
        seriesId: SeriesId,
        choice: SeriesOrderChoiceUi,
    ) {
        val orders = orderResolver.first()
        val picked = choice.toChoice()
        if (orders.shownOn(seriesId).asChoice() == picked) {
            // By now another page may be open, looking at an order of its own.
            looking.update { look -> look?.takeUnless { it.seriesId == seriesId } }
            return
        }
        val previous = orders.ownChoice(seriesId)
        when (val result = readingOrderRepository.choose(seriesId, orders.choiceToStore(seriesId, picked))) {
            is AppResult.Failure -> {
                errorBus.emit(result.error)
            }

            is AppResult.Success -> {
                // The reader has moved on to another series: there is nothing left here to confirm or undo.
                if (seriesIdFlow.value != seriesId.value) return
                looking.update { it?.copy(endsWith = picked) }
                val undoable = UndoableChoice(seriesId, previous, OrderUndoToken())
                undoableChoice = undoable
                val _ =
                    eventChannel.trySend(
                        SeriesDetailEvent.OrderFollowed(
                            choice = choice,
                            orderName = orders.nameOf(picked),
                            seriesId = seriesId.value,
                            seriesName = orders.seriesName(seriesId),
                            undo = undoable.token,
                        ),
                    )
            }
        }
    }

    /**
     * Put back what the page had before the pick [token] came with, "no choice of its own" included. Does nothing
     * once that pick is undone, is no longer the last one, or another series is open. One that could not be saved
     * is reported, and the same [token] works again.
     */
    fun undoChoice(token: OrderUndoToken) {
        val _ =
            viewModelScope.launch {
                orderChanges.withLock {
                    val undoable = undoableChoice?.takeIf { it.token === token } ?: return@withLock
                    when (val result = readingOrderRepository.choose(undoable.seriesId, undoable.previous)) {
                        is AppResult.Success -> if (undoableChoice === undoable) undoableChoice = null
                        is AppResult.Failure -> errorBus.emit(result.error)
                    }
                }
            }
    }

    private val orderMadeChannel = Channel<OrderMade>(Channel.BUFFERED)

    /**
     * The reader made an order on the series that is open: open its editor. Its [SeriesDetailEvent.OrderFollowed]
     * came first. The two are separate flows so that whoever shows the confirmation and whoever navigates can each
     * collect their own.
     */
    val orderMade: Flow<OrderMade> =
        orderMadeChannel.receiveAsFlow().filter { it.seriesId == seriesIdFlow.value }

    /** Open the "New reading order" dialog. */
    fun openNewOrder() {
        newOrderDialog.update { it ?: NewOrderUi() }
    }

    /** Close the dialog without making anything. Does nothing while an order is being made. */
    fun dismissNewOrder() {
        newOrderDialog.update { if (it?.isCreating == true) it else null }
    }

    /** The reader is typing a name again: take the error away. */
    fun clearNewOrderError() {
        newOrderDialog.update { it?.copy(nameError = null) }
    }

    /**
     * Make an order called [name] on this series and follow it, as [chooseOrder] does and with the same Undo, which
     * takes back the follow and not the order. Then [orderMade] opens its editor. A refused name stays in the dialog
     * as [NewOrderUi.nameError]. Leaving the page meanwhile stops none of it.
     */
    fun createOrder(name: String) {
        val id = seriesIdFlow.value ?: return
        val mayMake = (state.value as? SeriesDetailUiState.Ready)?.canMakeOrders == true
        if (!mayMake || newOrderDialog.value?.isCreating == true) return
        newOrderDialog.value = NewOrderUi(isCreating = true)
        val _ =
            viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                // Both or neither: an order made and then not followed would look as if it hadn't been made.
                withContext(NonCancellable) { createAndFollow(SeriesId(id), name) }
            }
    }

    private suspend fun createAndFollow(
        seriesId: SeriesId,
        name: String,
    ) {
        when (val result = readingOrderRepository.create(seriesId, name)) {
            is AppResult.Success -> {
                val orderId = result.data.value
                orderChanges.withLock { follow(seriesId, SeriesOrderChoiceUi.UserMade(orderId)) }
                if (seriesIdFlow.value != seriesId.value) return
                newOrderDialog.value = null
                val _ = orderMadeChannel.trySend(OrderMade(orderId = orderId, seriesId = seriesId.value))
            }

            is AppResult.Failure -> {
                val nameError = result.error.takeIf { it.isAboutTheName }
                if (seriesIdFlow.value == seriesId.value) newOrderDialog.value = NewOrderUi(nameError = nameError)
                if (nameError == null) errorBus.emit(result.error)
            }
        }
    }

    private val subSeries =
        SubSeriesAdder(
            scope = viewModelScope,
            errorBus = errorBus,
            hierarchy = seriesRepository.observeHierarchy(),
            parentId = { seriesIdFlow.value },
            createSeries = seriesEditRepository::createSeries,
            setParent = seriesEditRepository::setParent,
        )

    /** The "Add sub-series" sheet, opened from the page's tile (editors only). */
    val addSubSeries: StateFlow<AddSubSeriesUiState> = subSeries.state

    /** Handle the "Add sub-series" sheet's events. */
    fun onAddSubSeriesEvent(event: AddSubSeriesEvent) {
        subSeries.onEvent(event)
    }

    /**
     * Builds the [SeriesDetailUiState.Ready] projection of [page], folding live playback
     * [positions] and the progress of its [parts] into per-book progress, the finished set, and the resume target.
     */
    private fun buildReadyState(
        page: SeriesPage,
        positions: Map<BookId, PlaybackPosition>,
        parts: Map<String, EntryProgressUi>,
        folds: ReaderFolds,
    ): SeriesDetailUiState.Ready {
        val series = page.series
        val seriesId = series.id.value
        val lineage = page.lineage
        val books = page.books
        val totalDuration = books.sumOf { it.duration }.milliseconds

        val finishedBookIds = mutableSetOf<BookId>()
        val bookProgress = mutableMapOf<BookId, BookProgress.InProgress>()
        books.forEach { book ->
            val position = positions[book.id]
            when (val progress = BookProgress.of(position?.positionMs, book.duration, position?.isFinished == true)) {
                BookProgress.Finished -> finishedBookIds += book.id
                is BookProgress.InProgress -> bookProgress[book.id] = progress
                BookProgress.NotStarted -> Unit
            }
        }

        val wholeBooks =
            page.order.numberedList
                ?.rows
                .orEmpty()
                .filter { it.part == null }
                .mapNotNull { row -> positions[row.book.id].entryProgressIn(row.book)?.let { row.entryId to it } }
        val entryProgress = parts + wholeBooks
        val next = page.next(inProgress = bookProgress.keys, finished = finishedBookIds, entries = entryProgress)

        requestMissingCoverOnce(series, seriesId)

        return SeriesDetailUiState.Ready(
            seriesId = seriesId,
            seriesName = series.name,
            seriesDescription = series.description,
            // Every author across the whole series, deduped by id in first-appearance order, so a
            // multi-author series (Wheel of Time) or anthology surfaces all of them — not just the
            // first book's first author.
            seriesAuthors =
                books
                    .flatMap { it.authors }
                    .distinctBy { it.id },
            seriesNarrator =
                books
                    .firstOrNull()
                    ?.run { narrators.firstOrNull() }
                    ?.name,
            coverPath = resolveCoverPath(series, seriesId, books),
            featuredBookId = books.firstOrNull()?.run { id.value },
            totalDuration = totalDuration,
            books = books,
            bookProgress = bookProgress,
            finishedBookIds = finishedBookIds,
            resumeTarget = next?.let { BookId(it.bookId) },
            resumeBook = next,
            entryProgress = entryProgress,
            order = page.order.foldedBy(folds),
            canMakeOrders = page.canMakeOrders,
            nudge = page.nudge,
            ancestors = lineage.ancestors.map { SeriesCrumb(id = it.id.value, name = it.name) },
            childSeries =
                lineage.children.map { child ->
                    ChildSeriesUi(
                        id = child.series.id.value,
                        name = child.series.name,
                        coverPath =
                            child.series.coverPath
                                ?: child.bookIds.firstNotNullOfOrNull { id ->
                                    books.firstOrNull { it.id.value == id }?.coverPath
                                },
                        bookCount = child.bookIds.size,
                        finishedCount = child.bookIds.count { BookId(it) in finishedBookIds },
                        subSeriesCount = child.children.size,
                    )
                },
            bookSections =
                seriesBookSections(
                    pageId = seriesId,
                    pageName = series.name,
                    lineage = lineage,
                    flatBooks = books,
                    booksById = books.associateBy { it.id.value },
                    finishedBookIds = finishedBookIds,
                    expandOverrides = folds.expandedSections,
                ),
        )
    }

    /** Ask for the server's cover once per screen instance when the local file is missing. */
    private fun requestMissingCoverOnce(
        series: Series,
        seriesId: String,
    ) {
        if (coverFetchRequested || series.coverPath == null) return
        if (imageRepository.seriesCoverExists(seriesId)) return
        coverFetchRequested = true
        imageRepository.ensureSeriesCoverCached(seriesId)
    }

    /**
     * Resolves the cover path to display on the series detail hero.
     *
     * Priority:
     * 1. Local disk file (fastest — already downloaded)
     * 2. Server-side canonical [Series.coverPath] (set when metadata was applied)
     * 3. First book's cover as a visual fallback
     */
    private fun resolveCoverPath(
        series: Series,
        seriesId: String,
        books: List<BookListItem>,
    ): String? {
        if (imageRepository.seriesCoverExists(seriesId)) {
            return imageRepository.getSeriesCoverPath(seriesId)
        }
        return series.coverPath ?: books.firstOrNull()?.coverPath
    }
}

/**
 * UI state for the Series Detail screen.
 */
sealed interface SeriesDetailUiState {
    /** No series selected (pre-[SeriesDetailViewModel.loadSeries]). */
    data object Idle : SeriesDetailUiState

    /** Upstream has not yet produced data for the selected series. */
    data object Loading : SeriesDetailUiState

    /** Series and books loaded. */
    data class Ready(
        val seriesId: String,
        val seriesName: String,
        val seriesDescription: String?,
        /**
         * Every author across the series' books, deduped by id in first-appearance order.
         * Empty when no book has an author. The UI shows a collapsed summary that opens a sheet
         * listing all of them.
         */
        val seriesAuthors: List<BookContributor>,
        /** Primary narrator for the series, derived from its books. Null when unknown. */
        val seriesNarrator: String?,
        val coverPath: String?,
        val featuredBookId: String?,
        val totalDuration: Duration,
        val books: List<BookListItem>,
        /** Per-book listening progress ([BookProgress]: bar fraction, printed percent) for in-progress books only. */
        val bookProgress: Map<BookId, BookProgress.InProgress>,
        /** Books the user has finished. */
        val finishedBookIds: Set<BookId>,
        /**
         * Book to resume/start via the "Continue" action; null when all are finished. When [resumeBook] names a part,
         * that is what to start, not this whole book.
         */
        val resumeTarget: BookId?,
        /** The series above this one, root first — the breadcrumb. Empty for a root. */
        val ancestors: List<SeriesCrumb> = [],
        /** The direct sub-series, in sibling order. Empty for a series with none. */
        val childSeries: List<ChildSeriesUi> = [],
        /**
         * The book list's headings, in reading order. On a page with sub-series the books are grouped
         * under each sub-series and the page's own books come last; a flat page has one section,
         * shown without a heading.
         */
        val bookSections: List<SeriesBookSection> = [],
        /** What Continue resumes, with the series it is listed under; null when all are finished. */
        val resumeBook: SeriesResumeUi? = null,
        /**
         * Where the reader is with each row of a user-made order, by entry id; one they haven't started is not there.
         * [bookProgress] and [finishedBookIds] are about the page's whole books only.
         */
        val entryProgress: Map<String, EntryProgressUi> = emptyMap(),
        /** The order switcher, and the books as the chosen order lists them. [books] stays in Series order. */
        val order: SeriesOrderUi = SeriesOrderUi(),
        /** Whether the reader may make reading orders. "New reading order" is there only then. */
        val canMakeOrders: Boolean = false,
        /** Whether the server is up to it. While it isn't, "New reading order" is grayed and says why. */
        val makingOrders: FeatureAvailability = FeatureAvailability.Available,
        /** The "New reading order" dialog, while it is open. */
        val newOrder: NewOrderUi? = null,
        /** The new books the maker of the order showing is told about; null when there are none to mention. */
        val nudge: NewBooksNudgeUi? = null,
        /** Whether the reader may edit the series and its hierarchy (Edit metadata; admins always may). */
        val canEditMetadata: Boolean = false,
        /** Whether the device has a network route; hierarchy changes need the server. */
        val isOnline: Boolean = true,
    ) : SeriesDetailUiState {
        /** True when the page lists sub-series, and groups its books under them in Series order. */
        val isGrouped: Boolean get() = childSeries.isNotEmpty()

        /**
         * Whether the page shows the order switcher. A single book reads the same in either built-in order, so
         * it needs an order someone made — which an empty series may have too.
         */
        val offersOrders: Boolean get() = books.size > 1 || order.groups.isNotEmpty()

        /**
         * The series to name where a new order is offered, "New order for Mistborn", so that nobody takes it for one
         * of the series above. Null at the top of the hierarchy, where the plain "New reading order" is enough.
         */
        val newOrderSeriesName: String? get() = seriesName.takeIf { ancestors.isNotEmpty() }

        /** Number of finished books, for the hero "X finished" stat. */
        val finishedCount: Int get() = finishedBookIds.size

        /** How many of the page's [books] the chosen user-made order has, those it has only some parts of included. */
        val booksInOrder: Int
            get() {
                val list = order.list as? SeriesOrderList.Numbered ?: return 0
                val inOrder = list.rows.map { it.book.id }.toSet()
                val outside = list.notInOrder.map { it.id }.toSet() - inOrder
                return if (inOrder.isEmpty()) 0 else books.count { it.id !in outside }
            }

        fun formatTotalDuration(): String = DurationFormatter.hoursMinutes(totalDuration)
    }

    /** Load failed. */
    data class Error(
        val message: String,
    ) : SeriesDetailUiState
}

/** One step of a series' breadcrumb. */
data class SeriesCrumb(
    val id: String,
    val name: String,
)

/**
 * One sub-series as the series page lists it.
 *
 * @property bookCount every book in the sub-series and its own sub-series.
 * @property finishedCount how many of those the user has finished.
 */
data class ChildSeriesUi(
    val id: String,
    val name: String,
    val coverPath: String?,
    val bookCount: Int,
    val finishedCount: Int,
    /** How many series sit directly inside this one — the card's "2 series" hint. */
    val subSeriesCount: Int = 0,
) {
    /** Every book finished. */
    val isFinished: Boolean get() = bookCount > 0 && finishedCount == bookCount

    /** No book started or finished — "Not started". */
    val isNotStarted: Boolean get() = finishedCount == 0
}

/**
 * The book the Continue button resumes. On a page with sub-series, and on any page in a user-made order
 * ([SeriesOrderList.Numbered]), the button names the book and where it sits — "Continue The Hero of Ages",
 * "Mistborn Era 1 · Book 3" — because "Continue Book 3" would be ambiguous across four series, or beside that
 * order's own numbers.
 *
 * [hasStarted] is the one word every platform's button takes its verb from, so they cannot drift:
 * false reads en.json's `series.start_title` ("Start The Final Empire"), true `series.continue_title`
 * ("Continue The Hero of Ages"). The series line underneath is the same either way.
 *
 * @property sequence the book's number in [seriesName], formatted; null when unnumbered.
 * @property hasStarted true once any book on the page is begun or finished; false on an unstarted series. For a [part],
 *   which the button names by itself, true only once that part is begun.
 * @property order the book's place in the user-made order the page shows; null in the built-in orders, and for a
 *   book outside the order, which Continue turns to once the order is finished. When set, the line underneath reads
 *   "Ultimate Read Order · 8 of 28" instead of the series.
 * @property part the part of the book to resume, which [title] is then the name of; null for the whole book.
 */
data class SeriesResumeUi(
    val bookId: String,
    val title: String,
    val seriesName: String,
    val sequence: String?,
    val hasStarted: Boolean,
    val order: ResumeOrderUi? = null,
    val part: BookPart? = null,
)

/**
 * The groups the reader has folded or unfolded by hand, which beats each group's default.
 *
 * @property expandedSections sub-series id to expanded.
 * @property isNotInOrderCollapsed null until the reader touches the "not in this order" group.
 */
private data class ReaderFolds(
    val expandedSections: Map<String, Boolean> = emptyMap(),
    val isNotInOrderCollapsed: Boolean? = null,
)

private fun SeriesOrderUi.foldedBy(folds: ReaderFolds): SeriesOrderUi {
    val isCollapsed = folds.isNotInOrderCollapsed ?: return this
    val numbered = numberedList ?: return this
    return copy(list = numbered.copy(isNotInOrderCollapsed = isCollapsed))
}

/** [seriesId]'s page shows [orderId] without the reader following it, until the series shows [endsWith]. */
private data class Looking(
    val seriesId: SeriesId,
    val orderId: ReadingOrderId,
    val endsWith: ReadingOrderChoice,
)

/** A pick on [seriesId] that [token] can undo: [previous] is what the page had stored, null when it inherited. */
private data class UndoableChoice(
    val seriesId: SeriesId,
    val previous: ReadingOrderChoice?,
    val token: OrderUndoToken,
)
