package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.client.data.connection.lacks
import com.calypsan.listenup.client.data.connection.unsupportedByServer
import com.calypsan.listenup.core.SecureStorage
import com.calypsan.listenup.core.SecureStorageUnavailableException
import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.client.data.repository.PlaybackPositionRepositoryImpl
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import kotlinx.coroutines.flow.asSharedFlow
import com.calypsan.listenup.api.sync.SyncFrame
import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.preferences.BedtimePreferencesDto
import com.calypsan.listenup.api.dto.preferences.UpdateUserPreferencesRequest
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.test.fake.InMemorySecureStorage
import com.calypsan.listenup.client.data.connection.ServerSupportMonitor
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.repository.PartMarksAtFinish
import com.calypsan.listenup.client.data.repository.SettingsRepositoryImpl
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.domains.RefreshedDomainRouter
import com.calypsan.listenup.client.data.sync.domains.preferencesDomain
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.AnsweringServer
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.serverRunning
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.serializer

private val notesChannel = OutboxChannel("notes", String.serializer(), setOf(OpKind.Upsert), idempotent = true)
private val BEDTIME_ON = UpdateUserPreferencesRequest(bedtime = BedtimePreferencesDto(enabled = true))
private val FASTER = UpdateUserPreferencesRequest(defaultPlaybackSpeed = 1.5f)

/** The real engine, queue and monitor, against a [server] that says which version it runs when a test lets it. */
private class DrainRig(
    val db: ListenUpDatabase,
    private val scope: CoroutineScope,
    val settings: SettingsRepositoryImpl,
    val storage: FailingStorage,
) {
    val server = AnsweringServer()
    val sent = CopyOnWriteArrayList<PendingOperation>()

    /** What a server must support for the app to send it anything. */
    var needs: ServerFeature? = null

    /** Completes when the server confirms what it was sent. */
    var confirms = CompletableDeferred(Unit)

    /** How many edits had been sent each time the preferences were read again. Connecting always reads them once. */
    val rereads = CopyOnWriteArrayList<Int>()
    private val state = SyncEngineState()
    val monitor =
        ServerSupportMonitor(
            store = settings,
            peerVersion = settings.peerServerVersion,
            engineState = state,
            instanceRepository = server,
            serverConfig = settings,
            scope = scope,
        )
    val queue =
        PendingOperationQueue(
            dao = db.pendingOperationV2Dao(),
            sender = { op ->
                sent += op
                confirms.await()
                needs?.takeIf { monitor.abilities().lacks(it) }?.let(::unsupportedByServer)
                    ?: AppResult.Success(Unit)
            },
            transactionRunner = RoomTransactionRunner(db),
            fitter =
                ServerOutboxEditFitter(
                    server = monitor,
                    contributorDao = db.contributorDao(),
                    publicProfileDao = db.publicProfileDao(),
                    positionDao = db.playbackPositionDao(),
                ),
        )

    /** The app's own progress writes, for listening while the last known answer still counts. */
    val positions =
        PlaybackPositionRepositoryImpl(
            dao = db.playbackPositionDao(),
            partMarks = PartMarksAtFinish(db.readingOrderPartMarkDao(), db.bookDao()),
            transactionRunner = RoomTransactionRunner(db),
            pendingQueue = queue,
            authSession = FakeAuthSession(userId = "u1"),
            serverSupport = monitor,
            deviceInfo = { DeviceInfo(deviceName = "Test phone") },
        )

    fun sentPositions(): List<RecordPositionRequest> =
        sent
            .filter { it.domainName == OutboxChannels.Positions.name }
            .map { contractJson.decodeFromString(OutboxChannels.Positions.serializer, it.payload) }

    suspend fun change(patch: UpdateUserPreferencesRequest) {
        val payload = contractJson.encodeToString(OutboxChannels.Preferences.serializer, patch)
        val _ = queue.enqueue(OutboxChannels.Preferences, "u1", OpKind.Update, payload, "u1")
    }

    suspend fun start() {
        monitor.start()
        val registry = ClientSyncDomainRegistry()
        val store = SyncCursorStore(db.syncCursorDao())
        SyncEngine(
            registry = registry,
            queue = queue,
            state = state,
            store = store,
            catchUp = NothingNew,
            syncStreamClient = InstantStream(state),
            reconciler = noopSyncReconciler(registry, store, NothingNew),
            dispatcher =
                SyncEventDispatcher(registry = registry, state = state, cursorAdvance = liveFrameCursorAdvance(store)),
            presenceRefreshSignal = PresenceRefreshSignal(),
            scope = scope,
            refreshedRouter = RefreshedDomainRouter([preferencesDomain { rereads += sent.size }]),
            serverAnswers = monitor.answers,
        ).start(currentUserId = "u1")
    }

    fun sentPreferences(): List<UpdateUserPreferencesRequest> =
        sent
            .filter { it.domainName == OutboxChannels.Preferences.name }
            .map { contractJson.decodeFromString(OutboxChannels.Preferences.serializer, it.payload) }

    suspend fun until(condition: suspend () -> Boolean) = withTimeout(10.seconds) { while (!condition()) delay(10.milliseconds) }

    suspend fun isQueueEmpty(): Boolean = db.pendingOperationV2Dao().nextDispatchable(maxAttempts = 5).isEmpty()
}

