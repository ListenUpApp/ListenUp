package com.calypsan.listenup.client.presentation.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.onFailure
import com.calypsan.listenup.client.core.error.ErrorMapper
import com.calypsan.listenup.client.core.fallbackTo
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.ScanProgressState
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.model.SyncState
import com.calypsan.listenup.client.domain.model.UpNextCard
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.LocalNetworkAccess
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.Reachability
import com.calypsan.listenup.client.domain.repository.ServerReachability
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi
import com.calypsan.listenup.client.presentation.connect.connectTarget
import com.calypsan.listenup.core.ServerUrl
import com.calypsan.listenup.core.currentHourOfDay
import com.calypsan.listenup.core.error.ErrorBus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException

private val logger = KotlinLogging.logger {}
private const val CONTINUE_LISTENING_LIMIT = 10

/**
 * UI state for the Home screen: a per-screen sealed hierarchy composed from the user, Continue Listening, shelves, the
 * shell's sync/connectivity state and the slot via `combine(...).stateIn(WhileSubscribed)`.
 */
sealed interface HomeUiState {
    /** Before the first emission, and while the loaded book is still being restored. */
    data object Loading : HomeUiState

    /** Home ready: the slot, the other books in progress, the reader's shelves and the shell's state. */
    data class Ready(
        /** The reader's own shelves, each with its cover tiles. */
        val myShelves: List<Shelf>,
        /**
         * Whether a sync PASS is running.
         *
         * ⛔ Not "is my library still arriving" — see [isBuildingInitialLibrary] below.
         */
        val isSyncing: Boolean,
        /**
         * Whether the FIRST population of this library is still arriving.
         *
         * Not the same question as [isSyncing], and the difference is load-bearing: the socket is
         * `Connected` for the whole of an initial seed, so [isSyncing] is **false** while thousands
         * of books are still streaming in. Anything that wants to explain a short or empty shelf
         * must read this — see the identical warning on
         * [com.calypsan.listenup.client.presentation.library.LibraryUiState.Loaded].
         */
        val isBuildingInitialLibrary: Boolean,
        /**
         * Whether the library is still arriving on this device — its first population, or a fresh device's first
         * catch-up. Home's first-sync strip reads this.
         */
        val isLibraryArriving: Boolean,
        val scanProgress: ScanProgressState?,
        /** The part of the day; each platform words the greeting from its catalogs. */
        val timeOfDay: TimeOfDay,
        /** The reader's first name, or null when their profile has none. */
        val firstName: String?,
        /** The one slot under the greeting, held until a decision point passes. */
        val slot: HomeSlot,
        /** Home's Continue listening: every book in progress, the loaded book first. */
        val continueListening: List<ContinueListeningItem>,
        /**
         * The next book in each reading order the reader follows, ready to draw in this order, before
         * [continueListening] in the same row. Where the row has a fixed number of places, [upNextPlaces] says how many
         * of them these take. Empty while the library is still arriving.
         */
        val upNext: List<UpNextCard>,
        /** Whether this device and the server can be reached. */
        val connectivity: HomeConnectivity,
        /**
         * Why Continue Listening could not load while the rest of Home did, or null. While it is set the
         * slot is [HomeSlot.Absent], so each platform draws the failure line in the slot's place.
         */
        val continueListeningError: AppError?,
    ) : HomeUiState {
        /**
         * Whether this device cannot stream right now — offline, or the server is out of reach. Independent of
         * [continueListeningError]: both can show at once.
         */
        val isOffline: Boolean
            get() = connectivity != HomeConnectivity.Online

        /** Whether the Continue listening row has anything in it: a book in progress or an Up next card. */
        val hasInProgressRow: Boolean
            get() = continueListening.isNotEmpty() || upNext.isNotEmpty()

        /** Whether Home shows the library-arriving strip above the slot: arriving, or a scan is running. */
        val showsArrivalStrip: Boolean
            get() = isLibraryArriving || scanProgress != null

        /**
         * Whether My shelves shows its loading state: the library is still arriving and no shelf has landed, so an
         * empty list is not yet the reader's (never the "a shelf is your own list" invitation during first sync).
         */
        val showsShelvesLoading: Boolean
            get() = isLibraryArriving && myShelves.isEmpty()

        /** Whether pull-to-refresh shows as running: a sync pass is. */
        val isLoading: Boolean
            get() = isSyncing
    }

