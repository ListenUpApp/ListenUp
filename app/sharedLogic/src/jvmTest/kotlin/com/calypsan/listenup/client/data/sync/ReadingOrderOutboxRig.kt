package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.ReadingOrderBookMutation
import com.calypsan.listenup.api.dto.ReadingOrderFollowMutation
import com.calypsan.listenup.api.dto.ReadingOrderMutation
import com.calypsan.listenup.api.dto.ReadingOrderPartMarkMutation
import com.calypsan.listenup.api.dto.ReadingOrderPartMutation
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ReadingOrderBookSyncPayload
import com.calypsan.listenup.api.sync.ReadingOrderFollowSyncPayload
import com.calypsan.listenup.api.sync.ReadingOrderSyncPayload
import com.calypsan.listenup.api.sync.SyncPayload
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PendingOperationV2Dao
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderFollowEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.data.sync.testing.registerTestSyncDomains
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest

/** The signed-in user every rig op belongs to. */
internal const val RIG_USER = "u1"

/** The outbox key and wire id of [RIG_USER]'s choice on the Cosmere. */
internal const val COSMERE_FOLLOW_ID = "u1:cosmere"

internal fun unsentOrder(id: String) =
    ReadingOrderEntity(id = id, seriesId = "cosmere", name = "Mine", createdBy = RIG_USER, createdAt = 1, updatedAt = 1)

internal fun unsentEntry(
    id: String,
    orderId: String,
) = ReadingOrderBookEntity(readingOrderId = orderId, bookId = "book-$id", syncId = id, position = 0, createdAt = 1)

internal fun followOfOrder(
    orderId: String,
    revision: Long,
) = ReadingOrderFollowEntity(
    id = COSMERE_FOLLOW_ID,
    seriesId = "cosmere",
    choice = "ORDER",
    readingOrderId = orderId,
    revision = revision,
    createdAt = 1,
    updatedAt = 1,
)

/** A part of one chapter. */
internal fun rigPart(entryId: String): ReadingOrderPart {
    val only = ReadingOrderPartChapter(number = 1, title = "One", startMs = 0)
    return ReadingOrderPart(BookId("book-$entryId"), name = "Part $entryId", first = only, last = only)
}

internal fun unsentPart(
    id: String,
    orderId: String,
    revision: Long = 0,
) = ReadingOrderPartEntity(
    id = id,
    readingOrderId = orderId,
    bookId = "book-$id",
    position = 0,
    name = "Part $id",
    firstNumber = 1,
    firstTitle = "One",
    firstStartMs = 0,
    lastNumber = 1,
    lastTitle = "One",
    lastStartMs = 0,
    endMs = 1_000,
    revision = revision,
    createdAt = 1,
)

private fun serverEntry(mutation: ReadingOrderBookMutation.Add) =
    ReadingOrderBookSyncPayload(
        id = mutation.entryId,
        readingOrderId = mutation.readingOrderId,
        bookId = mutation.bookId,
        position = 0,
        revision = 5,
        updatedAt = 1,
        createdAt = 1,
    )

private fun serverFollow(
    mutation: ReadingOrderFollowMutation.Choose,
    revision: Long,
) = ReadingOrderFollowSyncPayload(
    id = COSMERE_FOLLOW_ID,
    seriesId = mutation.seriesId,
    choice = mutation.kind,
    readingOrderId = mutation.readingOrderId,
    revision = revision,
    updatedAt = 1,
    createdAt = 1,
)

internal fun publicationFollow(revision: Long) =
    ReadingOrderFollowSyncPayload(
        id = COSMERE_FOLLOW_ID,
        seriesId = "cosmere",
        choice = ReadingOrderChoiceKind.PUBLICATION,
        readingOrderId = null,
        revision = revision,
        updatedAt = 1,
        createdAt = 1,
    )

/** One failed answer to a create; [landed] when the server stored the order all the same. */
internal data class CreateFailure(
    val error: AppError,
    val landed: Boolean = false,
)

/** The server's reading-order rules that matter here: nothing can be put in, or follow, an order it doesn't have. */
internal class OrderServer : CatchUp {
    val orders = mutableSetOf<String>()
    val createFailures = ArrayDeque<CreateFailure>()
    val calls = mutableListOf<String>()

    /** The error each of these [calls] gets the first time it comes. Only those about an order's entries. */
    val entryFailures = mutableMapOf<String, AppError>()
    var renameFailure: AppError? = null
    var deleteFailure: AppError? = null
    var follow: ReadingOrderFollowSyncPayload? = null
    private val entries = mutableMapOf<String, ReadingOrderBookSyncPayload>()

    /** The parts in an order. */
    val parts = mutableSetOf<String>()

