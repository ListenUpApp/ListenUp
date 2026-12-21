package com.calypsan.listenup.client.data.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import dev.mokkery.mock
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.api.ReadingOrderService
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ReadingOrderFollowSyncPayload
import com.calypsan.listenup.api.sync.ReadingOrderSyncPayload
import com.calypsan.listenup.api.sync.SyncEvent
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.repository.ReadingOrderRepositoryImpl
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.testing.registerTestSyncDomains
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.core.SeriesId
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest

private const val ID = "me:cosmere"
private val COSMERE = SeriesId("cosmere")

/**
 * How a choice of reading order converges with the server's: after it is refused, after it is accepted, and
 * when the server's tombstone for it crosses a newer choice on its way out. Over real Room, the real repository
 * and the real queue, wired to the handlers as production wires them; only the server is a fake.
 */
class ReadingOrderFollowConvergenceTest :
    FunSpec({
        // ── Refused ─────────────────────────────────────────────────────────────

        test("a refused first choice is taken back, and leaves nothing to disagree with the server about") {
            withRig { rig ->
                rig.send = { refused() }
                rig.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)

                rig.drain()

                rig.follow().shouldBeNull()
                rig.queue.pendingHeals().shouldBeEmpty()
            }
        }

        test("a refused change of choice goes back to the one the server has") {
            withRig { rig ->
                rig.serverSays(follow(ReadingOrderChoiceKind.SERIES, revision = 5))
                rig.send = { refused() }
                rig.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)

                rig.drain()

                rig.choice() shouldBe ReadingOrderChoice.SeriesOrder
                rig.follow().shouldNotBeNull().revision shouldBe 5
            }
        }

        test("a refused choice over a cleared one goes back to cleared") {
            withRig { rig ->
                rig.serverSays(follow(ReadingOrderChoiceKind.SERIES, revision = 6, deletedAt = 60))
                rig.send = { refused() }
                rig.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)

                rig.drain()

                rig.choice().shouldBeNull()
                rig.follow().shouldNotBeNull().revision shouldBe 6
            }
        }

        test("a refused clear brings the choice back") {
            withRig { rig ->
                rig.serverSays(follow(ReadingOrderChoiceKind.PUBLICATION, revision = 5))
                rig.send = { refused() }
                rig.repository.choose(COSMERE, null)

                rig.drain()

                rig.choice() shouldBe ReadingOrderChoice.PublicationOrder
            }
        }

        test("a heal that can't reach the server changes nothing, and stays owed") {
            withRig { rig ->
                rig.send = { refused() }
                rig.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)
                rig.server.isReachable = false

                rig.drain()
                rig.choice() shouldBe ReadingOrderChoice.PublicationOrder
                rig.queue.pendingHeals().size shouldBe 1

                rig.server.isReachable = true
                rig.reconciler.healOwed()
                rig.follow().shouldBeNull()
            }
        }

        test("choices refused together are healed by one read of the domain") {
            withRig { rig ->
                rig.send = { refused() }
                rig.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)
                rig.repository.choose(SeriesId("mistborn"), ReadingOrderChoice.PublicationOrder)

                rig.drain()

                rig.repository
                    .observeReadingOrders()
                    .first()
                    .choices
                    .isEmpty() shouldBe true
                rig.queue.pendingHeals().shouldBeEmpty()
                rig.server.fetches shouldContainExactly [TargetedFetch.WholeDomain]
            }
        }

        test("a refused choice doesn't take a newer one, still queued, with it") {
            withRig { rig ->
                rig.send = { refused() }
                rig.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)
                val _ = rig.queue.drain()
                // Picked after the heal looked for a queued op, while it was asking the server.
                rig.server.whileFetching = { rig.repository.choose(COSMERE, ReadingOrderChoice.SeriesOrder) }

                rig.reconciler.healOwed()

                rig.choice() shouldBe ReadingOrderChoice.SeriesOrder
            }
        }

        test("a refused choice doesn't take another device's, arriving meanwhile, with it") {
            withRig { rig ->
                rig.send = { refused() }
                rig.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)
                rig.server.whileFetching = {
                    val theirs = follow(ReadingOrderChoiceKind.SERIES, revision = 9)
                    val _ = rig.handler.onEvent(SyncEvent.Created(ID, revision = 9, occurredAt = 90, clientOpId = null, payload = theirs))
                }

                rig.drain()

                rig.choice() shouldBe ReadingOrderChoice.SeriesOrder
            }
        }

        test("a heal left over from a refusal keeps the choice a retry got accepted") {
            withRig { rig ->
                rig.send = { refused() }
                rig.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)
                val _ = rig.queue.drain()
                val refusedOp =
                    rig.queue
                        .observeFailedOperations()
                        .first()
                        .single()

                rig.send = { rig.accept(follow(ReadingOrderChoiceKind.PUBLICATION, revision = 7)) }
                rig.queue.retryOp(refusedOp.clientOpId)
                val _ = rig.queue.drain()
                rig.reconciler.healOwed()

                rig.choice() shouldBe ReadingOrderChoice.PublicationOrder
            }
        }

        // ── Accepted ────────────────────────────────────────────────────────────

        test("an accepted choice stays, and takes the server's revision as soon as it drains") {
            withRig { rig ->
                rig.send = { rig.accept(follow(ReadingOrderChoiceKind.PUBLICATION, revision = 7)) }
                rig.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)

                rig.drain()

                rig.choice() shouldBe ReadingOrderChoice.PublicationOrder
                rig.follow().shouldNotBeNull().revision shouldBe 7
                rig.server.fetches shouldContainExactly [TargetedFetch.WholeDomain]
            }
        }

        test("an accepted choice whose re-read fails is kept") {
            withRig { rig ->
                rig.server.isReachable = false
                rig.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)

                rig.drain()

                rig.choice() shouldBe ReadingOrderChoice.PublicationOrder
            }
        }

        test("a first choice still queued is left out of the digest, as the server hasn't seen it") {
            withRig { rig ->
                rig.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)

                rig.db
                    .readingOrderFollowDao()
                    .digestRows(Long.MAX_VALUE)
                    .shouldBeEmpty()
            }
        }

        // ── A tombstone crossing a queued choice ────────────────────────────────

        test("a clear's own tombstone doesn't take back the undo queued after it, live or in catch-up") {
            withRig { rig ->
                rig.serverSays(follow(ReadingOrderChoiceKind.PUBLICATION, revision = 5))
                rig.send = { rig.accept(follow(ReadingOrderChoiceKind.PUBLICATION, revision = 6, deletedAt = 60)) }
                rig.repository.choose(COSMERE, null)
                val _ = rig.queue.drain()
                rig.repository.choose(COSMERE, ReadingOrderChoice.PublicationOrder)

                rig.handler.onEvent(deleted(revision = 6))
                rig.choice() shouldBe ReadingOrderChoice.PublicationOrder

                rig.handler.onCatchUpItem(follow(ReadingOrderChoiceKind.SERIES, revision = 6, deletedAt = 60), isTombstone = true)
                rig.choice() shouldBe ReadingOrderChoice.PublicationOrder
            }
        }

        test("a delete held back behind a queued choice lands once that choice has drained") {
            withRig { rig ->
                rig.serverSays(follow(ReadingOrderChoiceKind.PUBLICATION, revision = 5))
                rig.repository.choose(COSMERE, ReadingOrderChoice.SeriesOrder)
                // The server takes the choice, then deletes it, and both frames arrive before the reply does.
                rig.send = {
                    val accepted = rig.accept(follow(ReadingOrderChoiceKind.SERIES, revision = 8, deletedAt = 80))
                    rig.handler.onEvent(deleted(revision = 8))
                    rig.choice() shouldBe ReadingOrderChoice.SeriesOrder
                    accepted
                }

                rig.drain()

                rig.choice().shouldBeNull()
                rig.follow().shouldNotBeNull().revision shouldBe 8
            }
        }

        test("a domain that didn't ask for it still applies a delete while an edit is queued") {
            withRig { rig ->
                val orders = rig.handlerOf<ReadingOrderSyncPayload>("reading_orders")
                val order =
                    ReadingOrderSyncPayload(
                        id = "ro",
                        seriesId = "cosmere",
                        name = "Ultimate",
                        createdBy = "simon",
                        revision = 1,
                        updatedAt = 1,
                        createdAt = 1,
                    )
                orders.onCatchUpItem(order, isTombstone = false)
                rig.queue.enqueue(
                    channel = OutboxChannels.ReadingOrders,
                    entityId = "ro",
                    op = OpKind.Update,
                    payload = "{}",
                    ownerUserId = "me",
                )

                orders.onEvent(SyncEvent.Deleted(id = "ro", revision = 2, occurredAt = 20))

                rig.db
                    .readingOrderDao()
                    .observeLive()
                    .first()
                    .shouldBeEmpty()
            }
        }

        test("with nothing queued, a delete lands at once") {
            withRig { rig ->
                rig.serverSays(follow(ReadingOrderChoiceKind.PUBLICATION, revision = 5))

                rig.handler.onEvent(deleted(revision = 6))

                rig.choice().shouldBeNull()
            }
        }
    })

