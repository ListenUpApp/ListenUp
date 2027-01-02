package com.calypsan.listenup.client.presentation.discover

import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.Flow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.core.error.ErrorBus
import com.calypsan.listenup.client.core.error.ErrorMapper
import com.calypsan.listenup.client.core.TypedAppErrorException
import com.calypsan.listenup.client.core.fallbackTo
import com.calypsan.listenup.client.domain.model.ActiveSession
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.repository.ActiveSessionRepository
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DiscoveryBook
import com.calypsan.listenup.client.domain.repository.DiscoveryPick
import com.calypsan.listenup.client.domain.repository.Reachability
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.ServerReachability
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.UserProfileRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.domain.BookProgress
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.calypsan.listenup.client.presentation.WhileSubscribedForUi

private val logger = KotlinLogging.logger {}

/**
 * ViewModel for the Discover screen.
 *
 * Discovery data comes from a mix of local Room and RPC:
 * - What others are listening to: the ACL-filtered [com.calypsan.listenup.api.SocialService.currentlyListening]
 *   RPC, re-fetched on each presence nudge + firehose reconnect (via [ActiveSessionRepository]).
 *   Live listeners first, then each other person's most recently played book — the section stays
 *   useful on a server where nobody happens to be listening this minute
 * - Discover something new: random unstarted books from books table
 * - Recently added: newest books from books table
 * - Shelves from other users: fetched on demand via [ShelfRepository.discoverShelves] RPC
 *   (other users' shelves never enter Room; each [refresh] issues a fresh network call)
 *
 * Discover-new and recently-added are offline-first — they work instantly after initial sync.
 * Currently-listening and discover-shelves require connectivity for each load.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverViewModel(
    private val bookRepository: BookRepository,
    private val positionRepository: PlaybackPositionRepository,
    activeSessionRepository: ActiveSessionRepository,
    private val authSession: AuthSession,
    private val shelfRepository: ShelfRepository,
    serverReachability: ServerReachability,
    userProfileRepository: UserProfileRepository,
    userRepository: UserRepository,
    private val errorBus: ErrorBus,
) : ViewModel() {
    // === Discover Shelves State (on-demand RPC) ===

    /**
     * Discovered shelves are an on-demand RPC read (other users' shelves never enter Room).
     * Loaded on init and refreshed via [refresh]; the latest result is held here.
     */
    val discoverShelvesState: StateFlow<DiscoverShelvesUiState>
        field = MutableStateFlow<DiscoverShelvesUiState>(DiscoverShelvesUiState.Loading)

    init {
        // Load discovered shelves on screen open (on-demand RPC, not Room-backed).
        loadDiscoverShelves()
        // Shelves are not a Room mirror, and a Listening now whose first fetch failed has ended its flow, so a
        // reconnect heals neither by itself: each time the connection comes back, each failed one fetches once more,
        // as every Room-backed section recovers. A reconnect, not a reachability flip: a dead socket the stream
        // replaces within the health debounce never flips reachability, and left both failed until a page refresh.
        viewModelScope.launch {
            serverReachability.regained.collect {
                if (discoverShelvesState.value is DiscoverShelvesUiState.Error) loadDiscoverShelves()
                retryListeningNow()
            }
        }
    }

    /**
     * How many people Discover's social sections can draw on: [CommunitySize.Unknown] until the roster
     * has synced, then [CommunitySize.JustYou] or [CommunitySize.Others]. Read by Listening now, the
     * leaderboard and Shelves by others to choose their only-you treatment.
     */
    val communitySize: StateFlow<CommunitySize> =
        authSession.authState
            .flatMapLatest { auth ->
                if (auth is AuthState.Authenticated) {
                    userProfileRepository.observeRosterUserIds().map { ids -> communitySizeOf(ids, auth.userId.value) }
                } else {
                    flowOf(CommunitySize.Unknown)
                }
            }.fallbackTo { e ->
                logger.warn(e) { "Community size unavailable" }
                CommunitySize.Unknown
            }.stateIn(
                scope = viewModelScope,
                started = WhileSubscribedForUi,
                initialValue = CommunitySize.Unknown,
            )

    /** Who is looking, for the invitation's avatar and its admin-only button; null while signed out. */
    val viewer: StateFlow<DiscoverViewer?> =
        userRepository
            .observeCurrentUser()
            .map { user -> user?.let { DiscoverViewer(it.id.value, it.displayName, canInvite = it.isAdmin) } }
            .fallbackTo { e ->
                logger.warn(e) { "Viewer unavailable" }
                null
            }.stateIn(viewModelScope, WhileSubscribedForUi, initialValue = null)

    // === Currently Listening State (from SocialService RPC) ===

    /**
     * Observe active sessions via [ActiveSessionRepository], which fetches the ACL-filtered
     * [com.calypsan.listenup.api.SocialService.currentlyListening] RPC (the server excludes the
     * caller). Re-fetched on every presence nudge ([com.calypsan.listenup.client.data.sync.PresenceRefreshSignal])
     * and firehose reconnect.
     */
    private val currentlyListeningFlow =
        authSession.authState.flatMapLatest { authState ->
            if (authState is AuthState.Authenticated) {
                activeSessionRepository.observeActiveSessions(authState.userId.value)
            } else {
                flowOf([])
            }
        }

    /**
     * Bumped by [refresh] to re-run a failed currently-listening observation.
     *
     * ⛔ The fallback sits INSIDE the [flatMapLatest], so a failure ends one run rather than the flow
     * the screen is subscribed to — see [discoverBooksDraws].
     */
    private val currentlyListeningRuns = MutableStateFlow(0)

    val currentlyListeningState: StateFlow<CurrentlyListeningUiState> =
        currentlyListeningRuns
            .flatMapLatest {
                combine(currentlyListeningFlow, serverReachability.state) { sessions, reachability ->
                    CurrentlyListeningUiState.Ready(
                        sessions = sessions.map { it.toUiModel() },
                        observedAtMs = sessions.maxOfOrNull { it.observedAtMs },
                        // Unknown (still connecting) is not stale: only a known-down server dates the roster.
                        isStale = reachability is Reachability.Unreachable,
                    ) as CurrentlyListeningUiState
                }.onStart { emit(CurrentlyListeningUiState.Loading) }
                    .fallbackTo { e ->
                        logger.error(e) { "Error observing currently listening" }
                        CurrentlyListeningUiState.Error((e as? TypedAppErrorException)?.error ?: ErrorMapper.map(e))
                    }
            }.stateIn(
                scope = viewModelScope,
                started = WhileSubscribedForUi,
                initialValue = CurrentlyListeningUiState.Loading,
            )

    /**
     * Convert ActiveSession domain model to UI model. [ActiveSession.isLive] and
     * [ActiveSession.lastActiveAtMs] carry through untouched: the section renders "Listening now"
     * or a relative time off exactly those two, and the order they arrive in is already correct.
     */
    private fun ActiveSession.toUiModel(): CurrentlyListeningUiSession =
        CurrentlyListeningUiSession(
            sessionId = sessionId,
            userId = userId,
            bookId = bookId,
            bookTitle = book.title,
            authorName = book.authorName,
            coverPath = book.coverPath,
            coverHash = book.coverHash,
            displayName = user.displayName,
            lastActiveAt = lastActiveAtMs,
            isLive = isLive,
        )

    // === Discover Books State (Random Unstarted from Room) ===

    /**
     * Bumped by [refresh] to trigger a fresh random selection. We do not observe the
     * upstream flow reactively because the SQL uses RANDOM() — a live subscription
     * would reshuffle on every invalidation.
     *
     * ⛔ The fallback sits INSIDE the [flatMapLatest], so a failure ends one load rather than the
     * flow the screen is subscribed to. Outside it, the Error was the flow's last word: every later
     * [refresh] bumped a trigger nothing was collecting any more. `LibraryViewModel` has the same
     * shape for the same reason.
     *
     * Bumped by [shuffle] and [refresh].
     */
    private val discoverBooksDraws = MutableStateFlow(0)

    val discoverBooksState: StateFlow<DiscoverBooksUiState> =
        discoverBooksDraws
            .flatMapLatest {
                flow<DiscoverBooksUiState> {
                    var drawn = drawPicks()
                    emit(drawn)
                    if (drawn == DiscoverBooksUiState.Ready([])) {
                        // An empty library may only be one still syncing in: draw again once it has books,
                        // rather than saying "Nothing new just yet" beside them for the rest of the visit.
                        bookRepository.observeRecentlyAddedBooks(limit = 1).first { it.isNotEmpty() }
                        drawn = drawPicks()
                        emit(drawn)
                    }
                    if (drawn is DiscoverBooksUiState.Ready && drawn.books.isNotEmpty()) emitAll(stillNew(drawn.books))
                }.fallbackTo { e ->
                    logger.error(e) { "Error loading discover books" }
                    DiscoverBooksUiState.Error(ErrorMapper.map(e))
                }
            }.stateIn(
                scope = viewModelScope,
                started = WhileSubscribedForUi,
                initialValue = DiscoverBooksUiState.Loading,
            )

    /**
     * What is left of [drawn] as the listener starts or finishes them: a page that stays open, as a television's Home
     * does, must not offer the book they have just had as new. The others stay where they are. Once none is left there
     * are new ones, followed in the same way, until a draw brings none. A change brings one draw at most, so one that
     * brings back what has just left isn't made again at once.
     */
    private fun stillNew(drawn: List<DiscoverUiBook>): Flow<DiscoverBooksUiState> =
        flow {
            var picks = drawn
            emitAll(
                positionRepository
                    .observeAll()
                    .map { places ->
                        places.values.filter(::isBegun).mapTo(HashSet()) { it.bookId }
                    }.distinctUntilChanged()
                    .transformWhile { begun ->
                        val left = picks.filterNot { it.id in begun }
                        if (left.isNotEmpty()) {
                            emit(DiscoverBooksUiState.Ready(left))
                        } else {
                            val next = drawPicks()
                            emit(next)
                            picks = (next as? DiscoverBooksUiState.Ready)?.books.orEmpty()
                        }
                        picks.isNotEmpty()
                    },
            )
        }

    /**
     * Whether the listener has started or finished the book at [place]. Any place past the start counts, so its length,
     * which a place doesn't carry, decides nothing here: at the very start a book is finished only if it is marked so.
     */
    private fun isBegun(place: PlaybackPosition): Boolean =
        place.positionMs > 0 ||
            BookProgress.of(place.positionMs, durationMs = 0, place.isFinished) is BookProgress.Finished

    /**
     * One draw of ten picks. An empty draw means "started everything" only when the library has books at all;
     * over an empty library it is an empty Ready.
     */
    private suspend fun drawPicks(): DiscoverBooksUiState {
        val books = bookRepository.observeRandomUnstartedBooks(limit = 10).first()
        val libraryHasBooks =
            books.isNotEmpty() || bookRepository.observeRecentlyAddedBooks(limit = 1).first().isNotEmpty()
        return if (books.isEmpty() && libraryHasBooks) {
            DiscoverBooksUiState.AllStarted
        } else {
            DiscoverBooksUiState.Ready(books = books.map { it.toDiscoverUiBook() })
        }
    }

    /**
     * Draw ten different books for "Something new". Only the picks change: shelves, listeners and
     * recently added are left alone, so pressing Shuffle never costs a network call.
     */
    fun shuffle() {
        discoverBooksDraws.update { it + 1 }
    }

    /**
     * Convert a [DiscoveryPick] to its "Something new" card.
     */
    private fun DiscoveryPick.toDiscoverUiBook(): DiscoverUiBook =
        DiscoverUiBook(
            id = id,
            title = title,
            authorName = authorName,
            coverPath = coverPath,
            coverHash = coverHash,
            seriesName = seriesName,
            sequenceLabel = sequenceLabel,
            durationMs = durationMs,
        )

    // === Recently Added State (from Room) ===

    private val recentlyAddedRuns = MutableStateFlow(0)

    /**
     * Observe recently added books from Room with author info.
     * Sorted by createdAt timestamp descending.
     *
     * Restartable through [recentlyAddedRuns] for the same reason as [currentlyListeningState].
     */
    val recentlyAddedState: StateFlow<RecentlyAddedUiState> =
        recentlyAddedRuns
            .flatMapLatest {
                bookRepository
                    .observeRecentlyAddedBooks(limit = 10)
                    .map<_, RecentlyAddedUiState> { books ->
                        RecentlyAddedUiState.Ready(books = books.map { it.toRecentlyAddedUiBook() })
                    }.onStart { emit(RecentlyAddedUiState.Loading) }
                    .fallbackTo { e ->
                        logger.error(e) { "Error observing recently added books" }
                        RecentlyAddedUiState.Error(ErrorMapper.map(e))
                    }
            }.stateIn(
                scope = viewModelScope,
                started = WhileSubscribedForUi,
                initialValue = RecentlyAddedUiState.Loading,
            )

    /**
     * Convert DiscoveryBook domain model to RecentlyAddedUiBook.
     */
    private fun DiscoveryBook.toRecentlyAddedUiBook(): RecentlyAddedUiBook =
        RecentlyAddedUiBook(
            id = id,
            title = title,
            authorName = authorName,
            coverPath = coverPath,
            coverHash = coverHash,
            createdAt = createdAt,
        )

    /**
     * Convert Shelf domain model to UI model.
     */
    private fun Shelf.toUiModel(): DiscoverShelfUi =
        DiscoverShelfUi(
            id = id.value,
            name = name,
            description = description,
            bookCount = bookCount,
            totalDurationSeconds = totalDurationSeconds,
            covers = covers,
        )

    /**
     * Fetch discovered shelves from the server and publish the grouped UI state.
     * Groups by owner so the screen can render each user's shelves together.
     */
    private suspend fun fetchDiscoverShelves() {
        if (authSession.authState.value !is AuthState.Authenticated) {
            logger.debug { "Not authenticated, skipping shelf fetch" }
            return
        }

        when (val result = shelfRepository.discoverShelves()) {
            is AppResult.Success -> {
                val userShelves =
                    result.data
                        .groupBy { it.ownerId }
                        .map { [ownerId, ownerShelves] ->
                            DiscoverUserShelves(
                                user =
                                    DiscoverShelfOwner(
                                        id = ownerId,
                                        displayName = ownerShelves.first().ownerDisplayName,
                                    ),
                                shelves = ownerShelves.map { it.toUiModel() },
                            )
                        }
                discoverShelvesState.value = DiscoverShelvesUiState.Ready(users = userShelves)
            }

            is AppResult.Failure -> {
                // Offline is an expected state on this background load, not a snackbar-worthy fault —
                // the section degrades to its local empty/error state. Only genuine (non-connectivity)
                // errors reach the global bus and the error log; connectivity misses are logged quietly.
                if (result.error.isConnectivityFailure()) {
                    logger.debug { "Discover shelves unavailable offline: ${result.error.message}" }
                } else {
                    errorBus.emit(result.error)
                    logger.error { "Failed to load discover shelves: ${result.error.message}" }
                }
                discoverShelvesState.value = DiscoverShelvesUiState.Error(result.error)
            }
        }
    }

    private fun loadDiscoverShelves() {
        viewModelScope.launch { fetchDiscoverShelves() }
    }

    /**
     * Refresh all discovery content.
     * - Shelves: re-fetched via the discover RPC
     * - Books: a new draw, as [shuffle]
     * - Sessions & recently added: live flows that update themselves, so only a FAILED one is
     *   restarted — re-subscribing a healthy one would say the same thing again
     */
    fun refresh() {
        viewModelScope.launch { refreshNow() }
    }

    /**
     * [refresh], but suspending until the shelves fetch has finished (success or failure). The books draw and the
     * live sections only restart a flow, so the shelves fetch is the one piece of work with an end to wait for.
     */
    suspend fun refreshNow() {
        discoverBooksDraws.update { it + 1 }
        retryListeningNow()
        retryRecentlyAdded()
        fetchDiscoverShelves()
    }

    /** Try again on a failed Listening now: restarts that section only. */
    fun retryListeningNow() {
        if (currentlyListeningState.value is CurrentlyListeningUiState.Error) currentlyListeningRuns.update { it + 1 }
    }

    /** Try again on a failed Recently added: restarts that section only. */
    fun retryRecentlyAdded() {
        if (recentlyAddedState.value is RecentlyAddedUiState.Error) recentlyAddedRuns.update { it + 1 }
    }

    /** Try again on Shelves by others: shows its skeleton and refetches; nothing else moves. Picks retry is [shuffle]. */
    fun retryShelvesByOthers() {
        discoverShelvesState.value = DiscoverShelvesUiState.Loading
        loadDiscoverShelves()
    }
}

/**
 * Connectivity faults (offline / timed-out) are expected states on a background load, not
 * snackbar-worthy errors. Matched by typed subtype — never by `message` string.
 */
internal fun AppError.isConnectivityFailure(): Boolean =
    this is TransportError.NetworkUnavailable || this is TransportError.Timeout