    fun answer(op: PendingOperation): AppResult<Unit> =
        when (op.domainName) {
            OutboxChannels.ReadingOrders.name -> {
                answerOrder(op.entityId, contractJson.decodeFromString(ReadingOrderMutation.serializer(), op.payload))
            }

            OutboxChannels.ReadingOrderBooks.name -> {
                answerEntry(contractJson.decodeFromString(ReadingOrderBookMutation.serializer(), op.payload))
            }

            OutboxChannels.ReadingOrderParts.name -> {
                answerPart(contractJson.decodeFromString(ReadingOrderPartMutation.serializer(), op.payload))
            }

            OutboxChannels.ReadingOrderPartMarks.name -> {
                answerMark(contractJson.decodeFromString(ReadingOrderPartMarkMutation.serializer(), op.payload))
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
                if (deleteFailure == null) orders -= id
                deleteFailure?.let { AppResult.Failure(it) } ?: AppResult.Success(Unit)
            }
        }

    private fun answerEntry(mutation: ReadingOrderBookMutation): AppResult<Unit> {
        val [call, orderId] =
            when (mutation) {
                is ReadingOrderBookMutation.Add -> "add ${mutation.entryId}" to mutation.readingOrderId
                is ReadingOrderBookMutation.Remove -> "remove ${mutation.entryId}" to mutation.readingOrderId
                is ReadingOrderBookMutation.Reorder -> "reorder ${mutation.readingOrderId}" to mutation.readingOrderId
            }
        calls += call
        entryFailures.remove(call)?.let { return AppResult.Failure(it) }
        if (mutation is ReadingOrderBookMutation.Add &&
            orderId in orders
        ) {
            entries[mutation.entryId] = serverEntry(mutation)
        }
        return ifKnown(orderId)
    }

    private fun answerPart(mutation: ReadingOrderPartMutation): AppResult<Unit> {
        val id = mutation.entryId
        val call =
            when (mutation) {
                is ReadingOrderPartMutation.Add -> "add part $id"
                is ReadingOrderPartMutation.Change -> "change part $id"
                is ReadingOrderPartMutation.Remove -> "remove part $id"
                is ReadingOrderPartMutation.Restore -> "restore part $id"
            }
        calls += call
        entryFailures.remove(call)?.let { return AppResult.Failure(it) }
        if (mutation.readingOrderId !in orders) return AppResult.Failure(ReadingOrderError.NotFound())
        when (mutation) {
            is ReadingOrderPartMutation.Add, is ReadingOrderPartMutation.Restore -> {
                parts += id
            }

            is ReadingOrderPartMutation.Remove -> {
                parts -= id
            }

            is ReadingOrderPartMutation.Change -> {}
        }
        return AppResult.Success(Unit)
    }

    private fun answerMark(mutation: ReadingOrderPartMarkMutation): AppResult<Unit> {
        calls += "mark ${mutation.entryId}"
        return if (mutation.entryId in
            parts
        ) {
            AppResult.Success(Unit)
        } else {
            AppResult.Failure(ReadingOrderError.NotFound())
        }
    }

