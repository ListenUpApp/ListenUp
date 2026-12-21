package com.calypsan.listenup.client.data.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import dev.mokkery.mock
import com.calypsan.listenup.api.ReadingOrderService
import com.calypsan.listenup.api.SyncStreamService
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.DomainDigest
import com.calypsan.listenup.api.sync.ReadingOrderFollowSyncPayload
import com.calypsan.listenup.api.sync.SyncEvent
import com.calypsan.listenup.api.sync.SyncPage
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.repository.ReadingOrderRepositoryImpl
import com.calypsan.listenup.client.data.sync.testing.registerTestSyncDomains
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.core.SeriesId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex

private const val FOLLOWS = "reading_order_follows"
private const val FOLLOW_ID = "me:cosmere"
private val COSMERE = SeriesId("cosmere")

/**
 * The server accepts a first choice at revision 7 and deletes it at 8, and the delete reaches this device before
 * the reply does, so the queued choice holds it back. The re-read after the drain normally delivers it; here that
 * re-read never happens, and the next connect has to. Over the production pull, digest and repair, against a
 * scripted server, in real time: a channel call's timeout would fire on a test scheduler's virtual clock while
 * Room works on real threads.
 */
class ReadingOrderFollowHeldBackTombstoneTest :
    FunSpec({
        test("a held-back delete lands on the next connect when the re-read after the drain failed") {
            withServer { db, server ->
                val device = Device(db, server)
                device.start()
                device.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)
                server.onChoice = {
                    server.row = follow(revision = 8, deletedAt = 80)
                    device.receiveDelete(revision = 8)
                    AppResult.Success(Unit)
                }

                val sent = device.queue.drain().sentEntities
                server.isReachable = false
                device.reconciler.reconcileSentEntities(sent)
                device.choice() shouldBe ReadingOrderChoice.PublicationOrder

                server.isReachable = true
                device.connect()

                device.choice().shouldBeNull()
            }
        }

        test("a held-back delete lands on the next connect when the app was killed right after the drain") {
            withServer { db, server ->
                val killed = Device(db, server)
                killed.start()
                killed.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)
                server.onChoice = {
                    server.row = follow(revision = 8, deletedAt = 80)
                    killed.receiveDelete(revision = 8)
                    AppResult.Success(Unit)
                }
                val _ = killed.queue.drain()

                val relaunched = Device(db, server)
                relaunched.start()

                relaunched.choice().shouldBeNull()
            }
        }

        test("a delete held back during a catch-up lands on the next connect too") {
            withServer { db, server ->
                val device = Device(db, server)
                device.start()
                device.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)
                server.onChoice = {
                    server.row = follow(revision = 8, deletedAt = 80)
                    device.catchUp()
                    AppResult.Success(Unit)
                }
                val _ = device.queue.drain()
                device.choice() shouldBe ReadingOrderChoice.PublicationOrder

                device.connect()

                device.choice().shouldBeNull()
            }
        }

        test("a first choice refused after it held back a delete ends cleared, as on the server") {
            withServer { db, server ->
                val device = Device(db, server)
                device.start()
                device.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)
                server.row = follow(revision = 8, deletedAt = 80)
                device.receiveDelete(revision = 8)
                server.onChoice = { AppResult.Failure(ReadingOrderError.ChoiceUnavailable()) }

                val _ = device.queue.drain()
                device.choice() shouldBe ReadingOrderChoice.PublicationOrder
                device.reconciler.healOwed()

                device.choice().shouldBeNull()
                device.queue.pendingHeals().shouldBeEmpty()
            }
        }

        test("a choice accepted after it held back a delete still takes its own echo") {
            withServer { db, server ->
                val device = Device(db, server)
                device.start()
                device.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)
                device.receiveDelete(revision = 8)
                val accepted = follow(revision = 9)
                server.onChoice = {
                    server.row = accepted
                    AppResult.Success(Unit)
                }
                val _ = device.queue.drain()

                val _ = device.follows.onEvent(SyncEvent.Updated(FOLLOW_ID, revision = 9, occurredAt = 90, payload = accepted))

                device.choice() shouldBe ReadingOrderChoice.PublicationOrder
                db
                    .readingOrderFollowDao()
                    .findById(FOLLOW_ID)
                    .shouldNotBeNull()
                    .revision shouldBe 9
            }
        }
    })