private fun refused(): AppResult<Unit> = AppResult.Failure(ReadingOrderError.ChoiceUnavailable())

private fun deleted(revision: Long): SyncEvent<ReadingOrderFollowSyncPayload> =
    SyncEvent.Deleted(id = ID, revision = revision, occurredAt = 60, clientOpId = null)

private fun follow(
    kind: ReadingOrderChoiceKind,
    revision: Long,
    deletedAt: Long? = null,
) = ReadingOrderFollowSyncPayload(
    id = ID,
    seriesId = COSMERE.value,
    choice = kind,
    readingOrderId = null,
    revision = revision,
    updatedAt = 10,
    createdAt = 10,
    deletedAt = deletedAt,
)

private class FollowRig(
    val db: ListenUpDatabase,
) {
    /** What the server answers the next op with. */
    var send: suspend () -> AppResult<Unit> = { AppResult.Success(Unit) }

    val queue = PendingOperationQueue(dao = db.pendingOperationV2Dao(), sender = PendingOperationSender { send() })
    val server = FakeFollowServer()
    private val registry = ClientSyncDomainRegistry()

    init {
        val _ = registerTestSyncDomains(db = db, registry = registry, inFlightOutbox = queue::hasQueuedOpFor)
    }

    val reconciler = DrainReconciler(queue, registry, server, Mutex())

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> handlerOf(domain: String) = registry.lookup(domain).shouldNotBeNull() as SyncDomainHandler<T>

    val handler = handlerOf<ReadingOrderFollowSyncPayload>("reading_order_follows")

    private val authSession = FakeAuthSession(userId = "me")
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

    /** The server holds [row], and this device has already synced it. */
    suspend fun serverSays(row: ReadingOrderFollowSyncPayload) {
        server.row = row
        val _ = handler.onCatchUpItem(row.copy(deletedAt = null), isTombstone = false)
        if (row.deletedAt != null) {
            val _ = handler.onCatchUpItem(row, isTombstone = true)
        }
    }

    fun accept(row: ReadingOrderFollowSyncPayload): AppResult<Unit> {
        server.row = row
        return AppResult.Success(Unit)
    }

    /** One wave, with what the engine runs after it: the re-read of what was sent, and the owed heals. */
    suspend fun drain() {
        reconciler.reconcileSentEntities(queue.drain().sentEntities)
        reconciler.healOwed()
    }

    suspend fun follow() = db.readingOrderFollowDao().findById(ID)

    suspend fun choice(): ReadingOrderChoice? = repository.observeReadingOrders().first().choices[COSMERE]
}

