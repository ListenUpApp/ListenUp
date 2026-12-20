package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ReadingOrderBookMutation
import com.calypsan.listenup.api.dto.ReadingOrderFollowMutation
import com.calypsan.listenup.api.dto.ReadingOrderMutation
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ReadingOrderFollowSyncPayload
import com.calypsan.listenup.api.sync.ReadingOrderSyncPayload
import com.calypsan.listenup.api.sync.SyncPayload
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PendingHealEntity
import com.calypsan.listenup.client.data.local.db.PendingOperationV2Dao
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderFollowEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.testing.registerTestSyncDomains
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest

private const val OWNER = "u1"
private const val FOLLOW_ID = "u1:cosmere"

/**
 * An order made offline and the books and follow queued behind it (#962). The server refuses a book for an
 * order it has never heard of, and a refused op is a lost edit, so those ops wait for the order's own create
 * and share its fate if the server refuses it.
 */
class ReadingOrderOutboxWaitTest :
    FunSpec({
        test("a book isn't sent while its order's create is failing with a server error") {
            withRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.Server5xx(statusCode = 503))
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")

                val outcome = rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro"]
                // Only the create failed: a held book is no failure, and stays queued with its budget whole.
                outcome.retryableFailures shouldBe 1
                outcome.parkedFailures shouldBe 0
                outcome.terminalFailures shouldBe 0
                outcome.remainingDispatchable shouldBe 2
                rig.queued().map { it.failureCount } shouldContainExactly [1, 0]

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["create ro", "create ro", "add e1"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("a book isn't sent when the connection returns just after its order's create was parked") {
            withRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.NetworkUnavailable())
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["create ro"]
                rig.deadLetters().shouldBeEmpty()

                rig.queue.drain()
                rig.queued().shouldBeEmpty()
                rig.deadLetters().shouldBeEmpty()
            }
        }

        test("once the create succeeds, the order's books and follow go in the same wave") {
            withRig { rig ->
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.addBook("e2", "ro")
                rig.follow("ro")

                rig.queue.drain().sent shouldBe 4

                rig.server.calls shouldContainExactly ["create ro", "add e1", "add e2", "choose ro"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("removing, reordering and following all wait for the create") {
            withRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.Server5xx(statusCode = 503))
                rig.makeOrder("ro")
                rig.enqueue(OutboxChannels.ReadingOrderBooks, "e1", OpKind.Delete, ReadingOrderBookMutation.Remove("e1", "ro"))
                rig.reorder("ro", ["e2", "e1"])
                rig.follow("ro")

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro"]
                rig.queued().size shouldBe 4
            }
        }

        test("a book queued under an earlier clock than its order waits, then goes in the next wave") {
            withRig { rig ->
                rig.now = 2_000
                rig.makeOrder("ro")
                rig.now = 1_000
                rig.addBook("e1", "ro")

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["create ro"]
                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro", "add e1"]
                rig.deadLetters().shouldBeEmpty()
            }
        }

        test("a failing create holds back only its own order's ops") {
            withRig { rig ->
                rig.server.orders += "other"
                rig.server.createFailures += CreateFailure(TransportError.Server5xx(statusCode = 503))
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.addBook("x1", "other")
                rig.enqueue(
                    OutboxChannels.ReadingOrderFollows,
                    FOLLOW_ID,
                    OpKind.Upsert,
                    ReadingOrderFollowMutation.Choose("cosmere", ReadingOrderChoiceKind.PUBLICATION),
                )

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro", "add x1", "choose PUBLICATION"]
            }
        }

        test("a queued rename or delete of an order holds nothing back") {
            withRig { rig ->
                rig.server.orders += "ro"
                rig.enqueue(OutboxChannels.ReadingOrders, "ro", OpKind.Update, ReadingOrderMutation.Rename("New name"))
                rig.server.renameFailure = TransportError.Server5xx(statusCode = 503)
                rig.addBook("e1", "ro")

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["rename ro", "add e1"]
            }
        }

        test("an op whose payload can't be read is sent rather than held, so the sender can judge it") {
            withRig { rig ->
                rig.queue.enqueue(OutboxChannels.ReadingOrderBooks, "e1", OpKind.Create, "not json", OWNER)

                rig.queue.drain().retryableFailures shouldBe 1
            }
        }

        test("a refused create takes the order, its books and its follow with it, leaving one dead letter") {
            withRig { rig ->
                rig.server.createFailures += CreateFailure(ReadingOrderError.NameAlreadyExists())
                rig.server.follow = publicationFollow(revision = 3)
                rig.db.readingOrderDao().upsert(localOrder("ro"))
                rig.db.readingOrderBookDao().upsert(localEntry("e1", "ro"))
                rig.db.readingOrderBookDao().upsert(localEntry("e2", "ro"))
                rig.db.readingOrderFollowDao().upsert(localFollow("ro", revision = 3))
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.addBook("e2", "ro")
                rig.reorder("ro", ["e2", "e1"])
                rig.follow("ro")
                rig.enqueue(OutboxChannels.ReadingOrders, "ro", OpKind.Update, ReadingOrderMutation.Rename("Better name"))

                val outcome = rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro"]
                outcome.terminalFailures shouldBe 1
                outcome.remainingDispatchable shouldBe 0
                rig.deadLetters().map { it.domainName to it.opType } shouldContainExactly
                    [OutboxChannels.ReadingOrders.name to OpKind.Create.wire]
                rig.queue.pendingHeals().mapTo(mutableSetOf()) { it.entity } shouldBe
                    setOf(
                        SentEntityRef("reading_orders", "ro"),
                        SentEntityRef("reading_order_books", "e1"),
                        SentEntityRef("reading_order_books", "e2"),
                        SentEntityRef("reading_order_books", "ro"),
                        SentEntityRef("reading_order_follows", FOLLOW_ID),
                    )

                rig.reconciler.healOwed()

                rig.db
                    .readingOrderDao()
                    .findById("ro")
                    .shouldBeNull()
                rig.db
                    .readingOrderBookDao()
                    .observeLive()
                    .first()
                    .shouldBeEmpty()
                rig.db
                    .readingOrderFollowDao()
                    .findById(FOLLOW_ID)
                    .shouldNotBeNull()
                    .choice shouldBe "PUBLICATION"
                rig.queue.pendingHeals().shouldBeEmpty()
            }
        }

        test("a refused create withdraws nothing of another order") {
            withRig { rig ->
                rig.server.orders += "other"
                rig.server.createFailures += CreateFailure(ReadingOrderError.NameAlreadyExists())
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.addBook("x1", "other")

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro", "add x1"]
            }
        }

        test("the refusal and the withdrawal commit together or not at all") {
            withRig(wrapDao = ::RefusingEntryHeals) { rig ->
                rig.server.createFailures += CreateFailure(ReadingOrderError.NameAlreadyExists())
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")

                shouldThrow<IllegalStateException> { rig.queue.drain() }

                rig.deadLetters().shouldBeEmpty()
                rig.queued().map { it.entityId } shouldContainExactly ["ro", "e1"]
                rig.queue.pendingHeals().shouldBeEmpty()
            }
        }

        test("a create whose reply was lost keeps its books waiting, then sends them") {
            withRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.OutcomeUnknown(), landed = true)
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["create ro"]
                rig.queued().size shouldBe 2

                rig.queue.drain()
                rig.server.calls shouldContainExactly ["create ro", "create ro", "add e1"]
                rig.queued().shouldBeEmpty()
            }
        }

        test("a dead-lettered create that landed anyway still gets its books") {
            withRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.ContractMismatch(detail = "unreadable reply"), landed = true)
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro", "add e1"]
                rig.deadLetters().map { it.entityId } shouldContainExactly ["ro"]
            }
        }

        test("retrying a create that ran out of attempts holds its remaining books again") {
            withRig { rig ->
                repeat(MAX_RETRYABLE_ATTEMPTS + 2) {
                    rig.server.createFailures += CreateFailure(TransportError.Server5xx(statusCode = 503))
                }
                rig.makeOrder("ro")
                repeat(MAX_RETRYABLE_ATTEMPTS + 1) { rig.queue.drain() }
                rig.queue.retryOp(rig.deadLetters().single().clientOpId)
                rig.addBook("e1", "ro")
                rig.server.calls.clear()

                rig.queue.drain()

                rig.server.calls shouldContainExactly ["create ro"]
                rig.queued().size shouldBe 2
            }
        }

        test("an order made, filled and deleted offline drains clean") {
            withRig { rig ->
                rig.server.createFailures += CreateFailure(TransportError.NetworkUnavailable())
                rig.makeOrder("ro")
                rig.addBook("e1", "ro")
                rig.enqueue(OutboxChannels.ReadingOrders, "ro", OpKind.Delete, ReadingOrderMutation.Delete)

                repeat(3) { rig.queue.drain() }

                rig.server.calls shouldContainExactly ["create ro", "create ro", "add e1", "delete ro"]
                rig.queued().shouldBeEmpty()
                rig.deadLetters().shouldBeEmpty()
            }
        }
    })

