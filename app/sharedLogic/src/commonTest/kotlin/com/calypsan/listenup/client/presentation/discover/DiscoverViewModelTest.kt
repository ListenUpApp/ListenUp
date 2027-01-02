package com.calypsan.listenup.client.presentation.discover

import com.calypsan.listenup.client.domain.model.ActiveSession
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.model.ShelfCover
import com.calypsan.listenup.client.domain.repository.ActiveSessionRepository
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DiscoveryBook
import com.calypsan.listenup.client.domain.repository.DiscoveryPick
import com.calypsan.listenup.client.domain.repository.Reachability
import com.calypsan.listenup.client.domain.repository.ServerReachability
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.repository.UserProfileRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.test.SimulatedFailure
import com.calypsan.listenup.client.test.fake.FakePlaybackPositionRepository
import com.calypsan.listenup.client.test.fake.positionFor
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.answering.sequentiallyReturns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.advanceTimeBy
import com.calypsan.listenup.client.core.TypedAppErrorException
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.error.ErrorBus
import com.calypsan.listenup.core.ShelfId
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.error.UnexpectedClientError

/**
 * Tests for [DiscoverViewModel].
 *
 * Each of the four sections has its own `StateFlow<…UiState>` pipeline and is
 * exercised independently. All covered behaviours:
 * - Initial `Loading` before any subscription on `currentlyListeningState`
 * - `Ready` emissions from Room-backed flows (authenticated and unauthenticated
 *   branches for currently-listening)
 * - `Error` emissions when the upstream flow throws
 * - `discoverBooksState` initial random load via the refresh trigger and
 *   re-query on `refresh()`
 * - discover shelves: on-demand RPC load on init, grouped-by-owner Ready state,
 *   and Error state when the RPC fails
 *
 * Uses Mokkery for mocking all four repositories plus `AuthSession`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverViewModelTest :
    FunSpec({
        val testDispatcher = StandardTestDispatcher()

        // ========== Test Data Factories ==========

        fun createActiveSession(
            sessionId: String = "active-1",
            userId: String = OTHER_USER_ID,
            bookId: String = "book-1",
            lastActiveAtMs: Long = 0L,
            isLive: Boolean = true,
            observedAtMs: Long = 0L,
        ): ActiveSession =
            ActiveSession(
                sessionId = sessionId,
                userId = userId,
                bookId = bookId,
                lastActiveAtMs = lastActiveAtMs,
                isLive = isLive,
                observedAtMs = observedAtMs,
                user =
                    ActiveSession.SessionUser(
                        displayName = "Reader",
                        avatarType = "initials",
                        avatarValue = null,
                        avatarColor = "#FF0000",
                    ),
                book =
                    ActiveSession.SessionBook(
                        id = bookId,
                        title = "Some Book",
                        coverPath = null,
                        authorName = "An Author",
                    ),
            )

        fun createDiscoveryBook(
            id: String = "book-1",
            title: String = "A Book",
            coverHash: String? = null,
        ): DiscoveryBook =
            DiscoveryBook(
                id = id,
                title = title,
                authorName = "An Author",
                coverPath = null,
                coverHash = coverHash,
                createdAt = 0L,
            )

        fun createDiscoveryPick(
            id: String = "book-1",
            seriesName: String? = null,
            sequenceLabel: String? = null,
            durationMs: Long = 0L,
        ): DiscoveryPick =
            DiscoveryPick(
                id = id,
                title = "A Book",
                authorName = "An Author",
                coverPath = null,
                coverHash = null,
                seriesName = seriesName,
                sequenceLabel = sequenceLabel,
                durationMs = durationMs,
            )

        fun createShelf(
            id: String = "shelf-1",
            ownerId: String = OTHER_USER_ID,
            ownerDisplayName: String = "Alice",
            covers: List<ShelfCover> = [],
        ): Shelf =
            Shelf(
                id = ShelfId(id),
                name = "A Shelf",
                description = null,
                isPrivate = false,
                ownerId = ownerId,
                ownerDisplayName = ownerDisplayName,
                bookCount = 0,
                totalDurationSeconds = 0L,
                createdAtMs = 0L,
                updatedAtMs = 0L,
                covers = covers,
            )

        fun user(
            id: String,
            name: String,
            isAdmin: Boolean,
        ): User =
            User(
                id = UserId(id),
                email = "$id@example.com",
                displayName = name,
                isAdmin = isAdmin,
                createdAtMs = 0L,
                updatedAtMs = 0L,
            )

        // ========== Test Fixture ==========

        class TestFixture {
            val bookRepository: BookRepository = mock()
            val positions = FakePlaybackPositionRepository()
            val activeSessionRepository: ActiveSessionRepository = mock()
            val authSession: AuthSession = mock()
            val shelfRepository: ShelfRepository = mock()
            val userProfileRepository: UserProfileRepository = mock()
            val rosterFlow = MutableStateFlow<List<String>?>(null)
            val userRepository: UserRepository = mock()
            val currentUser = MutableStateFlow<User?>(null)

            val authStateFlow = MutableStateFlow<AuthState>(AuthState.Initializing)
            val activeSessionsFlow = MutableStateFlow<List<ActiveSession>>([])
            val recentlyAddedFlow = MutableStateFlow<List<DiscoveryBook>>([])
            val reachability = MutableStateFlow<Reachability>(Reachability.Reachable)
            val regained = MutableSharedFlow<Unit>()
            val errorBus = ErrorBus()

            fun build(): DiscoverViewModel =
                DiscoverViewModel(
                    bookRepository = bookRepository,
                    positionRepository = positions,
                    activeSessionRepository = activeSessionRepository,
                    authSession = authSession,
                    shelfRepository = shelfRepository,
                    serverReachability =
                        object : ServerReachability {
                            override val state: StateFlow<Reachability> = reachability

                            override val regained: Flow<Unit> = this@TestFixture.regained

                            override suspend fun retry() = Unit
                        },
                    userProfileRepository = userProfileRepository,
                    userRepository = userRepository,
                    errorBus = errorBus,
                )
        }

        fun createFixture(
            authState: AuthState = AuthState.Authenticated(userId = UserId(USER_ID), sessionId = SessionId(SESSION_ID)),
            discoveredShelves: List<Shelf> = [],
            randomBooks: List<DiscoveryPick> = [],
        ): TestFixture {
            val fixture = TestFixture()
            fixture.authStateFlow.value = authState

            every { fixture.authSession.authState } returns fixture.authStateFlow
            every { fixture.activeSessionRepository.observeActiveSessions(any()) } returns fixture.activeSessionsFlow
            every { fixture.bookRepository.observeRecentlyAddedBooks(any()) } returns fixture.recentlyAddedFlow
            every { fixture.bookRepository.observeRandomUnstartedBooks(any()) } returns flowOf(randomBooks)
            everySuspend { fixture.shelfRepository.discoverShelves() } returns AppResult.Success(discoveredShelves)
            every { fixture.userProfileRepository.observeRosterUserIds() } returns fixture.rosterFlow
            every { fixture.userRepository.observeCurrentUser() } returns fixture.currentUser

            return fixture
        }

        fun TestScope.keepStateHot(flow: StateFlow<*>) {
            backgroundScope.launch { flow.collect { } }
        }

        beforeTest {
            Dispatchers.setMain(testDispatcher)
        }

        afterTest {
            Dispatchers.resetMain()
        }

        // ========== Currently Listening Tests ==========

        test("currentlyListeningState initial value is Loading before subscription") {
            runTest {
                // Given
                val fixture = createFixture()

                // When - viewModel created; `stateIn` initialValue is Loading.
                // Do NOT start collecting — the stateIn initialValue is what we assert.
                val viewModel = fixture.build()

                // Then
                viewModel.currentlyListeningState.value.shouldBeInstanceOf<CurrentlyListeningUiState.Loading>()
            }
        }

        test("currentlyListeningState becomes Ready when authenticated and flow emits") {
            runTest {
                // Given
                val fixture = createFixture()
                fixture.activeSessionsFlow.value = [createActiveSession(sessionId = "s-1")]

                // When
                val viewModel = fixture.build().also { keepStateHot(it.currentlyListeningState) }
                advanceUntilIdle()

                // Then
                val ready = viewModel.currentlyListeningState.value.shouldBeInstanceOf<CurrentlyListeningUiState.Ready>()
                ready.sessions.size shouldBe 1
                ready.sessions.first().sessionId shouldBe "s-1"
            }
        }

        test("currentlyListeningState carries the live flag and last-active timestamp to the UI model") {
            runTest {
                // Given — one person listening now, one shown on the book they last played.
                val fixture = createFixture()
                fixture.activeSessionsFlow.value =
                    [
                        createActiveSession(sessionId = "s-live", userId = "u-live", isLive = true, lastActiveAtMs = 7_000L),
                        createActiveSession(sessionId = "s-recent", userId = "u-recent", isLive = false, lastActiveAtMs = 3_000L),
                    ]

                // When
                val viewModel = fixture.build().also { keepStateHot(it.currentlyListeningState) }
                advanceUntilIdle()

                // Then — the section renders "Listening now" vs a relative time off these two fields,
                // so dropping either here collapses the two row kinds into one indistinguishable card.
                val ready = viewModel.currentlyListeningState.value.shouldBeInstanceOf<CurrentlyListeningUiState.Ready>()
                val live = ready.sessions.first { it.userId == "u-live" }
                val recent = ready.sessions.first { it.userId == "u-recent" }
                live.isLive shouldBe true
                live.lastActiveAt shouldBe 7_000L
                recent.isLive shouldBe false
                recent.lastActiveAt shouldBe 3_000L
            }
        }

        test("currentlyListeningState becomes Ready empty when unauthenticated") {
            runTest {
                // Given - unauthenticated auth state steers flatMapLatest to flowOf(emptyList())
                val fixture = createFixture(authState = AuthState.NeedsLogin())

                // When
                val viewModel = fixture.build().also { keepStateHot(it.currentlyListeningState) }
                advanceUntilIdle()

                // Then
                val ready = viewModel.currentlyListeningState.value.shouldBeInstanceOf<CurrentlyListeningUiState.Ready>()
                ready.isEmpty shouldBe true
            }
        }

        test("currentlyListeningState becomes Error when upstream throws") {
            runTest {
                // Given - observeActiveSessions throws on collection
                val fixture = createFixture()
                every { fixture.activeSessionRepository.observeActiveSessions(any()) } returns
                    flow { throw SimulatedFailure("boom") }

                // When
                val viewModel = fixture.build().also { keepStateHot(it.currentlyListeningState) }
                advanceUntilIdle()

                // Then
                val err = viewModel.currentlyListeningState.value.shouldBeInstanceOf<CurrentlyListeningUiState.Error>()
                err.error.shouldBeInstanceOf<UnexpectedClientError>()
            }
        }

        test("currentlyListeningState recovers from Error when refresh is called") {
            // ⛔ The regression: the fallback sat OUTSIDE any restartable run, so the Error it emitted
            // was the flow's last word — a refresh had nothing to restart, and "What others are
            // listening to" stayed failed until the screen was torn down.
            runTest {
                val fixture = createFixture()
                var collections = 0
                every { fixture.activeSessionRepository.observeActiveSessions(any()) } returns
                    flow {
                        collections++
                        if (collections == 1) throw SimulatedFailure("transient")
                        emit([createActiveSession(sessionId = "s-1")])
                    }
                val viewModel = fixture.build().also { keepStateHot(it.currentlyListeningState) }
                advanceUntilIdle()
                viewModel.currentlyListeningState.value.shouldBeInstanceOf<CurrentlyListeningUiState.Error>()

                viewModel.refresh()
                advanceUntilIdle()

                val ready = viewModel.currentlyListeningState.value.shouldBeInstanceOf<CurrentlyListeningUiState.Ready>()
                ready.sessions.first().sessionId shouldBe "s-1"
            }
        }

        test("Listening now splits live from recent and carries the snapshot time") {
            runTest {
                val fixture = createFixture()
                fixture.activeSessionsFlow.value =
                    [
                        createActiveSession(sessionId = "a", userId = "u2", isLive = true, observedAtMs = 9_000L),
                        createActiveSession(sessionId = "b", userId = "u3", isLive = false, observedAtMs = 9_000L),
                        createActiveSession(sessionId = "c", userId = "u4", isLive = false, observedAtMs = 9_000L),
                    ]
                val viewModel = fixture.build().also { keepStateHot(it.currentlyListeningState) }
                advanceUntilIdle()

                val ready = viewModel.currentlyListeningState.value.shouldBeInstanceOf<CurrentlyListeningUiState.Ready>()
                ready.liveCount shouldBe 1
                ready.recentCount shouldBe 2
                ready.observedAtMs shouldBe 9_000L
                ready.isStale shouldBe false
            }
        }

        test("Listening now is stale exactly while the server is unreachable") {
            runTest {
                val fixture = createFixture()
                fixture.activeSessionsFlow.value = [createActiveSession()]
                val viewModel = fixture.build().also { keepStateHot(it.currentlyListeningState) }
                advanceUntilIdle()

                fixture.reachability.value = Reachability.Unreachable
                advanceUntilIdle()
                viewModel.currentlyListeningState.value
                    .shouldBeInstanceOf<CurrentlyListeningUiState.Ready>()
                    .isStale shouldBe true

                fixture.reachability.value = Reachability.Unknown
                advanceUntilIdle()
                viewModel.currentlyListeningState.value
                    .shouldBeInstanceOf<CurrentlyListeningUiState.Ready>()
                    .isStale shouldBe false
            }
        }

        test("an empty roster has no snapshot time") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build().also { keepStateHot(it.currentlyListeningState) }
                advanceUntilIdle()

                viewModel.currentlyListeningState.value
                    .shouldBeInstanceOf<CurrentlyListeningUiState.Ready>()
                    .observedAtMs shouldBe null
            }
        }

        test("communitySize goes Unknown, then JustYou, then Others as the roster syncs") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build().also { keepStateHot(it.communitySize) }
                advanceUntilIdle()
                viewModel.communitySize.value shouldBe CommunitySize.Unknown

                fixture.rosterFlow.value = [USER_ID]
                advanceUntilIdle()
                viewModel.communitySize.value shouldBe CommunitySize.JustYou

                fixture.rosterFlow.value = [USER_ID, OTHER_USER_ID]
                advanceUntilIdle()
                viewModel.communitySize.value shouldBe CommunitySize.Others
            }
        }

        test("your own row alone, before the roster has been pulled, is not 'just you'") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build().also { keepStateHot(it.communitySize) }
                fixture.rosterFlow.value = null
                advanceUntilIdle()
                viewModel.communitySize.value shouldBe CommunitySize.Unknown

                fixture.rosterFlow.value = [USER_ID]
                advanceUntilIdle()
                viewModel.communitySize.value shouldBe CommunitySize.JustYou
            }
        }

        test("the viewer carries your id and name, and only an admin may invite") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build().also { keepStateHot(it.viewer) }
                advanceUntilIdle()
                viewModel.viewer.value shouldBe null

                fixture.currentUser.value = user(id = USER_ID, name = "Simon", isAdmin = false)
                advanceUntilIdle()
                viewModel.viewer.value shouldBe DiscoverViewer(userId = USER_ID, displayName = "Simon", canInvite = false)

                fixture.currentUser.value = user(id = USER_ID, name = "Simon", isAdmin = true)
                advanceUntilIdle()
                viewModel.viewer.value?.canInvite shouldBe true
            }
        }

        test("communitySize stays Unknown while signed out") {
            runTest {
                val fixture = createFixture(authState = AuthState.Initializing)
                fixture.rosterFlow.value = [USER_ID, OTHER_USER_ID]
                val viewModel = fixture.build().also { keepStateHot(it.communitySize) }
                advanceUntilIdle()

                viewModel.communitySize.value shouldBe CommunitySize.Unknown
            }
        }

        // ========== Recently Added Tests ==========

        test("recentlyAddedState becomes Ready when flow emits") {
            runTest {
                // Given
                val fixture = createFixture()
                fixture.recentlyAddedFlow.value = [createDiscoveryBook(id = "new-1", title = "New")]

                // When
                val viewModel = fixture.build().also { keepStateHot(it.recentlyAddedState) }
                advanceUntilIdle()

                // Then
                val ready = viewModel.recentlyAddedState.value.shouldBeInstanceOf<RecentlyAddedUiState.Ready>()
                ready.books.size shouldBe 1
                ready.books.first().id shouldBe "new-1"
            }
        }

        test("recentlyAddedState carries coverHash into RecentlyAddedUiBook") {
            runTest {
                // Given - a recently-added book with a non-null coverHash
                val fixture = createFixture()
                fixture.recentlyAddedFlow.value =
                    [createDiscoveryBook(id = "new-1", title = "New", coverHash = "abc123")]

                // When
                val viewModel = fixture.build().also { keepStateHot(it.recentlyAddedState) }
                advanceUntilIdle()

                // Then - coverHash survives the DiscoveryBook → RecentlyAddedUiBook mapping
                val ready = viewModel.recentlyAddedState.value.shouldBeInstanceOf<RecentlyAddedUiState.Ready>()
                ready.books.first().coverHash shouldBe "abc123"
            }
        }

        test("recentlyAddedState becomes Error when upstream throws") {
            runTest {
                // Given
                val fixture = createFixture()
                every { fixture.bookRepository.observeRecentlyAddedBooks(any()) } returns
                    flow { throw SimulatedFailure("boom") }

                // When
                val viewModel = fixture.build().also { keepStateHot(it.recentlyAddedState) }
                advanceUntilIdle()

                // Then
                val err = viewModel.recentlyAddedState.value.shouldBeInstanceOf<RecentlyAddedUiState.Error>()
                err.error.shouldBeInstanceOf<UnexpectedClientError>()
            }
        }

        test("recentlyAddedState recovers from Error when refresh is called") {
            // ⛔ Same regression as currently-listening: the Error ended the flow, so no refresh
            // could ever bring "Recently added" back.
            runTest {
                val fixture = createFixture()
                var collections = 0
                every { fixture.bookRepository.observeRecentlyAddedBooks(any()) } returns
                    flow {
                        collections++
                        if (collections == 1) throw SimulatedFailure("transient")
                        emit([createDiscoveryBook(id = "new-1")])
                    }
                val viewModel = fixture.build().also { keepStateHot(it.recentlyAddedState) }
                advanceUntilIdle()
                viewModel.recentlyAddedState.value.shouldBeInstanceOf<RecentlyAddedUiState.Error>()

                viewModel.refresh()
                advanceUntilIdle()

                val ready = viewModel.recentlyAddedState.value.shouldBeInstanceOf<RecentlyAddedUiState.Ready>()
                ready.books.first().id shouldBe "new-1"
            }
        }

        test("offline with nothing cached, Listening now says it needs a connection, never a lasting skeleton") {
            runTest {
                val fixture = createFixture()
                every { fixture.activeSessionRepository.observeActiveSessions(any()) } returns
                    flow { throw TypedAppErrorException(TransportError.NetworkUnavailable()) }
                val viewModel = fixture.build().also { keepStateHot(it.currentlyListeningState) }
                advanceUntilIdle()

                viewModel.currentlyListeningState.value
                    .shouldBeInstanceOf<CurrentlyListeningUiState.Error>()
                    .needsConnection shouldBe true
            }
        }

        test("a Listening now that failed comes back on its own once the connection returns") {
            runTest {
                val fixture = createFixture()
                var subscriptions = 0
                every { fixture.activeSessionRepository.observeActiveSessions(any()) } returns
                    flow {
                        subscriptions++
                        if (subscriptions == 1) {
                            throw TypedAppErrorException(TransportError.NetworkUnavailable())
                        }
                        emit([createActiveSession(sessionId = "back")])
                    }
                val viewModel = fixture.build().also { keepStateHot(it.currentlyListeningState) }
                advanceUntilIdle()
                viewModel.currentlyListeningState.value.shouldBeInstanceOf<CurrentlyListeningUiState.Error>()

                fixture.regained.emit(Unit)
                advanceUntilIdle()

                viewModel.currentlyListeningState.value
                    .shouldBeInstanceOf<CurrentlyListeningUiState.Ready>()
                    .sessions
                    .single()
                    .sessionId shouldBe "back"
            }
        }

        test("an empty library that stays empty settles on its empty line and never draws again") {
            runTest {
                val fixture = createFixture(randomBooks = [])
                fixture.recentlyAddedFlow.value = []
                val viewModel = fixture.build().also { keepStateHot(it.discoverBooksState) }
                advanceTimeBy(60_000)
                advanceUntilIdle()

                viewModel.discoverBooksState.value shouldBe DiscoverBooksUiState.Ready([])
                verify(VerifyMode.exactly(1)) { fixture.bookRepository.observeRandomUnstartedBooks(any()) }
            }
        }

        test("retrying Listening now restarts only Listening now") {
            runTest {
                val fixture = createFixture()
                var subscriptions = 0
                every { fixture.activeSessionRepository.observeActiveSessions(any()) } returns
                    flow {
                        subscriptions++
                        if (subscriptions == 1) throw SimulatedFailure("transient") else emit([])
                    }
                val viewModel = fixture.build()
                keepStateHot(viewModel.currentlyListeningState)
                keepStateHot(viewModel.discoverBooksState)
                advanceUntilIdle()
                viewModel.currentlyListeningState.value.shouldBeInstanceOf<CurrentlyListeningUiState.Error>()

                viewModel.retryListeningNow()
                advanceUntilIdle()

                viewModel.currentlyListeningState.value.shouldBeInstanceOf<CurrentlyListeningUiState.Ready>()
                verify(VerifyMode.exactly(1)) { fixture.bookRepository.observeRandomUnstartedBooks(any()) }
                verifySuspend(VerifyMode.exactly(1)) { fixture.shelfRepository.discoverShelves() }
            }
        }

        test("retrying Recently added restarts only a failed subscription") {
            runTest {
                val fixture = createFixture(randomBooks = [createDiscoveryPick()])
                var collections = 0
                every { fixture.bookRepository.observeRecentlyAddedBooks(any()) } returns
                    flow {
                        collections++
                        if (collections == 1) throw SimulatedFailure("transient")
                        emit([createDiscoveryBook(id = "new-1")])
                    }
                val viewModel = fixture.build()
                keepStateHot(viewModel.recentlyAddedState)
                keepStateHot(viewModel.discoverBooksState)
                advanceUntilIdle()
                viewModel.recentlyAddedState.value.shouldBeInstanceOf<RecentlyAddedUiState.Error>()

                viewModel.retryRecentlyAdded()
                advanceUntilIdle()

                viewModel.recentlyAddedState.value
                    .shouldBeInstanceOf<RecentlyAddedUiState.Ready>()
                    .books
                    .first()
                    .id shouldBe "new-1"
                verify(VerifyMode.exactly(1)) { fixture.bookRepository.observeRandomUnstartedBooks(any()) }
            }
        }

        test("retrying Shelves by others refetches shelves and leaves the picks alone") {
            runTest {
                val fixture = createFixture()
                everySuspend { fixture.shelfRepository.discoverShelves() } returns
                    AppResult.Failure(TransportError.NetworkUnavailable())
                val viewModel = fixture.build().also { keepStateHot(it.discoverBooksState) }
                advanceUntilIdle()
                val failed = viewModel.discoverShelvesState.value.shouldBeInstanceOf<DiscoverShelvesUiState.Error>()
                failed.needsConnection shouldBe true

                everySuspend { fixture.shelfRepository.discoverShelves() } returns AppResult.Success([])
                viewModel.retryShelvesByOthers()
                advanceUntilIdle()

                viewModel.discoverShelvesState.value shouldBe DiscoverShelvesUiState.Ready([])
                verify(VerifyMode.exactly(1)) { fixture.bookRepository.observeRandomUnstartedBooks(any()) }
            }
        }

        test("Shelves by others that failed come back on their own once the connection returns") {
            // ⛔ Shelves are an on-demand read, not a Room mirror, so nothing re-fetched them on reconnect:
            // every other section recovered by itself and Shelves waited for a Try again. Reachability stays
            // Reachable throughout: a reconnect inside the health debounce never flips it, and waiting for a flip
            // left Shelves failed on web until a page refresh.
            runTest {
                val fixture = createFixture()
                everySuspend { fixture.shelfRepository.discoverShelves() } returns
                    AppResult.Failure(TransportError.NetworkUnavailable())
                val viewModel = fixture.build()
                advanceUntilIdle()
                viewModel.discoverShelvesState.value.shouldBeInstanceOf<DiscoverShelvesUiState.Error>()

                everySuspend { fixture.shelfRepository.discoverShelves() } returns
                    AppResult.Success([createShelf()])
                fixture.regained.emit(Unit)
                advanceUntilIdle()

                viewModel.discoverShelvesState.value.shouldBeInstanceOf<DiscoverShelvesUiState.Ready>()
            }
        }

        test("a reconnect leaves healthy shelves alone") {
            runTest {
                val fixture = createFixture(discoveredShelves = [createShelf()])
                fixture.build()
                advanceUntilIdle()
                fixture.regained.emit(Unit)
                advanceUntilIdle()

                verifySuspend(VerifyMode.exactly(1)) { fixture.shelfRepository.discoverShelves() }
            }
        }

        test("refreshNow does not return while the shelves fetch is in flight, and returns when it lands") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()
                advanceUntilIdle()
                val gate = CompletableDeferred<Unit>()
                everySuspend { fixture.shelfRepository.discoverShelves() } calls {
                    gate.await()
                    AppResult.Success([])
                }

                val pull = launch { viewModel.refreshNow() }
                advanceUntilIdle()
                pull.isCompleted shouldBe false

                gate.complete(Unit)
                advanceUntilIdle()
                pull.isCompleted shouldBe true
                viewModel.discoverShelvesState.value shouldBe DiscoverShelvesUiState.Ready([])
            }
        }

        test("refreshNow returns after a failed shelves fetch, without throwing") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()
                advanceUntilIdle()
                everySuspend { fixture.shelfRepository.discoverShelves() } returns
                    AppResult.Failure(TransportError.Timeout())

                val pull = launch { viewModel.refreshNow() }
                advanceUntilIdle()

                pull.isCompleted shouldBe true
                pull.isCancelled shouldBe false
                viewModel.discoverShelvesState.value.shouldBeInstanceOf<DiscoverShelvesUiState.Error>()
            }
        }

        test("a non-connectivity failure does not claim to need a connection") {
            DiscoverShelvesUiState.Error(UnexpectedClientError()).needsConnection shouldBe false
            DiscoverShelvesUiState.Error(TransportError.Timeout()).needsConnection shouldBe true
            DiscoverShelvesUiState.Error(TransportError.NetworkUnavailable()).needsConnection shouldBe true
        }

        test("refresh leaves a healthy recently-added subscription alone") {
            // Only a failed section restarts: a live Room observation already says everything a
            // re-subscription would.
            runTest {
                val fixture = createFixture()
                var collections = 0
                every { fixture.bookRepository.observeRecentlyAddedBooks(any()) } returns
                    flow {
                        collections++
                        emit([createDiscoveryBook(id = "new-1")])
                    }
                val viewModel = fixture.build().also { keepStateHot(it.recentlyAddedState) }
                advanceUntilIdle()

                viewModel.refresh()
                advanceUntilIdle()

                collections shouldBe 1
            }
        }

        // ========== Discover Shelves Tests ==========

        test("discoverShelvesState becomes Ready grouped by owner") {
            runTest {
                // Given - two shelves from the same owner, one from another owner
                val fixture =
                    createFixture(
                        discoveredShelves =
                            [
                                createShelf(id = "s1", ownerId = "alice", ownerDisplayName = "Alice"),
                                createShelf(id = "s2", ownerId = "alice", ownerDisplayName = "Alice"),
                                createShelf(id = "s3", ownerId = "bob", ownerDisplayName = "Bob"),
                            ],
                    )

                // When
                val viewModel = fixture.build().also { keepStateHot(it.discoverShelvesState) }
                advanceUntilIdle()

                // Then
                val ready = viewModel.discoverShelvesState.value.shouldBeInstanceOf<DiscoverShelvesUiState.Ready>()
                ready.users.size shouldBe 2
                ready.totalShelfCount shouldBe 3
                val alice = ready.users.single { it.user.id == "alice" }
                alice.shelves.size shouldBe 2
            }
        }

        test("discoverShelvesState becomes Error when the discover RPC fails") {
            runTest {
                // Given - the discover RPC returns a failure
                val fixture = createFixture()
                everySuspend { fixture.shelfRepository.discoverShelves() } returns
                    AppResult.Failure(
                        com.calypsan.listenup.api.error
                            .ValidationError(message = "boom"),
                    )

                // When
                val viewModel = fixture.build().also { keepStateHot(it.discoverShelvesState) }
                advanceUntilIdle()

                // Then
                val err = viewModel.discoverShelvesState.value.shouldBeInstanceOf<DiscoverShelvesUiState.Error>()
                err.error.shouldBeInstanceOf<com.calypsan.listenup.api.error.ValidationError>()
            }
        }

        test("connectivity failure on discover shelves does NOT emit to the global errorBus") {
            runTest {
                // Given - offline: the discover RPC fails with a connectivity error
                val fixture = createFixture()
                everySuspend { fixture.shelfRepository.discoverShelves() } returns
                    AppResult.Failure(TransportError.NetworkUnavailable())

                // Subscribe to the bus BEFORE init runs (SharedFlow has no replay)
                val emitted = mutableListOf<AppError>()
                backgroundScope.launch { fixture.errorBus.errors.collect { emitted += it } }
                advanceUntilIdle()

                // When - init triggers loadDiscoverShelves
                val viewModel = fixture.build().also { keepStateHot(it.discoverShelvesState) }
                advanceUntilIdle()

                // Then - no global snackbar flash; the section degrades to its local Error state
                emitted shouldBe []
                viewModel.discoverShelvesState.value.shouldBeInstanceOf<DiscoverShelvesUiState.Error>()
            }
        }

        test("timeout failure on discover shelves does NOT emit to the global errorBus") {
            runTest {
                // Given - a connection timeout (the second connectivity subtype)
                val fixture = createFixture()
                everySuspend { fixture.shelfRepository.discoverShelves() } returns
                    AppResult.Failure(TransportError.Timeout())

                val emitted = mutableListOf<AppError>()
                backgroundScope.launch { fixture.errorBus.errors.collect { emitted += it } }
                advanceUntilIdle()

                // When
                fixture.build().also { keepStateHot(it.discoverShelvesState) }
                advanceUntilIdle()

                // Then - timeouts are suppressed from the global snackbar too
                emitted shouldBe []
            }
        }

        test("non-connectivity failure on discover shelves still emits to the global errorBus") {
            runTest {
                // Given - a genuine server error (not connectivity)
                val fixture = createFixture()
                val serverError = TransportError.Server5xx(statusCode = 500)
                everySuspend { fixture.shelfRepository.discoverShelves() } returns
                    AppResult.Failure(serverError)

                val emitted = mutableListOf<AppError>()
                backgroundScope.launch { fixture.errorBus.errors.collect { emitted += it } }
                advanceUntilIdle()

                // When
                fixture.build().also { keepStateHot(it.discoverShelvesState) }
                advanceUntilIdle()

                // Then - real errors still surface globally
                emitted shouldBe [serverError]
            }
        }

        test("a discovered shelf carries its locally resolved covers to the UI") {
            runTest {
                val cover = ShelfCover(bookId = "b1", coverPath = "/c/b1.jpg", coverHash = "h1")
                val fixture = createFixture(discoveredShelves = [createShelf(covers = [cover])])
                val viewModel = fixture.build().also { keepStateHot(it.discoverShelvesState) }
                advanceUntilIdle()

                val ready = viewModel.discoverShelvesState.value.shouldBeInstanceOf<DiscoverShelvesUiState.Ready>()
                ready.users
                    .single()
                    .shelves
                    .single()
                    .covers shouldBe [cover]
            }
        }

        // ========== Discover Books Tests ==========

        test("discoverBooksState becomes Ready with random books on initial load") {
            runTest {
                // Given
                val fixture = createFixture(randomBooks = [createDiscoveryPick(id = "r-1")])

                // When
                val viewModel = fixture.build().also { keepStateHot(it.discoverBooksState) }
                advanceUntilIdle()

                // Then
                val ready = viewModel.discoverBooksState.value.shouldBeInstanceOf<DiscoverBooksUiState.Ready>()
                ready.books.size shouldBe 1
                ready.books.first().id shouldBe "r-1"
            }
        }

        test("a pick that is started or finished leaves, and the others stay where they are") {
            runTest {
                val picks = ["a", "b", "c"].map { createDiscoveryPick(id = it) }
                val fixture = createFixture(randomBooks = picks)
                val viewModel = fixture.build().also { keepStateHot(it.discoverBooksState) }

                fun shown() =
                    viewModel.discoverBooksState.value
                        .shouldBeInstanceOf<DiscoverBooksUiState.Ready>()
                        .books
                        .map { it.id }
                advanceUntilIdle()
                shown() shouldBe ["a", "b", "c"]

                fixture.positions.setPosition(positionFor("a", positionMs = 0))
                fixture.positions.setPosition(positionFor("b", positionMs = 90_000))
                advanceUntilIdle()
                shown() shouldBe ["a", "c"]

                // Marked as finished without a minute heard, its place is still the beginning.
                fixture.positions.setPosition(positionFor("a", positionMs = 0, isFinished = true))
                advanceUntilIdle()
                shown() shouldBe ["c"]
                verify(VerifyMode.exactly(1)) { fixture.bookRepository.observeRandomUnstartedBooks(any()) }

                every { fixture.bookRepository.observeRandomUnstartedBooks(any()) } returns
                    flowOf([createDiscoveryPick(id = "d")])
                fixture.positions.setPosition(positionFor("c", positionMs = 90_000))
                advanceUntilIdle()
                shown() shouldBe ["d"]
            }
        }

        context("once none of the picks is left") {
            class Redraw(
                val fixture: TestFixture,
                val viewModel: DiscoverViewModel,
            ) {
                val state get() = viewModel.discoverBooksState.value
                val shown get() = state.shouldBeInstanceOf<DiscoverBooksUiState.Ready>().books.map { it.id }

                fun nextDraw(vararg ids: String) =
                    every { fixture.bookRepository.observeRandomUnstartedBooks(any()) } returns
                        flowOf(ids.map { createDiscoveryPick(id = it) })

                fun heard(
                    id: String,
                    positionMs: Long,
                ) = fixture.positions.setPosition(positionFor(id, positionMs = positionMs))

                /** Counts the draws since it was last asked. */
                fun drawn(times: Int) {
                    verify(VerifyMode.exactly(times)) { val _ = fixture.bookRepository.observeRandomUnstartedBooks(any()) }
                }
            }

            suspend fun TestScope.redraws(block: suspend Redraw.() -> Unit) {
                val fixture = createFixture(randomBooks = [createDiscoveryPick(id = "a")])
                fixture.recentlyAddedFlow.value = [createDiscoveryBook(id = "a")]
                val redraw = Redraw(fixture, fixture.build().also { keepStateHot(it.discoverBooksState) })
                advanceUntilIdle()
                redraw.block()
            }

            test("it is the new ones that leave as they are started, and the old ones never come back") {
                runTest {
                    redraws {
                        nextDraw("d", "e")
                        heard("a", positionMs = 90_000)
                        advanceUntilIdle()
                        shown shouldBe ["d", "e"]

                        heard("d", positionMs = 90_000)
                        advanceUntilIdle()
                        shown shouldBe ["e"]

                        heard("a", positionMs = 0)
                        advanceUntilIdle()
                        shown shouldBe ["e"]

                        nextDraw("f")
                        heard("e", positionMs = 90_000)
                        advanceUntilIdle()
                        shown shouldBe ["f"]
                        drawn(times = 3)
                    }
                }
            }

            test("a draw that brings nothing, or the same ones, isn't made again at once") {
                runTest {
                    redraws {
                        heard("a", positionMs = 90_000)
                        advanceUntilIdle()
                        drawn(times = 2)

                        nextDraw()
                        heard("b", positionMs = 90_000)
                        advanceUntilIdle()
                        state shouldBe DiscoverBooksUiState.AllStarted
                        drawn(times = 1)
                    }
                }
            }
        }

        test("discoverBooksState reloads when refresh is called") {
            runTest {
                // Given
                val fixture = createFixture(randomBooks = [createDiscoveryPick(id = "r-1")])
                val viewModel = fixture.build().also { keepStateHot(it.discoverBooksState) }
                advanceUntilIdle()

                // When
                viewModel.refresh()
                advanceUntilIdle()

                // Then - random books query invoked twice: initial subscription + refresh trigger bump.
                // Mokkery's default VerifyMode is `exactly(1)`, so assert `atLeast(2)` explicitly.
                verifySuspend(
                    dev.mokkery.verify.VerifyMode
                        .atLeast(2),
                ) {
                    fixture.bookRepository.observeRandomUnstartedBooks(any())
                }
            }
        }

        test("discoverBooksState recovers from Error when refresh is called") {
            // ⛔ The regression: the fallback used to sit OUTSIDE the refresh trigger's flatMapLatest,
            // so the Error it emitted was the flow's last word — every later refresh bumped a trigger
            // nothing was collecting any more, and the section stayed on Error for good.
            runTest {
                val fixture = createFixture(randomBooks = [createDiscoveryPick(id = "r-1")])
                var collections = 0
                every { fixture.bookRepository.observeRandomUnstartedBooks(any()) } returns
                    flow {
                        collections++
                        if (collections == 1) throw SimulatedFailure("transient")
                        emit([createDiscoveryPick(id = "r-1")])
                    }
                val viewModel = fixture.build().also { keepStateHot(it.discoverBooksState) }
                advanceUntilIdle()
                viewModel.discoverBooksState.value
                    .shouldBeInstanceOf<DiscoverBooksUiState.Error>()
                    .error
                    .shouldBeInstanceOf<UnexpectedClientError>()

                viewModel.refresh()
                advanceUntilIdle()

                val ready = viewModel.discoverBooksState.value.shouldBeInstanceOf<DiscoverBooksUiState.Ready>()
                ready.books.first().id shouldBe "r-1"
            }
        }

        test("an empty draw over a library that has books is AllStarted") {
            runTest {
                val fixture = createFixture(randomBooks = [])
                fixture.recentlyAddedFlow.value = [createDiscoveryBook()]
                val viewModel = fixture.build().also { keepStateHot(it.discoverBooksState) }
                advanceUntilIdle()
                viewModel.discoverBooksState.value shouldBe DiscoverBooksUiState.AllStarted
            }
        }

        test("a draw taken before the library arrived draws again once it has books") {
            // ⛔ The draw is a one-shot snapshot (RANDOM() must not reshuffle on every write). Taken while
            // the library was still syncing in, it found nothing and said "Nothing new just yet." for the
            // rest of the visit, beside a full Recently added.
            runTest {
                val fixture = createFixture()
                every { fixture.bookRepository.observeRandomUnstartedBooks(any()) } sequentiallyReturns
                    [flowOf([]), flowOf([createDiscoveryPick(id = "arrived")])]
                fixture.recentlyAddedFlow.value = []
                val viewModel = fixture.build().also { keepStateHot(it.discoverBooksState) }
                advanceUntilIdle()
                viewModel.discoverBooksState.value shouldBe DiscoverBooksUiState.Ready([])

                fixture.recentlyAddedFlow.value = [createDiscoveryBook(id = "arrived")]
                advanceUntilIdle()

                viewModel.discoverBooksState.value
                    .shouldBeInstanceOf<DiscoverBooksUiState.Ready>()
                    .books
                    .single()
                    .id shouldBe "arrived"
            }
        }

        test("an empty draw over an empty library is an empty Ready, never 'you started everything'") {
            runTest {
                val fixture = createFixture(randomBooks = [])
                fixture.recentlyAddedFlow.value = []
                val viewModel = fixture.build().also { keepStateHot(it.discoverBooksState) }
                advanceUntilIdle()
                viewModel.discoverBooksState.value shouldBe DiscoverBooksUiState.Ready([])
            }
        }

        test("discoverBooksState carries each pick's series line and length") {
            runTest {
                val fixture =
                    createFixture(
                        randomBooks =
                            [
                                createDiscoveryPick(id = "p1", seriesName = "Mistborn", sequenceLabel = "1", durationMs = 90_000L),
                            ],
                    )
                val viewModel = fixture.build().also { keepStateHot(it.discoverBooksState) }
                advanceUntilIdle()

                val book =
                    viewModel.discoverBooksState.value
                        .shouldBeInstanceOf<DiscoverBooksUiState.Ready>()
                        .books
                        .single()
                book.seriesName shouldBe "Mistborn"
                book.sequenceLabel shouldBe "1"
                book.durationMs shouldBe 90_000L
            }
        }

        test("shuffle redraws picks and does not refetch shelves") {
            runTest {
                val fixture = createFixture(randomBooks = [createDiscoveryPick(id = "r-1")])
                val viewModel = fixture.build().also { keepStateHot(it.discoverBooksState) }
                advanceUntilIdle()

                viewModel.shuffle()
                advanceUntilIdle()

                verifySuspend(
                    dev.mokkery.verify.VerifyMode
                        .atLeast(2),
                ) {
                    fixture.bookRepository.observeRandomUnstartedBooks(any())
                }
                // Once, on init: Shuffle is about the books, and a shelf fetch is a network call.
                verifySuspend(
                    dev.mokkery.verify.VerifyMode
                        .exactly(1),
                ) { fixture.shelfRepository.discoverShelves() }
            }
        }

        test("a redraw goes straight from one set of picks to the next, never back through Loading") {
            runTest {
                val fixture = createFixture(randomBooks = [createDiscoveryPick(id = "r-1")])
                val viewModel = fixture.build()
                val seen = mutableListOf<DiscoverBooksUiState>()
                backgroundScope.launch { viewModel.discoverBooksState.collect { seen += it } }
                advanceUntilIdle()
                seen.clear()

                viewModel.shuffle()
                advanceUntilIdle()

                seen.none { it is DiscoverBooksUiState.Loading } shouldBe true
            }
        }

        // ========== Discover RPC Load Tests ==========

        test("discover shelves are loaded on init when authenticated") {
            runTest {
                // Given
                val fixture = createFixture()

                // When - init runs
                fixture.build()
                advanceUntilIdle()

                // Then
                verifySuspend { fixture.shelfRepository.discoverShelves() }
            }
        }

        test("discover shelves are not loaded when unauthenticated") {
            runTest {
                // Given - unauthenticated
                val fixture = createFixture(authState = AuthState.NeedsLogin())

                // When
                fixture.build()
                advanceUntilIdle()

                // Then
                verifySuspend(dev.mokkery.verify.VerifyMode.not) {
                    fixture.shelfRepository.discoverShelves()
                }
            }
        }

        test("discover shelves loaded without suspending on an eager Main dispatcher do not crash construction") {
            runTest {
                // Main.immediate runs init's launch synchronously; a shelves read that completes
                // without suspending writes the shelves state while the constructor is still running.
                Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
                val fixture = createFixture(discoveredShelves = [createShelf()])

                val viewModel = fixture.build()

                viewModel.discoverShelvesState.value.shouldBeInstanceOf<DiscoverShelvesUiState.Ready>()
            }
        }

        test("refresh re-fetches discover shelves") {
            runTest {
                // Given
                val fixture = createFixture()
                val viewModel = fixture.build()
                advanceUntilIdle()

                // When
                viewModel.refresh()
                advanceUntilIdle()

                // Then - once on init, once on refresh
                verifySuspend(
                    dev.mokkery.verify.VerifyMode
                        .atLeast(2),
                ) {
                    fixture.shelfRepository.discoverShelves()
                }
            }
        }
    })

private const val USER_ID = "user-1"
private const val SESSION_ID = "session-1"
private const val OTHER_USER_ID = "user-2"
