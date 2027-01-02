package com.calypsan.listenup.client.di

import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.ConnectionState
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.client.data.sync.SyncEngineState
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.playback.ListeningEventRecorder
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.ProgressTracker
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeDownloadRepository
import com.calypsan.listenup.client.test.fake.FakePlaybackPositionRepository
import com.calypsan.listenup.client.test.fake.FakePlayerEngine
import com.calypsan.listenup.client.test.ownDispatcher
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val BOOK = BookId("persuasion")
private const val HOUR_MS = 3_600_000L

/** The last thing a sign-out does with the player while the session still stands. */
class StopAndSendTheRestTest :
    FunSpec({
        test("what was heard since the player last saved is sent once it has stopped") {
            withLibrary { library ->
                library.plays(fromMs = 10_000, untilMs = 17_000)

                stopAndSendTheRest(library.koin)

                library.engine.calls shouldContainExactly ["stop"]
                library.savedPlace() shouldBe 17_000
                library.sent shouldContainExactly ["10000-17000, place saved at 17000"]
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

        test("with the server away, or nothing playing, it stops and waits for nobody") {
            withLibrary { library ->
                library.answer = { awaitCancellation() }
                library.edits()
                stopAndSendTheRest(library.koin)

                library.plays(fromMs = 10_000, untilMs = 17_000)
                library.state.setConnection(ConnectionState.Disconnected("gone"))
                stopAndSendTheRest(library.koin)

                library.engine.calls shouldContainExactly ["stop", "stop"]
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
    val engine = FakePlayerEngine()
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
    private val positions = FakePlaybackPositionRepository()
    private val queue =
        PendingOperationQueue(
            dao = db.pendingOperationV2Dao(),
            sender = { op ->
                answer()
                sent += "${op.payload}, place saved at ${savedPlace() ?: "nowhere"}"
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
                    payload = "${heard.startPositionMs}-${heard.endPositionMs}",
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
            positionRepository = positions,
            scope = scope,
            errorBus = ErrorBus(),
            nowMillis = { nowMs },
            saveDispatcher = scope.ownDispatcher,
        )
    val koin =
        koinApplication {
            modules(
                module {
                    single { tracker }
                    single { recorder }
                    single { queue }
                    single { state }
                    single<PlayerEngine> { engine }
                    single<CoroutineScope>(named(PLAYER_SCOPE)) { scope }
                },
            )
        }.koin

    suspend fun savedPlace() = (positions.get(BOOK) as AppResult.Success).data?.positionMs

    /** The player's last save was at [fromMs], and it has reached [untilMs]. Like the real ones, it saves as it stops. */
    suspend fun plays(
        fromMs: Long,
        untilMs: Long,
    ) {
        engine.loadedBookId.value = BOOK
        tracker.onPlaybackStarted(BOOK, positionMs = fromMs, speed = 1f, durationMs = HOUR_MS)
        recorder.onPlay(BOOK.value, fromMs, playbackSpeed = 1f)
        nowMs += untilMs - fromMs
        engine.positionMs.value = untilMs
        engine.onCall = { call ->
            if (call == "stop") tracker.onPlaybackPaused(BOOK, positionMs = untilMs, speed = 1f, durationMs = HOUR_MS)
        }
    }

    suspend fun edits() {
        queue.enqueue(OutboxChannels.Tags, entityId = "t1", op = OpKind.Update, payload = "{}", ownerUserId = "u1")
    }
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