private fun localOrder(id: String) =
    ReadingOrderEntity(id = id, seriesId = "cosmere", name = "Mine", createdBy = OWNER, createdAt = 1, updatedAt = 1)

private fun localEntry(
    id: String,
    orderId: String,
) = ReadingOrderBookEntity(readingOrderId = orderId, bookId = "book-$id", syncId = id, position = 0, createdAt = 1)

private fun localFollow(
    orderId: String,
    revision: Long,
) = ReadingOrderFollowEntity(
    id = FOLLOW_ID,
    seriesId = "cosmere",
    choice = "ORDER",
    readingOrderId = orderId,
    revision = revision,
    createdAt = 1,
    updatedAt = 1,
)

private fun publicationFollow(revision: Long) =
    ReadingOrderFollowSyncPayload(
        id = FOLLOW_ID,
        seriesId = "cosmere",
        choice = ReadingOrderChoiceKind.PUBLICATION,
        readingOrderId = null,
        revision = revision,
        updatedAt = 1,
        createdAt = 1,
    )

/** One failed answer to a create; [landed] when the server stored the order all the same. */
private data class CreateFailure(
    val error: AppError,
    val landed: Boolean = false,
)

/** The server's reading-order rules that matter here: nothing can be put in, or follow, an order it doesn't have. */
private class OrderServer : CatchUp {
    val orders = mutableSetOf<String>()
    val createFailures = ArrayDeque<CreateFailure>()
    val calls = mutableListOf<String>()
    var renameFailure: AppError? = null
    var follow: ReadingOrderFollowSyncPayload? = null