    private fun answerFollow(mutation: ReadingOrderFollowMutation): AppResult<Unit> =
        when (mutation) {
            is ReadingOrderFollowMutation.Choose -> {
                val orderId = mutation.readingOrderId
                calls += "choose ${orderId ?: mutation.kind}"
                if (orderId == null || orderId in orders) {
                    follow = serverFollow(mutation, revision = (follow?.revision ?: 0) + 1)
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
                    orders.map { id ->
                        ReadingOrderSyncPayload(
                            id,
                            "cosmere",
                            "Mine",
                            RIG_USER,
                            revision = 5,
                            updatedAt = 1,
                            createdAt = 1,
                        )
                    }
                }

                OutboxChannels.ReadingOrderFollows.name -> {
                    listOfNotNull(follow)
                }

                OutboxChannels.ReadingOrderBooks.name -> {
                    entries.values.filter { it.isServedBy(fetch) }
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

    override suspend fun <T : Any> catchUpFromZero(handler: SyncDomainHandler<T>): AppResult<Unit> =
        AppResult.Success(Unit)

    override suspend fun catchUpAll(registry: ClientSyncDomainRegistry): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun <T : Any> catchUpTransient(handler: SyncDomainHandler<T>): AppResult<Set<String>> =
        AppResult.Success(emptySet())

    override suspend fun domains(): AppResult<List<String>> = AppResult.Success([])
}

private fun ReadingOrderBookSyncPayload.isServedBy(fetch: TargetedFetch): Boolean =
    when (fetch) {
        is TargetedFetch.ByIds -> id in fetch.ids
        is TargetedFetch.ByBookIds -> bookId in fetch.bookIds
        is TargetedFetch.ByCollectionIds -> false
        is TargetedFetch.WholeDomain -> true
    }

/** The production queue and heal over real Room, against [OrderServer]. */
internal class OrderRig(
    val db: ListenUpDatabase,
    wrapDao: (PendingOperationV2Dao) -> PendingOperationV2Dao,
    retrySchedule: RetrySchedule = noWaits,
) {
    var now = 1_000L
    val server = OrderServer()

    /** Runs while an op is on its way, before the server answers it. */
    var whileSending: suspend (PendingOperation) -> Unit = {}
    val queue =
        PendingOperationQueue(
            dao = wrapDao(db.pendingOperationV2Dao()),
            sender = { op ->
                whileSending(op)
                server.answer(op)
            },
            nowMillis = { now++ },
            transactionRunner = RoomTransactionRunner(db),
            retrySchedule = retrySchedule,
        )
    private val registry = ClientSyncDomainRegistry()
    val reconciler = DrainReconciler(queue, registry, server, Mutex())

    init {
        val _ = registerTestSyncDomains(db = db, registry = registry, inFlightOutbox = queue::hasQueuedOpFor)
    }

    suspend fun queued() = queue.observePendingOperations().first()

    suspend fun deadLetters() = queue.observeFailedOperations().first()

    /** The row [clientOpId] in whatever state it is, or null once it has left the table. */
    suspend fun row(clientOpId: String) = db.pendingOperationV2Dao().get(clientOpId)

    /** One wave as the engine runs it: drain, then re-read what was sent. */
    suspend fun wave() = reconciler.reconcileSentEntities(queue.drain().sentEntities)

    @IgnorableReturnValue
    suspend fun <T : Any> enqueue(
        channel: OutboxChannel<T>,
        key: String,
        op: OpKind,
        mutation: T,
        coalesce: Boolean = false,
    ): String =
        queue.enqueue(
            channel = channel,
            entityId = key,
            op = op,
            payload = contractJson.encodeToString(channel.serializer, mutation),
            ownerUserId = RIG_USER,
            coalesce = coalesce,
        )

    @IgnorableReturnValue
    suspend fun makeOrder(id: String) =
        enqueue(OutboxChannels.ReadingOrders, id, OpKind.Create, ReadingOrderMutation.Create("cosmere", "Mine"))

    @IgnorableReturnValue
    suspend fun addBook(
        entryId: String,
        orderId: String,
    ) = enqueue(
        OutboxChannels.ReadingOrderBooks,
        entryId,
        OpKind.Create,
        ReadingOrderBookMutation.Add(entryId, orderId, "book-$entryId"),
    )

    @IgnorableReturnValue
    suspend fun removeBook(
        entryId: String,
        orderId: String,
        replacedBy: List<String> = [],
    ) = enqueue(
        OutboxChannels.ReadingOrderBooks,
        entryId,
        OpKind.Delete,
        ReadingOrderBookMutation.Remove(entryId, orderId, replacedBy),
    )

    @IgnorableReturnValue
    suspend fun reorder(
        orderId: String,
        entryIds: List<String>,
    ) = enqueue(
        OutboxChannels.ReadingOrderBooks,
        orderId,
        OpKind.Update,
        ReadingOrderBookMutation.Reorder(orderId, entryIds),
    )

    @IgnorableReturnValue
    suspend fun addPart(
        entryId: String,
        orderId: String,
    ) = enqueue(
        OutboxChannels.ReadingOrderParts,
        entryId,
        OpKind.Create,
        ReadingOrderPartMutation.Add(entryId, orderId, rigPart(entryId)),
    )

    @IgnorableReturnValue
    suspend fun removePart(
        entryId: String,
        orderId: String,
    ) = enqueue(
        OutboxChannels.ReadingOrderParts,
        entryId,
        OpKind.Delete,
        ReadingOrderPartMutation.Remove(entryId, orderId),
    )

    @IgnorableReturnValue
    suspend fun restorePart(
        entryId: String,
        orderId: String,
    ) = enqueue(
        OutboxChannels.ReadingOrderParts,
        entryId,
        OpKind.Upsert,
        ReadingOrderPartMutation.Restore(entryId, orderId),
    )

    @IgnorableReturnValue
    suspend fun markPart(entryId: String) =
        enqueue(
            OutboxChannels.ReadingOrderPartMarks,
            "$RIG_USER:$entryId",
            OpKind.Upsert,
            ReadingOrderPartMarkMutation(entryId, finishedAt = 5),
        )

    @IgnorableReturnValue
    suspend fun follow(orderId: String) =
        enqueue(
            OutboxChannels.ReadingOrderFollows,
            COSMERE_FOLLOW_ID,
            OpKind.Upsert,
            ReadingOrderFollowMutation.Choose("cosmere", ReadingOrderChoiceKind.ORDER, orderId),
        )
}

internal fun withOrderRig(
    wrapDao: (PendingOperationV2Dao) -> PendingOperationV2Dao = { it },
    retrySchedule: RetrySchedule = noWaits,
    block: suspend (OrderRig) -> Unit,
) = runTest {
    val db = createInMemoryTestDatabase()
    try {
        val rig = OrderRig(db, wrapDao, retrySchedule)
        rig.queue.clearForUserChange(RIG_USER)
        block(rig)
    } finally {
        db.close()
    }
}