private fun withRig(block: suspend (FollowRig) -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        try {
            val rig = FollowRig(db)
            rig.queue.clearForUserChange("me")
            block(rig)
        } finally {
            db.close()
        }
    }

/** The server's one follow row. Like the real one, it answers nothing when a user-scoped domain is read by id. */
private class FakeFollowServer : CatchUp {
    var row: ReadingOrderFollowSyncPayload? = null
    var isReachable = true
    var whileFetching: suspend () -> Unit = {}
    val fetches = mutableListOf<TargetedFetch>()

    override suspend fun <T : Any> fetchTransient(
        handler: SyncDomainHandler<T>,
        fetch: TargetedFetch,
    ): AppResult<Set<String>> {
        fetches += fetch
        if (!isReachable) return AppResult.Failure(TransportError.NetworkUnavailable())
        val served = row.takeIf { fetch is TargetedFetch.WholeDomain }
        whileFetching()
        if (served != null) {
            @Suppress("UNCHECKED_CAST")
            val _ = handler.onCatchUpItem(served as T, isTombstone = served.deletedAt != null)
        }
        return AppResult.Success(setOfNotNull(served?.takeIf { it.deletedAt == null }?.id))
    }

    override suspend fun <T : Any> catchUp(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpFromZero(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun catchUpAll(registry: ClientSyncDomainRegistry): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpTransient(handler: SyncDomainHandler<T>): AppResult<Set<String>> = AppResult.Success(emptySet())

    override suspend fun domains(): AppResult<List<String>> = AppResult.Success([])
}