    fun answer(op: PendingOperation): AppResult<Unit> =
        when (op.domainName) {
            OutboxChannels.ReadingOrders.name -> {
                answerOrder(op.entityId, contractJson.decodeFromString(ReadingOrderMutation.serializer(), op.payload))
            }

            OutboxChannels.ReadingOrderBooks.name -> {
                answerEntry(contractJson.decodeFromString(ReadingOrderBookMutation.serializer(), op.payload))
            }

            else -> {
                answerFollow(contractJson.decodeFromString(ReadingOrderFollowMutation.serializer(), op.payload))
            }
        }

    private fun answerOrder(
        id: String,
        mutation: ReadingOrderMutation,
    ): AppResult<Unit> =
        when (mutation) {
            is ReadingOrderMutation.Create -> {
                calls += "create $id"
                val failure = createFailures.removeFirstOrNull()
                if (failure == null || failure.landed) orders += id
                failure?.let { AppResult.Failure(it.error) } ?: AppResult.Success(Unit)
            }

            is ReadingOrderMutation.Rename -> {
                calls += "rename $id"
                renameFailure?.let { AppResult.Failure(it) } ?: ifKnown(id)
            }

            is ReadingOrderMutation.Delete -> {
                calls += "delete $id"
                orders -= id
                AppResult.Success(Unit)
            }
        }

    private fun answerEntry(mutation: ReadingOrderBookMutation): AppResult<Unit> =
        when (mutation) {
            is ReadingOrderBookMutation.Add -> {
                calls += "add ${mutation.entryId}"
                ifKnown(mutation.readingOrderId)
            }

            is ReadingOrderBookMutation.Remove -> {
                calls += "remove ${mutation.entryId}"
                ifKnown(mutation.readingOrderId)
            }

            is ReadingOrderBookMutation.Reorder -> {
                calls += "reorder ${mutation.readingOrderId}"
                ifKnown(mutation.readingOrderId)
            }
        }

    private fun answerFollow(mutation: ReadingOrderFollowMutation): AppResult<Unit> =
        when (mutation) {
            is ReadingOrderFollowMutation.Choose -> {
                val orderId = mutation.readingOrderId
                calls += "choose ${orderId ?: mutation.kind}"
                if (orderId == null || orderId in orders) {
                    AppResult.Success(Unit)
                } else {
                    AppResult.Failure(ReadingOrderError.ChoiceUnavailable())
                }
            }

            is ReadingOrderFollowMutation.Clear -> {
                calls += "clear"
                AppResult.Success(Unit)
            }
        }