    /** Home could not load at all; [error] says why, as a typed value each platform words. The greeting stays. */
    data class Error(
        val error: AppError,
        /** The part of the day, so the greeting survives the failure. */
        val timeOfDay: TimeOfDay,
    ) : HomeUiState
}

/**
 * ViewModel for the Home screen.
 *
 * The slot comes from [HomeSlotPresenter]. This ViewModel adds the decision points only it can see — an explicit
 * [refresh] and a [dismissFinished] — and the two finish-card actions. Play actions are not here: platforms call the
 * player's play entry.
 *
 * @param observeUpNext the Up next cards; asked only once the library has arrived.
 * @param activeServerUrl the URL every request goes to; its host is what the local-network gate is asked about.
 * @param localNetworkAccess tells a server that is down apart from one the operating system is blocking.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel internal constructor(
    private val homeRepository: HomeRepository,
    userRepository: UserRepository,
    shelfRepository: ShelfRepository,
    private val syncRepository: SyncRepository,
    private val slotPresenter: HomeSlotPresenter,
    private val observeUpNext: () -> Flow<List<UpNextCard>>,
    private val serverReachability: ServerReachability,
    networkMonitor: NetworkMonitor,
    activeServerUrl: Flow<ServerUrl?>,
    private val localNetworkAccess: LocalNetworkAccess,
    private val errorBus: ErrorBus,
    private val currentHour: () -> Int = { currentHourOfDay() },
) : ViewModel() {
    private val userFlow = userRepository.observeCurrentUser()

    private val shelvesFlow: Flow<List<Shelf>> =
        userFlow.flatMapLatest { user ->
            val userId = user?.run { id.value } ?: return@flatMapLatest flowOf([])
            shelfRepository.observeMyShelves(userId)
        }

    /**
     * Set when this run's Continue Listening or Up next observation fell back to nothing, so [refresh] knows the run
     * needs restarting even though the screen is not in [HomeUiState.Error].
     */
    @Volatile private var rowReadFailed = false

    private fun continueListeningFlow(): Flow<ContinueListeningRead> =
        homeRepository
            .observeContinueListening(CONTINUE_LISTENING_LIMIT)
            .map { ContinueListeningRead(it, error = null) }
            .fallbackTo { e ->
                logger.error(e) { "Error observing continue listening" }
                rowReadFailed = true
                ContinueListeningRead([], ErrorMapper.map(e))
            }

    /** The library's first population and this device's first catch-up, folded (`combine` is typed to five flows). */
    private val arrivalFlow: Flow<LibraryArrival> =
        combine(syncRepository.buildingInitialLibrary, syncRepository.firstCatchUpRunning, ::LibraryArrival)

    private val libraryArriving: Flow<Boolean> = arrivalFlow.map { it.isArriving }.distinctUntilChanged()

    /**
     * The Up next cards. Null, not known yet, while the library is still arriving: books land in any order, so a card
     * could name the wrong one and then change. A failure costs only the cards.
     */
    private fun upNextFlow(): Flow<List<UpNextCard>?> =
        libraryArriving
            .flatMapLatest { arriving -> if (arriving) flowOf(null) else observeUpNext() }
            .fallbackTo { e ->
                logger.error(e) { "Error observing Up next" }
                rowReadFailed = true
                []
            }

    /** Bumped by [retryAfterLocalNetworkGrant] so the gate is asked again: granting access moves nothing else. */
    private val localNetworkRechecks = MutableStateFlow(0)

    private val connectivityFlow: Flow<HomeConnectivity> =
        combine(
            flow = networkMonitor.onlineFlow,
            flow2 = serverReachability.state,
            flow3 = activeServerUrl,
            flow4 = localNetworkRechecks,
        ) { online, reachability, url, _ -> ConnectivityFacts(online, reachability, url) }
            .mapLatest { facts ->
                connectivityOf(facts.isDeviceOnline, facts.reachability) {
                    facts.activeUrl != null && isBlockedByLocalNetworkGate(facts.activeUrl)
                }
            }.distinctUntilChanged()

    // Folded into one upstream because `combine` is typed to five flows.
    private val shellFlow: Flow<HomeShell> =
        combine(
            flow = syncRepository.syncState,
            flow2 = arrivalFlow,
            flow3 = syncRepository.scanProgress,
            flow4 = connectivityFlow,
        ) { sync, arrival, scan, connectivity ->
            HomeShell(
                isSyncing = sync is SyncState.Syncing || sync is SyncState.Progress,
                isBuildingInitialLibrary = arrival.isBuilding,
                isLibraryArriving = arrival.isArriving,
                scanProgress = scan,
                connectivity = connectivity,
            )
        }

    /**
     * Whether the local-network gate is what keeps [url] out of reach. It only refines a failure that already
     * happened, so a gate that cannot answer leaves the plain "server unreachable" verdict standing.
     */
    private suspend fun isBlockedByLocalNetworkGate(url: ServerUrl): Boolean {
        val target = connectTarget(url.value) ?: return false
        return try {
            localNetworkAccess.isDeniedFor(target.host, target.port)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warn(e) { "Local network gate could not answer for ${url.value}; reporting the server unreachable" }
            false
        }
    }

    /**
     * Bumped by [refresh] to re-run a failed pipeline.
     *
     * ⛔ Both fallbacks — the screen's Error and Continue Listening's empty row — sit INSIDE the
     * [flatMapLatest], so a failure ends one run rather than the flow the screen is subscribed to.
     */
    private val pipelineRuns = MutableStateFlow(0)

    /** Moves on every explicit refresh and dismissal: the slot's own decision points. */
    private val decisionRuns = MutableStateFlow(0)

    /** Finishes dismissed this visit (book → its finishedAt), hidden before Room has caught up. */
    private val dismissedHere = MutableStateFlow<Map<String, Long>>(emptyMap())

    val state: StateFlow<HomeUiState> =
        pipelineRuns
            .flatMapLatest { homeStatePipeline() }
            .stateIn(
                scope = viewModelScope,
                started = WhileSubscribedForUi,
                initialValue = HomeUiState.Loading,
            )

    private fun homeStatePipeline(): Flow<HomeUiState> =
        channelFlow {
            // One Continue Listening subscription feeds both the slot and the rail.
            val continueListening = continueListeningFlow().stateIn(this)
            val slot =
                slotPresenter.observe(
                    continueListening = continueListening.map { it.items },
                    isLibraryArriving = libraryArriving,
                    decisionRuns = decisionRuns,
                    dismissedHere = dismissedHere,
                )
            // Home waits for the first Up next answer, so the nothing-in-progress card can't show and then give way.
            val row = combine(continueListening, upNextFlow(), ::HomeRow)
            combine(
                flow = userFlow,
                flow2 = row,
                flow3 = shelvesFlow,
                flow4 = shellFlow,
                flow5 = slot,
            ) { user, [read, upNext], shelves, shell, slotState ->
                if (slotState == null) {
                    HomeUiState.Loading
                } else {
                    val timeOfDay = timeOfDayAt(currentHour())
                    val firstName = firstNameOf(user?.displayName)
                    HomeUiState.Ready(
                        myShelves = shelves,
                        isSyncing = shell.isSyncing,
                        isBuildingInitialLibrary = shell.isBuildingInitialLibrary,
                        isLibraryArriving = shell.isLibraryArriving,
                        scanProgress = shell.scanProgress,
                        timeOfDay = timeOfDay,
                        firstName = firstName,
                        // A failed read leaves Continue Listening empty, which the slot rules would read as a new
                        // listener or nothing in progress. The slot is the failure instead.
                        slot =
                            if (read.error == null) {
                                slotState.slot.givingWayTo(upNext, slotState.continueListening)
                            } else {
                                HomeSlot.Absent
                            },
                        continueListening = if (read.error == null) slotState.continueListening else [],
                        upNext = upNext?.takeIf { read.error == null } ?: [],
                        connectivity = shell.connectivity,
                        continueListeningError = read.error,
                    )
                }
            }.collect { send(it) }
        }.fallbackTo { e ->
            logger.error(e) { "Home state pipeline failed" }
            HomeUiState.Error(ErrorMapper.map(e), timeOfDayAt(currentHour()))
        }

    /**
     * Refresh Home: a decision point for the slot, a full sync, and a re-run of a pipeline that
     * failed. A healthy pipeline is already live on Room and is left alone.
     */
    fun refresh() {
        viewModelScope.launch { refreshNow() }
    }

    /**
     * [refresh], but suspending until the sync has finished (success or failure), so a pull-to-refresh spinner can
     * stay up for exactly as long as the refresh takes. Sync failures are logged, not thrown.
     */
    suspend fun refreshNow() {
        if (state.value is HomeUiState.Error || rowReadFailed) {
            rowReadFailed = false
            pipelineRuns.update { it + 1 }
        }
        decisionRuns.update { it + 1 }
        logger.debug { "Refresh: triggering sync to pull latest progress" }
        syncRepository
            .sync()
            .onFailure { logger.warn { "Home refresh sync failed: ${it.message}" } }
    }

    /**
     * Dismiss the just-finished card for [bookId] on every device. The card goes at once (a decision
     * point); if the dismissal cannot be saved, it comes back and the error bus says why.
     */
    fun dismissFinished(bookId: String) {
        val ready = state.value as? HomeUiState.Ready ?: return
        val card = (ready.slot as? HomeSlot.JustFinished)?.card ?: return
        if (card.book.bookId != bookId) return
        dismissedHere.update { it + (bookId to card.finishedAtMs) }
        decisionRuns.update { it + 1 }
        viewModelScope.launch {
            slotPresenter.dismissFinished(bookId).onFailure { error ->
                errorBus.emit(error)
                dismissedHere.update { it - bookId }
                decisionRuns.update { it + 1 }
            }
        }
    }

    /** Ask for the server again (web's "Retry"). The answer arrives through [state]'s connectivity. */
    fun retryConnection() {
        viewModelScope.launch { serverReachability.retry() }
    }

    /**
     * Local network access may have just been granted — the permission dialog answered, or the user came back
     * from Settings. While Home reads [HomeConnectivity.LocalNetworkBlocked], ask the gate again and reconnect at
     * once rather than leaving the user to wait out the reconnect backoff. Otherwise does nothing, so a platform can
     * call it on every return to the foreground.
     */
    fun retryAfterLocalNetworkGrant() {
        val ready = state.value as? HomeUiState.Ready ?: return
        if (ready.connectivity != HomeConnectivity.LocalNetworkBlocked) return
        localNetworkRechecks.update { it + 1 }
        viewModelScope.launch { serverReachability.retry() }
    }

    /** Rate [bookId] from its just-finished card, on Now Playing's scale: [halfStars] 2..10. */
    fun rateFinished(
        bookId: String,
        halfStars: Int,
    ) {
        viewModelScope.launch {
            slotPresenter.rateFinished(bookId, halfStars).onFailure(errorBus::emit)
        }
    }
}

/** One Continue Listening read: the items, and why they are empty if the read failed. */
private data class ContinueListeningRead(
    val items: List<ContinueListeningItem>,
    val error: AppError?,
)

/** What Home's Continue listening row is made from, folded for `combine`. */
private data class HomeRow(
    val read: ContinueListeningRead,
    val upNext: List<UpNextCard>?,
)

/** What Home's connectivity is decided from, folded for `combine`. */
private data class ConnectivityFacts(
    val isDeviceOnline: Boolean,
    val reachability: Reachability,
    val activeUrl: ServerUrl?,
)

/** The shell's sync and connectivity state, folded for `combine`. */
private data class HomeShell(
    val isSyncing: Boolean,
    val isBuildingInitialLibrary: Boolean,
    val isLibraryArriving: Boolean,
    val scanProgress: ScanProgressState?,
    val connectivity: HomeConnectivity,
)

/** Whether the library is still arriving: its first population, or this device's first catch-up. */
private data class LibraryArrival(
    val isBuilding: Boolean,
    val isFirstCatchUp: Boolean,
) {
    val isArriving: Boolean get() = isBuilding || isFirstCatchUp
}
