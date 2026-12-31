package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.TagMutation
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.SyncFrame
import com.calypsan.listenup.api.sync.Tag
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.local.db.TagEntity
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.domains.OutboxInFlightQuery
import com.calypsan.listenup.client.data.sync.domains.tagsDomain
import com.calypsan.listenup.client.data.sync.domains.toHandler
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private const val TAG_ID = "t1"
private const val OTHER_TAG_ID = "t2"
private const val BEFORE = "Mystery"
private const val EDITED = "Detective stories"
private val SIGNED_IN: AuthState = AuthState.Authenticated(UserId("u1"), SessionId("s1"))

/**
 * An edit the person made stays theirs while the server is in trouble: the app keeps showing it, and sends it once
 * the server is well again. Everything runs on the test's own clock, the database included, so minutes of waiting
 * cost nothing and nothing races.
 */
class EditsOutlastServerErrorsTest :
    FunSpec({
        test("an edit made during thirty seconds of server errors stays on screen and reaches the server afterwards") {
            withDevice { device ->
                device.server.wellAt = 30.seconds.inWholeMilliseconds
                device.launchApp()

                device.rename(TAG_ID, EDITED)
                val shown = device.namesShownFor(2.minutes)

                device.server.names[TAG_ID] shouldBe EDITED
                shown shouldBe setOf(EDITED)
            }
        }

        test("closing and opening the app in the middle of it neither loses the edit nor gives it up sooner") {
            withDevice { device ->
                device.server.wellAt = 30.seconds.inWholeMilliseconds
                device.launchApp()
                device.rename(TAG_ID, EDITED)
                val shown = device.namesShownFor(20.seconds).toMutableSet()
                val failuresBefore = device.failuresOf(TAG_ID)

                device.closeApp()
                device.launchApp()
                shown += device.namesShownFor(1.seconds)
                // Opening the app tried again at once, ahead of the wait, so it cost the edit nothing.
                device.failuresOf(TAG_ID) shouldBe failuresBefore

                shown += device.namesShownFor(2.minutes)
                device.server.names[TAG_ID] shouldBe EDITED
                shown shouldBe setOf(EDITED)
            }
        }

        test("a connection that comes and goes during the errors doesn't use up the edit's attempts") {
            withDevice { device ->
                device.server.wellAt = 1.minutes.inWholeMilliseconds
                device.launchApp()
                device.rename(TAG_ID, EDITED)

                val shown = mutableSetOf<String?>()
                repeat(20) {
                    shown += device.namesShownFor(2.seconds)
                    device.reconnect()
                }
                shown += device.namesShownFor(5.minutes)

                device.server.names[TAG_ID] shouldBe EDITED
                shown shouldBe setOf(EDITED)
            }
        }

        test("coming back to the app sends a waiting edit without sitting out its wait") {
            withDevice { device ->
                device.server.wellAt = 30.seconds.inWholeMilliseconds
                device.launchApp()
                device.rename(TAG_ID, EDITED)
                val _ = device.namesShownFor(35.seconds)
                device.server.names[TAG_ID] shouldBe BEFORE

                device.comeBackToApp()
                val _ = device.namesShownFor(1.seconds)

                device.server.names[TAG_ID] shouldBe EDITED
            }
        }

        test("a later edit of the same tag goes as soon as the failing one before it is given up") {
            withDevice { device ->
                device.server.refusedName = "Detective"
                device.launchApp()
                device.rename(TAG_ID, "Detective")
                device.rename(TAG_ID, EDITED)

                val _ = device.namesShownFor(36.minutes)
                device.server.names[TAG_ID] shouldBe BEFORE

                val _ = device.namesShownFor(15.seconds)
                device.server.names[TAG_ID] shouldBe EDITED
            }
        }

        test("while the session is parked a waiting edit goes nowhere, and once it goes on the edit is sent") {
            withDevice { device ->
                device.server.wellAt = 1.seconds.inWholeMilliseconds
                device.launchApp()
                device.rename(TAG_ID, EDITED)
                val _ = device.namesShownFor(1.seconds)
                device.failuresOf(TAG_ID) shouldBe 1

                // Another server may be answering at the address, and this edit isn't for it.
                device.session.value = AuthState.SessionLapsed(UserId("u1"))
                device.namesShownFor(5.minutes) shouldBe setOf(EDITED)
                device.server.tries shouldBe 1

                device.session.value = SIGNED_IN
                device.namesShownFor(5.seconds) shouldBe setOf(EDITED)
                device.server.names[TAG_ID] shouldBe EDITED
            }
        }

        test("an edit that falls due while the device is offline is sent once it is online again") {
            withDevice { device ->
                device.server.wellAt = 1.seconds.inWholeMilliseconds
                device.launchApp()
                device.rename(TAG_ID, EDITED)
                val _ = device.namesShownFor(1.seconds)

                device.goOffline()
                val _ = device.namesShownFor(5.minutes)
                device.server.tries shouldBe 1

                // The network is back before the live-updates connection is.
                device.online.value = true
                val _ = device.namesShownFor(1.seconds)
                device.server.names[TAG_ID] shouldBe EDITED
            }
        }

        test("an edit reaches the server over a live connection even when the device is thought to be offline") {
            withDevice { device ->
                device.launchApp()
                device.online.value = false
                device.rename(TAG_ID, EDITED)
                device.reconnect()

                device.namesShownFor(10.minutes) shouldBe setOf(EDITED)
                device.server.names[TAG_ID] shouldBe EDITED
            }
        }

        test("an edit that fails on such a connection is tried again when it is due, without a new one") {
            withDevice { device ->
                device.server.wellAt = 1.seconds.inWholeMilliseconds
                device.launchApp()
                device.online.value = false
                device.rename(TAG_ID, EDITED)
                device.reconnect()
                device.failuresOf(TAG_ID) shouldBe 1

                val _ = device.namesShownFor(5.seconds)
                device.server.names[TAG_ID] shouldBe EDITED
            }
        }

        test("such a connection that comes too soon after another has a waiting edit tried half a minute after that one") {
            withDevice { device ->
                device.server.wellAt = 15.seconds.inWholeMilliseconds
                device.launchApp()
                device.rename(TAG_ID, EDITED)
                val _ = device.namesShownFor(16.seconds)
                // Now it waits for a minute.
                device.failuresOf(TAG_ID) shouldBe 3
                device.online.value = false
                device.reconnect()
                device.server.names[TAG_ID] shouldBe BEFORE

                val _ = device.namesShownFor(15.seconds)
                device.server.names[TAG_ID] shouldBe EDITED
            }
        }

        test("a connection that comes and goes tries a waiting edit again now and then, not every time") {
            withDevice { device ->
                device.server.wellAt = Long.MAX_VALUE
                device.launchApp()
                device.rename(TAG_ID, EDITED)
                val _ = device.namesShownFor(14.seconds)
                // Now it waits for a minute.
                device.failuresOf(TAG_ID) shouldBe 3
                val triesBefore = device.server.tries

                repeat(10) {
                    device.reconnect()
                    val _ = device.namesShownFor(2.seconds)
                }

                device.server.tries shouldBe triesBefore + 1
            }
        }

        test("coming back to the app brings what is new without waiting for an edit the server is slow to take") {
            withDevice { device ->
                device.launchApp()
                device.server.isSlow = true
                device.rename(TAG_ID, EDITED)
                val _ = device.namesShownFor(1.seconds)
                device.server.isAnswering shouldBe true
                val pullsBefore = device.server.pulls

                device.server.names[OTHER_TAG_ID] = "Sea stories"
                val comingBack = device.isComingBack()
                device.namesShownFor(1.seconds) shouldBe setOf(EDITED)

                device.server.pulls shouldBe pullsBefore + 1
                device.nameOf(OTHER_TAG_ID) shouldBe "Sea stories"
                comingBack.cancelAndJoin()
            }
        }

        test("stopping the app's sync ends an edit's second try too") {
            withDevice { device ->
                device.server.wellAt = 1.seconds.inWholeMilliseconds
                device.launchApp()
                device.rename(TAG_ID, EDITED)
                val _ = device.namesShownFor(1.seconds)
                device.server.isSlow = true
                val _ = device.namesShownFor(2.seconds)
                device.server.isAnswering shouldBe true

                device.stopSync()

                device.server.isAnswering shouldBe false
            }
        }

        test("an edit the server never takes leaves the queue, holds up no other, and can still be sent by hand") {
            withDevice { device ->
                device.server.wellAt = Long.MAX_VALUE
                device.server.takesOnly = OTHER_TAG_ID
                device.launchApp()

                device.rename(TAG_ID, EDITED)
                device.rename(OTHER_TAG_ID, "Sea stories")
                val _ = device.namesShownFor(1.seconds)
                device.server.names[OTHER_TAG_ID] shouldBe "Sea stories"

                device.namesShownFor(30.minutes) shouldBe setOf(EDITED)
                val _ = device.namesShownFor(10.minutes)
                // Given up: the server's name is back, and the edit is in the list the person is shown.
                device.namesShownFor(1.seconds) shouldBe setOf(BEFORE)
                val failed = device.queue.observeFailedOperations().first()
                failed.map { it.entityId } shouldContainExactly [TAG_ID]

                device.server.wellAt = 0
                device.queue.retryOp(failed.single().clientOpId)
                val _ = device.namesShownFor(1.seconds)
                device.server.names[TAG_ID] shouldBe EDITED
            }
        }
    })