    private fun ifKnown(orderId: String): AppResult<Unit> =
        if (orderId in orders) AppResult.Success(Unit) else AppResult.Failure(ReadingOrderError.NotFound())

    override suspend fun <T : Any> fetchTransient(
        handler: SyncDomainHandler<T>,
        fetch: TargetedFetch,
    ): AppResult<Set<String>> {
        val rows: List<SyncPayload> =
            when (handler.domainName) {
                OutboxChannels.ReadingOrders.name -> {
                    orders.map { ReadingOrderSyncPayload(it, "cosmere", "Mine", OWNER, revision = 5, updatedAt = 1, createdAt = 1) }
                }

                OutboxChannels.ReadingOrderFollows.name -> {
                    listOfNotNull(follow)
                }

                else -> {
                    []
                }
            }

        @Suppress("UNCHECKED_CAST")
        val typed = rows as List<T>
        typed.forEach { val _ = handler.onCatchUpItem(it, isTombstone = false) }
        return AppResult.Success(typed.mapTo(mutableSetOf(), handler::syncId))
    }

    override suspend fun <T : Any> catchUp(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpFromZero(handler: SyncDomainHandler<T>): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun catchUpAll(registry: ClientSyncDomainRegistry): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpTransient(handler: SyncDomainHandler<T>): AppResult<Set<String>> = AppResult.Success(emptySet())

    override suspend fun domains(): AppResult<List<String>> = AppResult.Success([])
}

/** A disk that fails while the withdrawn book's heal is being stored. */
private class RefusingEntryHeals(
    private val delegate: PendingOperationV2Dao,
) : PendingOperationV2Dao by delegate {
    override suspend fun requestHeal(heal: PendingHealEntity) {
        check(heal.domainName != OutboxChannels.ReadingOrderBooks.name) { "disk full" }
        delegate.requestHeal(heal)
    }
}

private class OrderRig(
    val db: ListenUpDatabase,
    wrapDao: (PendingOperationV2Dao) -> PendingOperationV2Dao,
) {
    var now = 1_000L
    val server = OrderServer()
    val queue =
        PendingOperationQueue(
            dao = wrapDao(db.pendingOperationV2Dao()),
            sender = { server.answer(it) },
            nowMillis = { now++ },
            transactionRunner = RoomTransactionRunner(db),
        )
    private val registry = ClientSyncDomainRegistry()
    val reconciler = DrainReconciler(queue, registry, server, Mutex())

    init {
        val _ = registerTestSyncDomains(db = db, registry = registry, inFlightOutbox = queue::hasQueuedOpFor)
    }

    suspend fun queued() = queue.observePendingOperations().first()

    suspend fun deadLetters() = queue.observeFailedOperations().first()

    suspend fun <T : Any> enqueue(
        channel: OutboxChannel<T>,
        key: String,
        op: OpKind,
        mutation: T,
    ) {
        val _ = queue.enqueue(channel, key, op, contractJson.encodeToString(channel.serializer, mutation), OWNER)
    }

    suspend fun makeOrder(id: String) =
        enqueue(OutboxChannels.ReadingOrders, id, OpKind.Create, ReadingOrderMutation.Create("cosmere", "Mine"))

    suspend fun addBook(
        entryId: String,
        orderId: String,
    ) = enqueue(
        OutboxChannels.ReadingOrderBooks,
        entryId,
        OpKind.Create,
        ReadingOrderBookMutation.Add(entryId, orderId, "book-$entryId"),
    )

    suspend fun reorder(
        orderId: String,
        entryIds: List<String>,
    ) = enqueue(OutboxChannels.ReadingOrderBooks, orderId, OpKind.Update, ReadingOrderBookMutation.Reorder(orderId, entryIds))

    suspend fun follow(orderId: String) =
        enqueue(
            OutboxChannels.ReadingOrderFollows,
            FOLLOW_ID,
            OpKind.Upsert,
            ReadingOrderFollowMutation.Choose("cosmere", ReadingOrderChoiceKind.ORDER, orderId),
        )
}

private fun withRig(
    wrapDao: (PendingOperationV2Dao) -> PendingOperationV2Dao = { it },
    block: suspend (OrderRig) -> Unit,
) = runTest {
    val db = createInMemoryTestDatabase()
    try {
        val rig = OrderRig(db, wrapDao)
        rig.queue.clearForUserChange(OWNER)
        block(rig)
    } finally {
        db.close()
    }
}
