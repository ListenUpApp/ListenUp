package com.calypsan.listenup.client.di

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.repository.PlaybackPositionRepositoryImpl
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.OutboxUnsentEdits
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.playback.ListeningEventRecorder
import com.calypsan.listenup.client.playback.ManagedPlayerEngine
import com.calypsan.listenup.client.playback.NoPlaybackStartGate
import com.calypsan.listenup.client.playback.OutputRoute
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.db.partMarksOnSave
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakeDownloadRepository
import com.calypsan.listenup.client.test.fake.FakePlaybackController
import com.calypsan.listenup.client.test.fake.FakePlaybackManager
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.client.test.ownDispatcher
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module

private val BOOK = BookId("persuasion")
private const val HOUR_MS = 3_600_000L

/** The last thing a sign-out does with the player while the session still stands. */
class StopAndSendTheRestTest :
    FunSpec({
        test("what was heard since the player last saved is sent once it has stopped") {
            withLibrary { library ->
                library.plays(fromMs = 10_000, untilMs = 17_000)

                stopAndSendTheRest(library.koin)

                library.controller.stopCount shouldBe 1
                library.sent.toSet() shouldBe setOf("place 17000", "heard 10000-17000")
            }
        }

        test("a book stopped in its end credits is finished, as by a pause there, and that is sent") {
            withLibrary { library ->
                library.plays(fromMs = HOUR_MS - 8_000, untilMs = HOUR_MS - 1_000)

                stopAndSendTheRest(library.koin)

                library.sent shouldContain "place $HOUR_MS, finished"
            }
        }

        test("a server that never answers holds it up for two seconds and no longer") {
            withLibrary { library ->
                library.answer = { awaitCancellation() }
                library.plays(fromMs = 10_000, untilMs = 17_000)

                stopAndSendTheRest(library.koin)

                library.elapsed shouldBe 2.seconds.inWholeMilliseconds
            }
        }

        test("a server that has just left the first send unanswered isn't asked again") {
            withLibrary { library ->
                library.answer = { awaitCancellation() }
                library.plays(fromMs = 10_000, untilMs = 17_000)
                library.unsent.send() shouldBe false
                val asked = library.elapsed

                stopAndSendTheRest(library.koin)

                library.controller.stopCount shouldBe 1
                library.elapsed shouldBe asked
            }
        }

        test("a first send that couldn't even try, as the server was away, doesn't keep the rest from going") {
            withLibrary { library ->
                library.plays(fromMs = 10_000, untilMs = 17_000)
                library.state.setConnection(ConnectionState.Disconnected("gone"))
                library.unsent.send() shouldBe false
                library.state.setConnection(ConnectionState.Connected(null))

                stopAndSendTheRest(library.koin)

                library.sent shouldContain "heard 10000-17000"
            }
        }

        test("with the server away, or nothing playing, it stops and waits for nobody") {
            withLibrary { library ->
                library.answer = { awaitCancellation() }
                library.edits()
                stopAndSendTheRest(library.koin)

                library.plays(fromMs = 10_000, untilMs = 17_000)
                library.state.setConnection(ConnectionState.Disconnected("gone"))
                stopAndSendTheRest(library.koin)

                library.controller.stopCount shouldBe 2
                library.elapsed shouldBe 0
                library.sent.shouldBeEmpty()
            }
        }
    })