private fun follow(
    revision: Long,
    deletedAt: Long? = null,
) = ReadingOrderFollowSyncPayload(
    id = FOLLOW_ID,
    seriesId = COSMERE.value,
    choice = ReadingOrderChoiceKind.PUBLICATION,
    readingOrderId = null,
    revision = revision,
    updatedAt = 10,
    createdAt = 10,
    deletedAt = deletedAt,
)

private fun withServer(block: suspend (ListenUpDatabase, OneFollowServer) -> Unit) =
    runBlocking {
        val db = createInMemoryTestDatabase()
        try {
            block(db, OneFollowServer())
        } finally {
            db.close()
        }
    }

/** One run of the app: everything in memory is this object's, everything that survives it is in [db]. */
private class Device(
    private val db: ListenUpDatabase,
    server: OneFollowServer,
) {
    private val registry = ClientSyncDomainRegistry()
    private val cursors = SyncCursorStore(db.syncCursorDao())
    private val channel = RpcChannel.forTest<SyncStreamService>(server)
    private val catchUp = SyncCatchUpClient(channel, cursors, RoomTransactionRunner(db))
    private val digests = SyncReconciler(registry, cursors, DomainDigestClient(channel), catchUp)
    private val authSession = FakeAuthSession(userId = "me")

    val queue = PendingOperationQueue(dao = db.pendingOperationV2Dao(), sender = PendingOperationSender { server.onChoice() })
    val reconciler = DrainReconciler(queue, registry, catchUp, Mutex())
    val repository =
        ReadingOrderRepositoryImpl(
            orderDao = db.readingOrderDao(),
            entryDao = db.readingOrderBookDao(),
            followDao = db.readingOrderFollowDao(),
            publicProfileDao = db.publicProfileDao(),
            playbackPositionDao = db.playbackPositionDao(),
            offlineEditor = OfflineEditor(queue, RoomTransactionRunner(db), authSession),
            authSession = authSession,
            collectionBookDao = db.collectionBookDao(),
            channel = RpcChannel.forTest(mock<ReadingOrderService>()),
            appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )

    init {
        val _ = registerTestSyncDomains(db = db, registry = registry, inFlightOutbox = queue::hasQueuedOpFor)
    }

    @Suppress("UNCHECKED_CAST")
    val follows = registry.lookup(FOLLOWS).shouldNotBeNull() as SyncDomainHandler<ReadingOrderFollowSyncPayload>

    suspend fun start() {
        queue.clearForUserChange("me")
        connect()
    }

    /** What every connect does: pull what is above the cursors, then compare digests and repair. */
    suspend fun connect() {
        catchUp()
        digests.reconcileAll()
    }

    suspend fun catchUp() {
        val _ = catchUp.catchUpAll(registry)
    }

    /** The delete's live frame, and the cursor moving past it as the dispatcher moves it. */
    suspend fun receiveDelete(revision: Long) {
        val _ = follows.onEvent(SyncEvent.Deleted(FOLLOW_ID, revision = revision, occurredAt = 80))
        cursors.advanceFromLiveFrame(FOLLOWS, revision)
    }

    suspend fun choice(): ReadingOrderChoice? = repository.observeReadingOrders().first().choices[COSMERE]
}

/** A server whose only row is the follow [row]. */
private class OneFollowServer : FakeSyncStreamService() {
    var row: ReadingOrderFollowSyncPayload? = null
    var isReachable = true
    var onChoice: suspend () -> AppResult<Unit> = { AppResult.Success(Unit) }

    override suspend fun pullDomain(
        domain: String,
        since: Long,
        limit: Int,
    ): AppResult<SyncPage> {
        if (!isReachable) return AppResult.Failure(TransportError.NetworkUnavailable())
        val served = listOfNotNull(row.takeIf { domain == FOLLOWS }?.takeIf { it.revision > since })
        return AppResult.Success(
            syncPageOf(
                domain = domain,
                serializer = ReadingOrderFollowSyncPayload.serializer(),
                items = served,
                nextCursor = served.lastOrNull()?.revision,
                hasMore = false,
            ),
        )
    }

    override suspend fun digest(
        domain: String,
        cursor: Long,
    ): AppResult<DomainDigest> {
        if (!isReachable) return AppResult.Failure(TransportError.NetworkUnavailable())
        val live = listOfNotNull(row.takeIf { domain == FOLLOWS }?.takeIf { it.deletedAt == null && it.revision <= cursor })
        return AppResult.Success(DigestComputer.compute(cursor, live.map { it.id to it.revision }))
    }
}