private fun drainTest(
    knownVersion: String?,
    body: suspend DrainRig.() -> Unit,
) = runBlocking {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db = createInMemoryTestDatabase()
    try {
        val storage = FailingStorage()
        storage.save("server_url", "http://192.168.1.10:8080")
        val settings = SettingsRepositoryImpl(storage, lazyOf(FakeAuthSession()), allowsFallback = { _, _ -> true })
        knownVersion?.let { settings.setServerAbilities(serverRunning(it)) }
        DrainRig(db, scope, settings, storage).body()
    } finally {
        db.closeAfterCancelling(scope)
    }
}

/** What becomes of waiting edits when the app connects and the server's version isn't the one it knew. */
class ServerAnswerDrainTest :
    FunSpec({
        test("a setting made offline for a newer server waits for the one that comes back, while everything else goes") {
            drainTest(knownVersion = "0.9.21") {
                val answered = CompletableDeferred<Unit>()
                server.answersAfter = answered
                server.version = "0.9.1"
                change(BEDTIME_ON)
                val _ = queue.enqueue(notesChannel, "n1", OpKind.Upsert, "{}", "u1")

                start()
                until { sent.isNotEmpty() }
                delay(200.milliseconds)
                sent.map { it.domainName } shouldContainExactly ["notes"]
                isQueueEmpty() shouldBe false

                rereads.clear()
                answered.complete(Unit)
                until { isQueueEmpty() }
                sentPreferences() shouldBe emptyList()
                until { rereads.isNotEmpty() }
            }
        }

        test("a server updated meanwhile gets the setting its older self couldn't keep, and so does one never asked before") {
            ["0.9.1", null].forEach { knownVersion ->
                drainTest(knownVersion) {
                    server.version = "0.9.21"
                    change(BEDTIME_ON)

                    start()
                    until { isQueueEmpty() }

                    sentPreferences() shouldContainExactly [BEDTIME_ON]
                }
            }
        }

        test("listening goes to the server at once while a finish with a picked day waits, and both arrive") {
            drainTest(knownVersion = "0.9.21") {
                val answered = CompletableDeferred<Unit>()
                server.answersAfter = answered
                server.version = "0.9.1"
                val pickedDay = LocalDate(2026, 9, 2).atStartOfDayIn(TimeZoneContext.System.currentTimeZone()).toEpochMilliseconds()
                val listening = BookId("listening")
                val finished = BookId("finished")
                val left = PlaybackUpdate.RestingPlace(positionMs = 95_000L, observedAt = 6_000L, finished = false)
                positions.savePlaybackState(listening, left).shouldBeInstanceOf<AppResult.Success<Unit>>()
                positions.savePlaybackState(finished, left).shouldBeInstanceOf<AppResult.Success<Unit>>()
                positions.markComplete(finished, startedAt = null, finishedAt = pickedDay).shouldBeInstanceOf<AppResult.Success<Unit>>()
                // A place left before the finish changes nothing, though the finish is still waiting.
                positions.savePlaybackState(finished, left).shouldBeInstanceOf<AppResult.Success<Unit>>()

                start()
                until { sent.isNotEmpty() }
                delay(200.milliseconds)
                sentPositions().map { it.bookId to it.positionMs } shouldContainExactly ["listening" to 95_000L]
                db.playbackPositionDao().get(finished)?.finishedAt shouldBe pickedDay

                answered.complete(Unit)
                until { isQueueEmpty() }
                val finish = sentPositions().last()
                finish.bookId shouldBe "finished"
                finish.finished shouldBe true
                finish.positionMs shouldBe 95_000L
                finish.finishedAt shouldBe null
                db.playbackPositionDao().get(finished)?.finishedAt shouldBe finish.lastPlayedAt
            }
        }

        test("secure storage failing for a while ends neither the questions nor the wait of the edits behind them") {
            drainTest(knownVersion = "0.9.21") {
                server.version = "0.9.21"
                settings.setPeerServerVersion(version = "0.9.21", api = "v1")
                change(BEDTIME_ON)
                storage.isFailing = true

                start()
                repeat(6) {
                    delay(50.milliseconds)
                    monitor.askAgain()
                }
                sent.size shouldBe 0

                storage.isFailing = false
                delay(50.milliseconds)
                monitor.askAgain()
                until { isQueueEmpty() }
                sentPreferences() shouldContainExactly [BEDTIME_ON]
            }
        }

        test("an edit behind a dropped one goes right away, and what was dropped is read again after it") {
            drainTest(knownVersion = "0.9.1") {
                val answered = CompletableDeferred<Unit>()
                server.answersAfter = answered
                server.version = "0.9.1"
                confirms = CompletableDeferred()
                change(BEDTIME_ON)
                change(FASTER)

                // The connection's own wave has passed, so only the answer's is left to do all of this.
                start()
                delay(200.milliseconds)
                sentPreferences() shouldBe emptyList()
                rereads.clear()
                answered.complete(Unit)
                until { sent.isNotEmpty() }
                sentPreferences() shouldContainExactly [FASTER]

                // While the later edit is on its way, a read could bring back what it changes.
                delay(200.milliseconds)
                rereads shouldBe emptyList()
                queue.pendingHeals().size shouldBe 1

                confirms.complete(Unit)
                until { rereads.isNotEmpty() }
                until { queue.pendingHeals().isEmpty() }
            }
        }

        test("an edit goes to a server that was too old for it when last asked and hasn't answered yet") {
            drainTest(knownVersion = "0.9.1") {
                needs = ServerFeature.BOOK_RATINGS
                server.answersAfter = CompletableDeferred()
                val _ = queue.enqueue(notesChannel, "n1", OpKind.Upsert, "{}", "u1")

                start()

                until { isQueueEmpty() }
                sent.size shouldBe 1
                queue.observeFailedOperations().first() shouldBe emptyList()
            }
        }

        test("an updated server that doesn't say what it supports gets an edit its older self couldn't take") {
            drainTest(knownVersion = "0.9.21") {
                needs = ServerFeature.READING_ORDER_PARTS
                settings.setPeerServerVersion(version = "0.9.23", api = "v1")
                server.isUp = false

                start()
                repeat(6) {
                    delay(50.milliseconds)
                    monitor.askAgain()
                }
                val _ = queue.enqueue(notesChannel, "n1", OpKind.Upsert, "{}", "u1")

                until { isQueueEmpty() }
                queue.observeFailedOperations().first() shouldBe emptyList()
            }
        }

        test("an updated server that only its older self's version is known of gets an edit that one couldn't take") {
            drainTest(knownVersion = "0.9.21") {
                needs = ServerFeature.READING_ORDER_PARTS
                settings.setPeerServerVersion(version = "0.9.21", api = "v1")
                server.isUp = false

                start()
                repeat(6) {
                    delay(50.milliseconds)
                    monitor.askAgain()
                }
                val _ = queue.enqueue(notesChannel, "n1", OpKind.Upsert, "{}", "u1")

                until { isQueueEmpty() }
                queue.observeFailedOperations().first() shouldBe emptyList()
            }
        }

        test("an edit the connected server is too old for fails with that reason") {
            drainTest(knownVersion = "0.9.1") {
                needs = ServerFeature.BOOK_RATINGS
                server.version = "0.9.1"

                start()
                until { monitor.abilities() != null }
                val _ = queue.enqueue(notesChannel, "n1", OpKind.Upsert, "{}", "u1")
                until { isQueueEmpty() }

                queue.observeFailedOperations().first().map { it.lastError } shouldContainExactly ["TRANSPORT_SERVER_TOO_OLD"]
            }
        }
    })

