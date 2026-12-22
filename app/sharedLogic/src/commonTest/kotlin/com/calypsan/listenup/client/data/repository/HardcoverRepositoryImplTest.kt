package com.calypsan.listenup.client.data.repository

import app.cash.turbine.test
import com.calypsan.listenup.api.HardcoverService
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.hardcover.HardcoverBookCandidate
import com.calypsan.listenup.api.dto.hardcover.HardcoverBookMatch
import com.calypsan.listenup.api.dto.hardcover.HardcoverBrokenReason
import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import com.calypsan.listenup.api.dto.hardcover.HardcoverLinkFailure
import com.calypsan.listenup.api.dto.hardcover.HardcoverLinkPrompt
import com.calypsan.listenup.api.dto.hardcover.HardcoverMatchMethod
import com.calypsan.listenup.api.dto.hardcover.HardcoverShareMode
import com.calypsan.listenup.api.error.HardcoverError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.streaming.RpcEvent
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.RpcDispatch
import com.calypsan.listenup.client.data.remote.RpcPolicy
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ServerUrl
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val MAYA = AuthState.Authenticated(UserId("maya"), SessionId("s1"))
private val NOOR = AuthState.Authenticated(UserId("noor"), SessionId("s2"))
private val MAYA_CONNECTED = HardcoverConnection.Connected("maya", since = 1L)
private val NOOR_CONNECTED = HardcoverConnection.Connected("noor", since = 2L)
private val HOME = ServerUrl("http://home.example:8080")
private val WORK = ServerUrl("http://work.example:8080")

private fun TestScope.repositoryOver(
    channel: RpcChannel<HardcoverService>,
    authState: MutableStateFlow<AuthState> = MutableStateFlow(MAYA),
    activeUrl: MutableStateFlow<ServerUrl?> = MutableStateFlow(HOME),
    connectionRegained: Flow<Unit> = emptyFlow(),
    clock: Clock = Clock.System,
) = HardcoverRepositoryImpl(
    channel = channel,
    authState = authState,
    activeUrl = activeUrl,
    connectionRegained = connectionRegained,
    scope = backgroundScope,
    clock = clock,
)

private fun Flow<HardcoverConnection>.asEvents(): Flow<RpcEvent<HardcoverConnection>> = map { RpcEvent.Data(it) }