/** A server that answers every write with an error until [wellAt], while its reads work all along. */
private class TroubledServer(
    private val nowMillis: () -> Long,
) : CatchUp {
    var wellAt = 0L

    /** The one tag whose writes it takes even before [wellAt]. */
    var takesOnly: String? = null

    /** A name it answers with an error however well it is. */
    var refusedName: String? = null
    val names = mutableMapOf(TAG_ID to BEFORE)

    /** Whether it takes every write and never says what became of it. */
    var isSlow = false

    /** Whether a write is with it now. */
    var isAnswering = false
        private set

    /** How many writes it was sent. */
    var tries = 0
        private set

    /** How often it was asked for everything new. */
    var pulls = 0
        private set

    suspend fun answer(op: PendingOperation): AppResult<Unit> {
        tries++
        if (isSlow) {
            isAnswering = true
            try {
                awaitCancellation()
            } finally {
                isAnswering = false
            }
        }
        if (nowMillis() < wellAt && op.entityId != takesOnly) return AppResult.Failure(TransportError.Server5xx(statusCode = 503))
        val mutation = contractJson.decodeFromString(TagMutation.serializer(), op.payload)
        if (mutation == refusedName?.let(TagMutation::Rename)) return AppResult.Failure(TransportError.Server5xx(statusCode = 500))
        when (mutation) {
            is TagMutation.Rename -> names[op.entityId] = mutation.newName
            TagMutation.Delete -> names -= op.entityId
        }
        return AppResult.Success(Unit)
    }

    override suspend fun <T : Any> fetchTransient(
        handler: SyncDomainHandler<T>,
        fetch: TargetedFetch,
    ): AppResult<Set<String>> {
        val found = names.filterKeys { it in (fetch as TargetedFetch.ByIds).ids }
        for ([id, name] in found) apply(handler, id, name)
        return AppResult.Success(found.keys)
    }

    private suspend fun <T : Any> apply(
        handler: SyncDomainHandler<T>,
        id: String,
        name: String,
    ) {
        @Suppress("UNCHECKED_CAST")
        val _ = handler.onCatchUpItem(tag(id, name) as T, isTombstone = false)
    }

    override suspend fun catchUpAll(registry: ClientSyncDomainRegistry): AppResult<Unit> {
        pulls++
        val tags = registry.lookup("tags") ?: error("Tags aren't synced")
        for ([id, name] in names) apply(tags, id, name)
        return AppResult.Success(Unit)
    }

    override suspend fun <T : Any> catchUp(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpFromZero(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpTransient(handler: SyncDomainHandler<T>): AppResult<Set<String>> = AppResult.Success(emptySet())

    override suspend fun domains(): AppResult<List<String>> = AppResult.Success([])

    private fun tag(
        id: String,
        name: String,
    ) = Tag(id = id, name = name, slug = id, revision = 1, updatedAt = 1)
}

/** One device on [test]'s clock: its database, and the app running over it since [launchApp]. */
@OptIn(ExperimentalCoroutinesApi::class)
private class EditingDevice(
    private val test: TestScope,
    private val db: ListenUpDatabase,
) {
    val server = TroubledServer { test.currentTime }
    val session = MutableStateFlow(SIGNED_IN)
    val online = MutableStateFlow(true)
    lateinit var queue: PendingOperationQueue
        private set
    private lateinit var engine: SyncEngine
    private lateinit var state: SyncEngineState
    private var scope = newScope()
    private val network =
        object : NetworkMonitor {
            override fun isOnline(): Boolean = online.value

            override val onlineFlow = online
            override val onUnmeteredNetworkFlow = online
            override val onLocalNetworkFlow = online
        }

    private fun newScope() = CoroutineScope(SupervisorJob() + StandardTestDispatcher(test.testScheduler))

    suspend fun launchApp() {
        queue =
            PendingOperationQueue(
                dao = db.pendingOperationV2Dao(),
                sender = { op -> server.answer(op) },
                nowMillis = { test.currentTime },
                transactionRunner = RoomTransactionRunner(db),
            )
        val registry = ClientSyncDomainRegistry()
        val _ =
            tagsDomain(db).toHandler(
                transactionRunner = RoomTransactionRunner(db),
                registry = registry,
                inFlightOutbox = OutboxInFlightQuery(queue::hasQueuedOpFor),
            )
        val store = SyncCursorStore(db.syncCursorDao())
        state = SyncEngineState()
        engine =
            SyncEngine(
                serverAnswers = emptyFlow(),
                registry = registry,
                queue = queue,
                state = state,
                store = store,
                catchUp = server,
                syncStreamClient = SteadyStream(state),
                reconciler = noopSyncReconciler(registry, store, server),
                dispatcher = SyncEventDispatcher(registry = registry, state = state, cursorAdvance = liveFrameCursorAdvance(store)),
                presenceRefreshSignal = PresenceRefreshSignal(),
                authState = session,
                networkMonitor = network,
                scope = scope,
            )
        engine.start(currentUserId = "u1")
    }

    /** Ends the app as the system does: whatever it was doing stops, and only the database is left. */
    suspend fun closeApp() {
        scope.coroutineContext.job.cancelAndJoin()
        scope = newScope()
    }

    /** Ends the app for good, database and all. */
    suspend fun shutDown() = db.closeAfterCancelling(scope)

    /** Drops the connection and makes a new one, giving the app time to notice both. */
    fun reconnect() {
        state.setConnection(ConnectionState.Disconnected(reason = "test"))
        test.runCurrent()
        state.setConnection(ConnectionState.Connected(lastEventId = null))
        test.runCurrent()
    }

    /** Takes the network away, and the connection with it. */
    fun goOffline() {
        online.value = false
        state.setConnection(ConnectionState.Disconnected(reason = "test"))
    }

    suspend fun comeBackToApp() = engine.recoverRealtime()

    /** [comeBackToApp], for a server that may never answer. */
    fun isComingBack(): Job = scope.launch { engine.recoverRealtime(forceReconcile = true) }

    suspend fun stopSync() = engine.stopAndJoin()

    suspend fun failuresOf(entityId: String): Int? =
        db
            .pendingOperationV2Dao()
            .observePending()
            .first()
            .firstOrNull { it.entityId == entityId }
            ?.failureCount

    /** Renames a tag as the app does: on this device at once, and queued for the server. */
    suspend fun rename(
        id: String,
        name: String,
    ) {
        db.tagDao().upsert(TagEntity(id = id, name = name, slug = id, revision = 1, updatedAt = 1))
        val payload = contractJson.encodeToString(TagMutation.serializer(), TagMutation.Rename(name))
        val _ = queue.enqueue(OutboxChannels.Tags, id, OpKind.Update, payload, ownerUserId = "u1")
    }

    suspend fun nameOf(id: String): String? = db.tagDao().getById(id)?.name

    /** Every name the tag [TAG_ID] had on this device, looked at once a second for [duration]. */
    suspend fun namesShownFor(duration: Duration): Set<String?> {
        val shown = mutableSetOf<String?>()
        repeat(duration.inWholeSeconds.toInt()) {
            test.advanceTimeBy(1.seconds)
            shown += nameOf(TAG_ID)
        }
        return shown
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun withDevice(block: suspend (EditingDevice) -> Unit) =
    runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val db = createInMemoryTestDatabase(dispatcher)
        val device = EditingDevice(this, db)
        try {
            db.tagDao().upsert(TagEntity(id = TAG_ID, name = BEFORE, slug = TAG_ID, revision = 1, updatedAt = 1))
            block(device)
        } finally {
            device.shutDown()
        }
    }

/** A live-updates stream that is connected from the start and says nothing. */
private class SteadyStream(
    private val state: SyncEngineState,
) : SyncStreamClient {
    private val flow = MutableSharedFlow<SyncFrame>()
    override val frames: SharedFlow<SyncFrame> = flow.asSharedFlow()

    override fun seedLastEventId(initial: Long?) = Unit

    override fun connect() {
        state.setConnection(ConnectionState.Connected(lastEventId = null))
    }

    override fun disconnect() {
        state.setConnection(ConnectionState.Disconnected(reason = "test"))
    }

    override fun currentLastEventId(): Long? = null

    override suspend fun reseed(newLastEventId: Long?) = Unit

    override fun reconnectNow() = Unit
}