/** Secure storage that can't be reached while [isFailing], as a locked keychain can't. */
private class FailingStorage(
    private val storage: SecureStorage = InMemorySecureStorage(),
) : SecureStorage by storage {
    @Volatile var isFailing = false

    override suspend fun save(
        key: String,
        value: String,
    ) = reach(key) { save(key, value) }

    override suspend fun read(key: String): String? = reach(key) { read(key) }

    override suspend fun readCredential(key: String): String? = reach(key) { readCredential(key) }

    private suspend fun <T> reach(
        key: String,
        use: suspend SecureStorage.() -> T,
    ): T = if (isFailing) throw SecureStorageUnavailableException(key) else storage.use()
}

/** Connects at once and delivers nothing. */
private class InstantStream(
    private val state: SyncEngineState,
) : SyncStreamClient {
    private val flow = MutableSharedFlow<SyncFrame>()
    override val frames: SharedFlow<SyncFrame> = flow.asSharedFlow()

    private var seeded: Long? = null

    override fun seedLastEventId(initial: Long?) {
        seeded = initial
    }

    override fun connect() {
        state.setConnection(ConnectionState.Connected(lastEventId = seeded))
    }

    override fun disconnect() {
        state.setConnection(ConnectionState.Disconnected(reason = "test"))
    }

    override fun currentLastEventId(): Long? = seeded

    override suspend fun reseed(newLastEventId: Long?) {
        disconnect()
        seeded = newLastEventId
    }

    override fun reconnectNow() = Unit
}

private object NothingNew : CatchUp {
    override suspend fun <T : Any> catchUp(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpFromZero(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun catchUpAll(registry: ClientSyncDomainRegistry): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpTransient(handler: SyncDomainHandler<T>): AppResult<Set<String>> = AppResult.Success(emptySet())

    override suspend fun domains(): AppResult<List<String>> = AppResult.Success([])
}