/**
 * [HardcoverRepositoryImpl] over the real [RpcChannel] fold, driven by an in-memory
 * [FakeHardcoverService]. The connection watch is infinite by contract — the settings screen
 * collects it for as long as it shows — so a server error or completion must resubscribe, and the
 * fresh subscription's current-value emit is what heals whatever was missed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HardcoverRepositoryImplTest :
    FunSpec({

        val prompt =
            HardcoverLinkPrompt(
                userCode = "ABCD-1234",
                verificationUri = "https://hardcover.app/link",
                verificationUriComplete = "https://hardcover.app/link?code=ABCD-1234",
                expiresAt = 1_700_000_000_000L,
            )

        test("observeConnection passes the server's Data events through, current value first") {
            runTest {
                val service =
                    FakeHardcoverService(
                        subscriptions =
                            [
                                flowOf(
                                    RpcEvent.Data(HardcoverConnection.NotConnected()),
                                    RpcEvent.Data(HardcoverConnection.Linking(prompt)),
                                    RpcEvent.Data(HardcoverConnection.Connected("reader", since = 42L)),
                                ),
                            ],
                    )
                val repository = repositoryOver(RpcChannel.forTest(service))

                repository.observeConnection().test {
                    awaitItem() shouldBe HardcoverConnection.NotConnected()
                    awaitItem() shouldBe HardcoverConnection.Linking(prompt)
                    awaitItem() shouldBe HardcoverConnection.Connected("reader", since = 42L)
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("an Error then Complete resubscribes, and the new subscription's current value arrives") {
            runTest {
                val service =
                    FakeHardcoverService(
                        subscriptions =
                            [
                                flowOf(
                                    RpcEvent.Data(HardcoverConnection.NotConnected()),
                                    RpcEvent.Error(TransportError.NetworkUnavailable()),
                                    RpcEvent.Complete,
                                ),
                                flowOf(RpcEvent.Data(HardcoverConnection.Broken(HardcoverBrokenReason.REVOKED))),
                            ],
                    )
                val repository = repositoryOver(RpcChannel.forTest(service))

                // Virtual time skips the backoff delay; a stream that died instead would time out.
                repository.observeConnection().test {
                    awaitItem() shouldBe HardcoverConnection.NotConnected()
                    awaitItem() shouldBe HardcoverConnection.Broken(HardcoverBrokenReason.REVOKED)
                    cancelAndIgnoreRemainingEvents()
                }
                service.subscribeCount shouldBe 2
            }
        }

        test("a plain completion also resubscribes — the flow never ends on its own") {
            runTest {
                val service =
                    FakeHardcoverService(
                        subscriptions =
                            [
                                flowOf(RpcEvent.Data(HardcoverConnection.NotConnected(HardcoverLinkFailure.EXPIRED))),
                                flowOf(RpcEvent.Data(HardcoverConnection.NotOffered)),
                            ],
                    )
                val repository = repositoryOver(RpcChannel.forTest(service))

                repository.observeConnection().test {
                    awaitItem() shouldBe HardcoverConnection.NotConnected(HardcoverLinkFailure.EXPIRED)
                    awaitItem() shouldBe HardcoverConnection.NotOffered
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("everyone watching shares one watch, and a later one gets the current value at once") {
            runTest {
                val watch = MutableStateFlow<HardcoverConnection>(HardcoverConnection.NotConnected())
                val service = FakeHardcoverService(subscriptions = [watch.asEvents()])
                val repository = repositoryOver(RpcChannel.forTest(service))

                repository.observeConnection().test {
                    awaitItem() shouldBe HardcoverConnection.NotConnected()
                    watch.value = MAYA_CONNECTED
                    awaitItem() shouldBe MAYA_CONNECTED

                    repository.observeConnection().test {
                        awaitItem() shouldBe MAYA_CONNECTED
                        watch.value = HardcoverConnection.NotOffered
                        awaitItem() shouldBe HardcoverConnection.NotOffered
                    }
                    awaitItem() shouldBe HardcoverConnection.NotOffered
                }
                service.subscribeCount shouldBe 1
            }
        }

        test("the watch stops with the last one watching, and the next one waits for a fresh answer") {
            runTest {
                val first = MutableStateFlow<HardcoverConnection>(HardcoverConnection.NotConnected())
                val second = MutableSharedFlow<HardcoverConnection>()
                val service = FakeHardcoverService(subscriptions = [first.asEvents(), second.asEvents()])
                val repository = repositoryOver(RpcChannel.forTest(service))

                repository.observeConnection().test { awaitItem() shouldBe HardcoverConnection.NotConnected() }
                runCurrent()
                first.subscriptionCount.value shouldBe 0

                repository.observeConnection().test {
                    runCurrent()
                    expectNoEvents()
                    second.emit(HardcoverConnection.NotOffered)
                    awaitItem() shouldBe HardcoverConnection.NotOffered
                }
                service.subscribeCount shouldBe 2
            }
        }

        test("signing out ends the watch, and nobody is shown the account that left") {
            runTest {
                val authState = MutableStateFlow<AuthState>(MAYA)
                val watch = MutableStateFlow<HardcoverConnection>(MAYA_CONNECTED)
                val service = FakeHardcoverService(subscriptions = [watch.asEvents()])
                val repository = repositoryOver(RpcChannel.forTest(service), authState = authState)

                repository.observeConnection().test {
                    awaitItem() shouldBe MAYA_CONNECTED
                    authState.value = AuthState.NeedsLogin()

                    repository.observeConnection().test {
                        runCurrent()
                        expectNoEvents()
                    }
                    watch.subscriptionCount.value shouldBe 0
                    expectNoEvents()
                }
                service.subscribeCount shouldBe 1
            }
        }

        context("the connection from before is never shown again once") {
            mapOf<String, (MutableStateFlow<AuthState>, MutableStateFlow<ServerUrl?>) -> Unit>(
                "another account signs in" to { authState, _ -> authState.value = NOOR },
                "the server changes" to { _, activeUrl -> activeUrl.value = WORK },
            ).forEach { [change, apply] ->
                test(change) {
                    runTest {
                        val authState = MutableStateFlow<AuthState>(MAYA)
                        val activeUrl = MutableStateFlow<ServerUrl?>(HOME)
                        val before = MutableStateFlow<HardcoverConnection>(MAYA_CONNECTED)
                        val after = MutableSharedFlow<HardcoverConnection>()
                        val service = FakeHardcoverService(subscriptions = [before.asEvents(), after.asEvents()])
                        val repository =
                            repositoryOver(
                                channel = RpcChannel.forTest(service),
                                authState = authState,
                                activeUrl = activeUrl,
                            )

                        repository.observeConnection().test {
                            awaitItem() shouldBe MAYA_CONNECTED
                            apply(authState, activeUrl)

                            // Joins before the watch has heard of the change, while it still holds the old value.
                            repository.observeConnection().test {
                                runCurrent()
                                expectNoEvents()
                                before.subscriptionCount.value shouldBe 0

                                after.emit(NOOR_CONNECTED)
                                awaitItem() shouldBe NOOR_CONNECTED
                            }
                            awaitItem() shouldBe NOOR_CONNECTED
                        }
                        service.subscribeCount shouldBe 2
                    }
                }
            }
        }

        context("while the watch waits to try again") {
            // Attempts fail at 0, 1, 3, 7, 15 and 31 s; the next one is due at 63 s.
            val longOutage = 33.seconds

            test("a screen that opens is answered at once, not when the wait runs out") {
                runTest {
                    val service = FakeHardcoverService()
                    val repository = repositoryOver(RpcChannel.forTest(service))
                    repository.observeConnection().test {
                        advanceTimeBy(longOutage)
                        service.subscribeCount shouldBe 6
                        service.answerWith(MutableStateFlow(MAYA_CONNECTED).asEvents())

                        repository.observeConnection().test {
                            runCurrent()
                            expectMostRecentItem() shouldBe MAYA_CONNECTED
                        }
                        expectMostRecentItem() shouldBe MAYA_CONNECTED
                    }
                    service.subscribeCount shouldBe 7
                }
            }

            test("a connection that comes back is tried at once") {
                runTest {
                    val regained = MutableSharedFlow<Unit>()
                    val service = FakeHardcoverService()
                    val repository = repositoryOver(RpcChannel.forTest(service), connectionRegained = regained)
                    repository.observeConnection().test {
                        advanceTimeBy(longOutage)
                        service.answerWith(MutableStateFlow(MAYA_CONNECTED).asEvents())
                        regained.emit(Unit)
                        runCurrent()
                        expectMostRecentItem() shouldBe MAYA_CONNECTED
                    }
                    service.subscribeCount shouldBe 7
                }
            }

            test("many screens opening together make one attempt, and a failed one starts the short waits over") {
                runTest {
                    val service = FakeHardcoverService()
                    val repository = repositoryOver(RpcChannel.forTest(service))
                    repository.observeConnection().test {
                        advanceTimeBy(longOutage)
                        repeat(20) { backgroundScope.launch { repository.observeConnection().collect() } }
                        runCurrent()
                        service.subscribeCount shouldBe 7

                        // Asked again and again, it still leaves a second between attempts.
                        repeat(9) {
                            backgroundScope.launch { repository.observeConnection().collect() }
                            advanceTimeBy(100.milliseconds)
                        }
                        service.subscribeCount shouldBe 7
                        advanceTimeBy(200.milliseconds)
                        service.subscribeCount shouldBe 8
                        expectNoEvents()
                    }
                }
            }
        }

        test("startLink passes a Success through") {
            runTest {
                val service = FakeHardcoverService(startLinkResult = AppResult.Success(prompt))
                val repository = repositoryOver(RpcChannel.forTest(service))

                repository.startLink() shouldBe AppResult.Success(prompt)
            }
        }

        test("startLink passes a business Failure through untouched") {
            runTest {
                val failure = AppResult.Failure(HardcoverError.AlreadyConnected())
                val service = FakeHardcoverService(startLinkResult = failure)
                val repository = repositoryOver(RpcChannel.forTest(service))

                repository.startLink() shouldBe failure
            }
        }

        test("disconnect passes a Success through") {
            runTest {
                val service = FakeHardcoverService(disconnectResult = AppResult.Success(Unit))
                val repository = repositoryOver(RpcChannel.forTest(service))

                repository.disconnect() shouldBe AppResult.Success(Unit)
                service.disconnectCount shouldBe 1
            }
        }

        test("disconnect passes a business Failure through untouched") {
            runTest {
                val failure = AppResult.Failure(HardcoverError.Unavailable())
                val service = FakeHardcoverService(disconnectResult = failure)
                val repository = repositoryOver(RpcChannel.forTest(service))

                repository.disconnect() shouldBe failure
            }
        }

        test("startLink is never re-fired on a lost response; disconnect may be") {
            runTest {
                val dispatch = IdempotenceRecordingDispatch<HardcoverService>(FakeHardcoverService())
                val repository = repositoryOver(RpcChannel(dispatch, RpcPolicy.Authed))

                // A re-fired startLink would replace the code the user is already typing in.
                repository.startLink()
                dispatch.lastIdempotent shouldBe false

                // Disconnect is idempotent server-side, so a blind retry is safe.
                repository.disconnect()
                dispatch.lastIdempotent shouldBe true
            }
        }

        test("the foreground nudge reaches the server and is a safe blind retry") {
            runTest {
                val service = FakeHardcoverService()
                val dispatch = IdempotenceRecordingDispatch<HardcoverService>(service)
                val repository = repositoryOver(RpcChannel(dispatch, RpcPolicy.Authed))

                repository.syncIfStale() shouldBe AppResult.Success(Unit)

                service.syncIfStaleCount shouldBe 1
                dispatch.lastIdempotent shouldBe true
            }
        }

        test("a link that lands announces the book; one that fails doesn't") {
            runTest {
                val service = FakeHardcoverService()
                val repository = repositoryOver(RpcChannel.forTest(service))
                repository.matchChanges.test {
                    repository.linkBook(BookId("b1"), 427_578L, 9_001L) shouldBe AppResult.Success(Unit)
                    awaitItem() shouldBe BookId("b1")
                    service.linkResult = AppResult.Failure(HardcoverError.Unavailable())
                    repository.linkBook(BookId("b2"), 1L, null)
                    repository.unlinkBook(BookId("b3")) shouldBe AppResult.Success(Unit)
                    awaitItem() shouldBe BookId("b3")
                }
                service.linked shouldBe
                    [Triple(BookId("b1"), 427_578L, 9_001L), Triple(BookId("b2"), 1L, null)]
            }
        }

        test("a link that lands is remembered with its time until the book is unlinked; a failed one isn't") {
            runTest {
                val service = FakeHardcoverService()
                val clock = MutableClock(Instant.fromEpochMilliseconds(1_000L))
                val repository = repositoryOver(RpcChannel.forTest(service), clock = clock)
                repository.linkedAt(BookId("b1")) shouldBe null
                repository.linkBook(BookId("b1"), 427_578L, 9_001L) shouldBe AppResult.Success(Unit)
                repository.linkedAt(BookId("b1")) shouldBe Instant.fromEpochMilliseconds(1_000L)
                clock.now = Instant.fromEpochMilliseconds(5_000L)
                service.linkResult = AppResult.Failure(HardcoverError.Unavailable())
                repository.linkBook(BookId("b1"), 1L, null)
                repository.linkedAt(BookId("b1")) shouldBe Instant.fromEpochMilliseconds(1_000L)
                repository.unlinkBook(BookId("b1")) shouldBe AppResult.Success(Unit)
                repository.linkedAt(BookId("b1")) shouldBe null
            }
        }

        test("restoring a match reaches the server with its method, announces the book, and is no fresh link") {
            runTest {
                val service = FakeHardcoverService()
                val dispatch = IdempotenceRecordingDispatch<HardcoverService>(service)
                val repository = repositoryOver(RpcChannel(dispatch, RpcPolicy.Authed))
                repository.linkBook(BookId("b1"), 1L, null)
                repository.matchChanges.test {
                    repository.restoreMatch(BookId("b1"), 427_578L, 9_001L, HardcoverMatchMethod.ASIN) shouldBe
                        AppResult.Success(Unit)
                    awaitItem() shouldBe BookId("b1")
                }
                service.restored shouldBe [BookId("b1") to HardcoverMatchMethod.ASIN]
                dispatch.lastIdempotent shouldBe true
                repository.linkedAt(BookId("b1")) shouldBe null
            }
        }

        test("the reads and Sync now reach the server and are safe blind retries") {
            runTest {
                val service =
                    FakeHardcoverService().apply {
                        booksNeedingMatchResult = AppResult.Success([BookId("b1")])
                        bookMatchResult = AppResult.Success(HardcoverBookMatch.NeedsMatch)
                    }
                val dispatch = IdempotenceRecordingDispatch<HardcoverService>(service)
                val repository = repositoryOver(RpcChannel(dispatch, RpcPolicy.Authed))

                repository.booksNeedingMatch() shouldBe AppResult.Success([BookId("b1")])
                dispatch.lastIdempotent shouldBe true
                repository.bookMatch(BookId("b1")) shouldBe AppResult.Success(HardcoverBookMatch.NeedsMatch)
                dispatch.lastIdempotent shouldBe true
                repository.searchCatalog("hail mary") shouldBe AppResult.Success([])
                dispatch.lastIdempotent shouldBe true
                repository.syncNow() shouldBe AppResult.Success(Unit)
                dispatch.lastIdempotent shouldBe true
                service.syncNowCount shouldBe 1
                repository.linkBook(BookId("b1"), 1L, null)
                dispatch.lastIdempotent shouldBe true
            }
        }

        test("choosing a share mode reaches the server and is a safe blind retry") {
            runTest {
                val service = FakeHardcoverService()
                val dispatch = IdempotenceRecordingDispatch<HardcoverService>(service)
                val repository = repositoryOver(RpcChannel(dispatch, RpcPolicy.Authed))

                repository.setShareMode(HardcoverShareMode.FINISHED_ONLY) shouldBe AppResult.Success(Unit)

                service.shareModes shouldBe [HardcoverShareMode.FINISHED_ONLY]
                dispatch.lastIdempotent shouldBe true
            }
        }

        test("sending the earlier books reaches the server and is a safe blind retry") {
            runTest {
                val service = FakeHardcoverService()
                val dispatch = IdempotenceRecordingDispatch<HardcoverService>(service)
                val repository = repositoryOver(RpcChannel(dispatch, RpcPolicy.Authed))

                repository.sendHistory() shouldBe AppResult.Success(Unit)

                service.sendHistoryCount shouldBe 1
                dispatch.lastIdempotent shouldBe true
            }
        }

        test("Not now, or dismissing the finished send, reaches the server and is a safe blind retry") {
            runTest {
                val service = FakeHardcoverService()
                val dispatch = IdempotenceRecordingDispatch<HardcoverService>(service)
                val repository = repositoryOver(RpcChannel(dispatch, RpcPolicy.Authed))

                repository.dismissHistory() shouldBe AppResult.Success(Unit)

                service.dismissHistoryCount shouldBe 1
                dispatch.lastIdempotent shouldBe true
            }
        }

        test("keeping a book off, or syncing it again, reaches the server, is a safe blind retry, and announces the book") {
            runTest {
                val service = FakeHardcoverService()
                val dispatch = IdempotenceRecordingDispatch<HardcoverService>(service)
                val repository = repositoryOver(RpcChannel(dispatch, RpcPolicy.Authed))
                repository.matchChanges.test {
                    repository.setBookSynced(BookId("b1"), synced = false) shouldBe AppResult.Success(Unit)
                    awaitItem() shouldBe BookId("b1")
                    dispatch.lastIdempotent shouldBe true
                    service.setBookSyncedResult = AppResult.Failure(HardcoverError.Unavailable())
                    repository.setBookSynced(BookId("b2"), synced = true)
                    expectNoEvents()
                }
                service.syncedChoices shouldBe [BookId("b1") to false, BookId("b2") to true]
            }
        }

        test("the kept-off books are read from the server, a safe blind retry") {
            runTest {
                val service = FakeHardcoverService().apply { keptOffBooksResult = AppResult.Success([BookId("b1")]) }
                val dispatch = IdempotenceRecordingDispatch<HardcoverService>(service)
                val repository = repositoryOver(RpcChannel(dispatch, RpcPolicy.Authed))

                repository.keptOffBooks() shouldBe AppResult.Success([BookId("b1")])
                dispatch.lastIdempotent shouldBe true
            }
        }
    })

/** In-memory [HardcoverService]: each subscribe pops the next scripted stream; unary calls return what they were given. */
private class FakeHardcoverService(
    subscriptions: List<Flow<RpcEvent<HardcoverConnection>>> = [],
    private val startLinkResult: AppResult<HardcoverLinkPrompt> = AppResult.Failure(HardcoverError.NotConfigured()),
    private val disconnectResult: AppResult<Unit> = AppResult.Success(Unit),
) : HardcoverService {
    private val remainingSubscriptions = subscriptions.toMutableList()
    var subscribeCount = 0
        private set

    /** Scripts the next subscription, once the test is under way; an unscripted one ends at once. */
    fun answerWith(answer: Flow<RpcEvent<HardcoverConnection>>) {
        remainingSubscriptions += answer
    }

    var disconnectCount = 0
        private set

    override suspend fun startLink(): AppResult<HardcoverLinkPrompt> = startLinkResult

    override fun observeConnection(): Flow<RpcEvent<HardcoverConnection>> {
        subscribeCount++
        return remainingSubscriptions.removeFirstOrNull() ?: emptyFlow()
    }

    override suspend fun disconnect(): AppResult<Unit> {
        disconnectCount++
        return disconnectResult
    }

    val shareModes = mutableListOf<HardcoverShareMode>()

    override suspend fun setShareMode(mode: HardcoverShareMode): AppResult<Unit> {
        shareModes += mode
        return AppResult.Success(Unit)
    }

    var sendHistoryCount = 0
        private set
    var dismissHistoryCount = 0
        private set

    override suspend fun sendHistory(): AppResult<Unit> {
        sendHistoryCount++
        return AppResult.Success(Unit)
    }

    override suspend fun dismissHistory(): AppResult<Unit> {
        dismissHistoryCount++
        return AppResult.Success(Unit)
    }

    var searchResult: AppResult<List<HardcoverBookCandidate>> = AppResult.Success([])
    var linkResult: AppResult<Unit> = AppResult.Success(Unit)
    var unlinkResult: AppResult<Unit> = AppResult.Success(Unit)
    var booksNeedingMatchResult: AppResult<List<BookId>> = AppResult.Success([])
    var bookMatchResult: AppResult<HardcoverBookMatch> = AppResult.Success(HardcoverBookMatch.Unmatched)
    var syncNowCount = 0
        private set
    val linked = mutableListOf<Triple<BookId, Long, Long?>>()

    override suspend fun searchCatalog(query: String): AppResult<List<HardcoverBookCandidate>> = searchResult

    override suspend fun linkBook(
        bookId: BookId,
        hcBookId: Long,
        hcEditionId: Long?,
    ): AppResult<Unit> {
        linked += Triple(bookId, hcBookId, hcEditionId)
        return linkResult
    }

    val restored = mutableListOf<Pair<BookId, HardcoverMatchMethod>>()

    override suspend fun restoreMatch(
        bookId: BookId,
        hcBookId: Long,
        hcEditionId: Long?,
        method: HardcoverMatchMethod,
    ): AppResult<Unit> {
        restored += bookId to method
        return AppResult.Success(Unit)
    }

    override suspend fun unlinkBook(bookId: BookId): AppResult<Unit> = unlinkResult

    override suspend fun syncNow(): AppResult<Unit> {
        syncNowCount++
        return AppResult.Success(Unit)
    }

    override suspend fun booksNeedingMatch(): AppResult<List<BookId>> = booksNeedingMatchResult

    override suspend fun bookMatch(bookId: BookId): AppResult<HardcoverBookMatch> = bookMatchResult

    val syncedChoices = mutableListOf<Pair<BookId, Boolean>>()
    var setBookSyncedResult: AppResult<Unit> = AppResult.Success(Unit)
    var keptOffBooksResult: AppResult<List<BookId>> = AppResult.Success([])

    override suspend fun setBookSynced(
        bookId: BookId,
        synced: Boolean,
    ): AppResult<Unit> {
        syncedChoices += bookId to synced
        return setBookSyncedResult
    }

    override suspend fun keptOffBooks(): AppResult<List<BookId>> = keptOffBooksResult

    var syncIfStaleCount = 0
        private set

    override suspend fun syncIfStale(): AppResult<Unit> {
        syncIfStaleCount++
        return AppResult.Success(Unit)
    }
}

/** Records the [idempotent] flag each unary call was dispatched with, then delegates to the service. */
private class IdempotenceRecordingDispatch<S : Any>(
    private val service: S,
) : RpcDispatch<S> {
    var lastIdempotent: Boolean? = null

    override suspend fun <R> call(
        timeout: Duration,
        idempotent: Boolean,
        block: suspend (S) -> R,
    ): R {
        lastIdempotent = idempotent
        return block(service)
    }

    override fun <R> streaming(subscribe: suspend (S) -> Flow<R>): Flow<R> = emptyFlow()

    override suspend fun invalidate() = Unit

    override suspend fun retire() = Unit
}

/** A [Clock] the test moves by hand. */
private class MutableClock(
    var now: Instant,
) : Clock {
    override fun now(): Instant = now
}