/** An open, connected library with a book to play. */
@OptIn(ExperimentalCoroutinesApi::class)
private class PlayingLibrary(
    private val test: TestScope,
    db: ListenUpDatabase,
    scope: CoroutineScope,
) {
    private val manager = FakePlaybackManager()
    val controller = FakePlaybackController()
    val sent = mutableListOf<String>()
    var answer: suspend () -> Unit = {}
    val state =
        SyncEngineState().apply {
            setRealtimeWanted(true)
            setConnection(ConnectionState.Connected(null))
        }
    val elapsed get() = test.currentTime

    /** What the player has reached and when. */
    private var nowMs = 1_000_000L
    private val queue =
        PendingOperationQueue(
            dao = db.pendingOperationV2Dao(),
            sender = { op ->
                answer()
                sent += if (op.domainName == OutboxChannels.Positions.name) placeIn(op.payload) else op.payload
                AppResult.Success(Unit)
            },
            nowMillis = { test.currentTime },
            transactionRunner = RoomTransactionRunner(db),
        )
    private val recorder =
        ListeningEventRecorder(
            listeningEventDao = db.listeningEventDao(),
            tentativeSpanDao = db.tentativeSpanDao(),
            transactionRunner = RoomTransactionRunner(db),
            enqueue = { id, _, owner ->
                val heard = checkNotNull(db.listeningEventDao().getById(id))
                queue.enqueue(
                    channel = OutboxChannels.ListeningEvents,
                    entityId = id,
                    op = OpKind.Upsert,
                    payload = "heard ${heard.startPositionMs}-${heard.endPositionMs}",
                    ownerUserId = owner,
                    signal = false,
                )
            },
            currentUserId = { "u1" },
            deviceInfo = { DeviceInfo(deviceName = "Test phone") },
            clock =
                object : kotlin.time.Clock {
                    override fun now(): Instant = Instant.fromEpochMilliseconds(nowMs)
                },
        )
    private val tracker =
        ProgressTracker(
            downloadRepository = FakeDownloadRepository(),
            positionRepository =
                PlaybackPositionRepositoryImpl(
                    dao = db.playbackPositionDao(),
                    partMarks = partMarksOnSave(db),
                    transactionRunner = RoomTransactionRunner(db),
                    pendingQueue = queue,
                    authSession = FakeAuthSession(userId = "u1"),
                    serverSupport = FakeServerSupport(),
                    deviceInfo = { DeviceInfo(deviceName = "Test phone") },
                    saveDispatcher = scope.ownDispatcher,
                ),
            scope = scope,
            errorBus = ErrorBus(),
            nowMillis = { nowMs },
            saveDispatcher = scope.ownDispatcher,
        )
    private val engine =
        ManagedPlayerEngine(
            playbackManager = manager,
            playbackController = controller,
            startGate = NoPlaybackStartGate,
            progressTracker = tracker,
            outputRoute =
                object : OutputRoute {
                    override val deviceName = MutableStateFlow<String?>(null)
                },
            scope = scope,
        )
    val koin =
        koinApplication {
            modules(
                module {
                    single { tracker }
                    single { recorder }
                    single { queue }
                    single { state }
                    single {
                        val koin = getKoin()
                        OutboxUnsentEdits(
                            queue = queue,
                            edits = db.pendingOperationV2Dao(),
                            state = state,
                            authState = MutableStateFlow(AuthState.Authenticated(UserId("u1"), SessionId("s1"))),
                            saveWhatIsHeld = { saveWhatIsHeld(koin) },
                        )
                    }
                    single<PlayerEngine> { engine }
                    single<CoroutineScope>(named(PLAYER_SCOPE)) { scope }
                },
            )
        }.koin
    val unsent: OutboxUnsentEdits get() = koin.get()

    /** The player's last save was at [fromMs], and it has reached [untilMs]. */
    suspend fun plays(
        fromMs: Long,
        untilMs: Long,
    ) {
        manager.currentBookIdFlow.value = BOOK
        manager.totalDurationMsFlow.value = HOUR_MS
        manager.playingFlow.value = true
        tracker.onPlaybackStarted(BOOK, positionMs = fromMs, speed = 1f, durationMs = HOUR_MS)
        recorder.onPlay(BOOK.value, fromMs, playbackSpeed = 1f)
        nowMs += untilMs - fromMs
        manager.currentPositionMsFlow.value = untilMs
    }

    suspend fun edits() {
        queue.enqueue(OutboxChannels.Tags, entityId = "t1", op = OpKind.Update, payload = "{}", ownerUserId = "u1")
    }
}

private fun placeIn(payload: String): String =
    contractJson.decodeFromString<RecordPositionRequest>(payload).run {
        if (finished) "place $positionMs, finished" else "place $positionMs"
    }

@OptIn(ExperimentalCoroutinesApi::class)
private fun withLibrary(block: suspend (PlayingLibrary) -> Unit) =
    runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val db = createInMemoryTestDatabase(dispatcher)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            block(PlayingLibrary(this, db, scope))
        } finally {
            db.closeAfterCancelling(scope)
        }
    }
