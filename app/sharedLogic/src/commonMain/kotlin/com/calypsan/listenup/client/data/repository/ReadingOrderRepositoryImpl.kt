package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.ReadingOrderService
import com.calypsan.listenup.api.dto.ReadingOrderBookMutation
import com.calypsan.listenup.api.dto.ReadingOrderFollowMutation
import com.calypsan.listenup.api.dto.ReadingOrderMutation
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.getOrNull
import com.calypsan.listenup.api.result.mapSuspend
import com.calypsan.listenup.client.core.error.ErrorMapper
import com.calypsan.listenup.client.data.local.db.CollectionBookDao
import com.calypsan.listenup.client.data.local.db.PublicProfileDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderFollowDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderFollowEntity
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.OutboxBatch
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.domain.readingorder.ReadingOrderName
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Reading orders over the Room mirrors, every write going through [OfflineEditor]. Ids are minted here, so an
 * order and its entries can be made offline and keep their ids for good; a row the server hasn't acknowledged is
 * at revision 0.
 *
 * The reader's choice rides a coalescing channel: each op carries the series' whole terminal state, so only the
 * last one is worth sending.
 *
 * A choice's row id is "<userId>:<seriesId>", which the server computes the same way, so its echo lands on the
 * row written here. The row keeps the revision the server last gave it through every local write, a clear
 * included, so that echo is never mistaken for a stale one.
 */
internal class ReadingOrderRepositoryImpl(
    private val orderDao: ReadingOrderDao,
    private val entryDao: ReadingOrderBookDao,
    private val followDao: ReadingOrderFollowDao,
    private val publicProfileDao: PublicProfileDao,
    private val offlineEditor: OfflineEditor,
    private val authSession: AuthSession,
    private val collectionBookDao: CollectionBookDao,
    private val channel: RpcChannel<ReadingOrderService>,
) : ReadingOrderRepository {
    private val appScope: CoroutineScope,
    override fun observeReadingOrders(): Flow<ReadingOrders> =
        combine(
            flow = orderDao.observeLive(),
            flow2 = entryDao.observeLive(),
            flow3 = followDao.observeLive(),
            flow4 = observeDisplayNames(),
            flow5 = entryDao.observeLastChanges(),
        ) { orders, entries, follows, displayNames, lastChanges ->
            val entriesByOrder =
                entries.groupBy(
                    keySelector = { it.readingOrderId },
                    valueTransform = { ReadingOrderEntry(ReadingOrderEntryId(it.syncId), BookId(it.bookId)) },
                )
            val entriesChangedAt = lastChanges.associate { it.readingOrderId to it.changedAt }
            ReadingOrders(
                orders =
                    orders.map { order ->
                        ReadingOrder(
                            id = ReadingOrderId(order.id),
                            seriesId = SeriesId(order.seriesId),
                            name = order.name,
                            createdBy = order.createdBy,
                            makerName = displayNames[order.createdBy],
                            lastChangedAt = maxOf(order.updatedAt, entriesChangedAt[order.id] ?: 0),
                            entries = entriesByOrder[order.id].orEmpty(),
                        )
                    },
                choices = follows.associate { SeriesId(it.seriesId) to it.toChoice() },
            )
        }.flowOn(IODispatcher) // groups the whole library's entries: keep it off the collector (Main).
            // Room re-runs a query on any write to its table, whether or not a row it returns changed.
            .distinctUntilChanged()

    /** Display names by user id. A profile row also changes with every listening total, which no order shows. */
    private fun observeDisplayNames(): Flow<Map<String, String>> =
        publicProfileDao
            .observeAll()
            .map { profiles -> profiles.associate { it.id to it.displayName } }
            .distinctUntilChanged()

    override suspend fun choose(
        seriesId: SeriesId,
        choice: ReadingOrderChoice?,
    ): AppResult<Unit> {
        val userId =
            authSession.getUserId()
                ?: return AppResult.Failure(ErrorMapper.map(IllegalStateException("No signed-in user")))
        val followId = "$userId:${seriesId.value}"
        return offlineEditor.edit(
            channel = OutboxChannels.ReadingOrderFollows,
            entityId = followId,
            patch = choice.toMutation(seriesId),
            op = OpKind.Upsert,
            coalesce = true,
        ) {
            val now = currentEpochMilliseconds()
            if (choice == null) {
                followDao.clear(id = followId, now = now)
            } else {
                val existing = followDao.findById(followId)
                followDao.upsert(
                    ReadingOrderFollowEntity(
                        id = followId,
                        seriesId = seriesId.value,
                        choice = choice.kind.name,
                        readingOrderId = choice.readingOrderIdOrNull()?.value,
                        revision = existing?.revision ?: 0,
                        createdAt = existing?.createdAt ?: now,
                        updatedAt = now,
                        deletedAt = null,
                    ),
                )
            }
        }
    }

    override suspend fun create(
        seriesId: SeriesId,
        name: String,
    ): AppResult<ReadingOrderId> =
        offlineEditor.editTogether {
            checkedName(seriesId.value, name).mapSuspend { valid ->
                val id = ReadingOrderId(Uuid.random().toString())
                val now = currentEpochMilliseconds()
                orderDao.upsert(
                    ReadingOrderEntity(
                        id = id.value,
                        seriesId = seriesId.value,
                        name = valid,
                        createdBy = ownerUserId,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
                queue(
                    channel = OutboxChannels.ReadingOrders,
                    entityId = id.value,
                    patch = ReadingOrderMutation.Create(seriesId.value, valid),
                    op = OpKind.Create,
                )
                id
            }
        }

    override suspend fun rename(
        id: ReadingOrderId,
        name: String,
    ): AppResult<Unit> =
        editOrder(id) { order ->
            checkedName(order.seriesId, name, renaming = order.id).mapSuspend { valid ->
                if (valid == order.name) return@mapSuspend
                orderDao.upsert(order.copy(name = valid, updatedAt = currentEpochMilliseconds()))
                queue(
                    channel = OutboxChannels.ReadingOrders,
                    entityId = order.id,
                    patch = ReadingOrderMutation.Rename(valid),
                    coalesce = true,
                )
            }
        }

    /**
     * A follow still queued is replaced by a clear rather than dropped. The server may hold an earlier choice for
     *
     * Runs in [appScope]: it can wait long for a drain, and a reader who closes the screen meanwhile has still asked
     * for the order to go.
     * that series, which would come back; online, the delete would have cleared it along with the order.
     */
    override suspend fun delete(id: ReadingOrderId): AppResult<Unit> = appScope.async { deleteNow(id) }.await()

    private suspend fun deleteNow(id: ReadingOrderId): AppResult<Unit> {
        if (liveOrder(id) == null) return AppResult.Success(Unit)
        return offlineEditor.delete(OutboxChannels.ReadingOrders, id.value, ReadingOrderMutation.Delete) {
            val now = currentEpochMilliseconds()
            liveOrder(id)?.let { orderDao.softDelete(id = it.id, deletedAt = now, revision = it.revision) }
            entryDao.tombstoneAllOfOrder(id.value, now)
            followDao.liveForOrder(id.value).forEach { follow ->
                followDao.clear(id = follow.id, now = now)
                replaceQueued(
                    channel = OutboxChannels.ReadingOrderFollows,
                    entityId = follow.id,
                    patch = ReadingOrderFollowMutation.Clear(follow.seriesId),
                    op = OpKind.Upsert,
                )
            }
        }
    }

    override suspend fun addBooks(
        id: ReadingOrderId,
        bookIds: List<BookId>,
    ): AppResult<Int> =
        editOrder(id) { order ->
            refusalOfHeld(bookIds)?.let { return@editOrder it }
            val present = entryDao.liveForOrder(order.id).mapTo(HashSet()) { it.bookId }
            val added = bookIds.map { it.value }.distinct().filterNot { it in present }
            val firstPosition = (entryDao.maxPosition(order.id) ?: -1) + 1
            val now = currentEpochMilliseconds()
            added.forEachIndexed { index, bookId ->
                val _ = addEntry(orderId = order.id, bookId = bookId, position = firstPosition + index, now = now)
            }
            AppResult.Success(added.size)
        }

    /**
     * The server puts an added book last, so a reorder behind the add moves it. That names only the entries up to
     * the book: the server keeps whatever isn't named in its old order after them, so the rest, including entries
     * this reader can't see, is left alone. Naming so few, it must not coalesce away a fuller reorder still queued.
     */
    override suspend fun restoreBook(
        id: ReadingOrderId,
        bookId: BookId,
        index: Int,
    ): AppResult<Unit> =
        editOrder(id) { order ->
            val current = entryDao.liveForOrder(order.id)
            if (current.any { it.bookId == bookId.value }) return@editOrder AppResult.Success(Unit)
            refusalOfHeld([bookId])?.let { return@editOrder it }
            val restored =
                addEntry(
                    orderId = order.id,
                    bookId = bookId.value,
                    position = (entryDao.maxPosition(order.id) ?: -1) + 1,
                    now = currentEpochMilliseconds(),
                )
            if (index < current.size) {
                val upToBook = current.take(index.coerceAtLeast(0)) + restored
                renumber(upToBook + current.drop(upToBook.size - 1))
                queue(
                    channel = OutboxChannels.ReadingOrderBooks,
                    entityId = order.id,
                    patch = ReadingOrderBookMutation.Reorder(order.id, upToBook.map { it.syncId }),
                )
            }
            AppResult.Success(Unit)
        }

    override suspend fun removeEntry(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> =
        editOrder(id) { order ->
            val entry = entryDao.findById(entryId.value)
            if (entry != null && entry.readingOrderId == order.id && entry.deletedAt == null) {
                entryDao.tombstoneBySyncId(entry.syncId, currentEpochMilliseconds(), entry.revision)
                queue(
                    channel = OutboxChannels.ReadingOrderBooks,
                    entityId = entry.syncId,
                    patch = ReadingOrderBookMutation.Remove(entry.syncId, order.id),
                    op = OpKind.Delete,
                )
            }
            AppResult.Success(Unit)
        }

    /**
     * Keyed by the order, so a run of drags offline leaves one op. The local sequence follows the server's rule,
     * listed entries first. No entry column records a move, so the order's own row is what says it changed, here at
     * once and on other devices when the server moves it too.
     */
    override suspend fun reorder(
        id: ReadingOrderId,
        orderedEntryIds: List<ReadingOrderEntryId>,
    ): AppResult<Unit> =
        editOrder(id) { order ->
            val current = entryDao.liveForOrder(order.id)
            val byId = current.associateBy { it.syncId }
            val listed = orderedEntryIds.distinct().mapNotNull { byId[it.value] }
            val rearranged = listed + (current - listed.toSet())
            if (rearranged != current) {
                renumber(rearranged)
                orderDao.upsert(order.copy(updatedAt = currentEpochMilliseconds()))
                queue(
                    channel = OutboxChannels.ReadingOrderBooks,
                    entityId = order.id,
                    patch = ReadingOrderBookMutation.Reorder(order.id, listed.map { it.syncId }),
                    coalesce = true,
                )
            }
            AppResult.Success(Unit)
        }

    override suspend fun followerCount(id: ReadingOrderId): Int? =
        channel.call(idempotent = true) { it.followerCount(id) }.getOrNull()

    /** Runs [edit] on the live order [id] in one transaction, or fails with NotFound when it is gone. */
    private suspend fun <R> editOrder(
        id: ReadingOrderId,
        edit: suspend OutboxBatch.(ReadingOrderEntity) -> AppResult<R>,
    ): AppResult<R> =
        offlineEditor.editTogether {
            liveOrder(id)?.let { edit(it) }
                ?: AppResult.Failure(ReadingOrderError.NotFound(debugInfo = "order=${id.value}"))
        }

    /** A refusal naming those of [bookIds] that are held for review, or null when none is. */
    private suspend fun refusalOfHeld(bookIds: List<BookId>): AppResult.Failure? {
        val held = collectionBookDao.heldBookIds().toSet()
        val refused = bookIds.filter { it.value in held }
        if (refused.isEmpty()) return null
        return AppResult.Failure(BookError.HeldForReview(debugInfo = "held=${refused.joinToString { it.value }}"))
    }

    /** Puts [bookId] in the order as a new entry the server hasn't acknowledged, and queues its add. */
    private suspend fun OutboxBatch.addEntry(
        orderId: String,
        bookId: String,
        position: Int,
        now: Long,
    ): ReadingOrderBookEntity {
        val entry =
            ReadingOrderBookEntity(
                readingOrderId = orderId,
                bookId = bookId,
                syncId = Uuid.random().toString(),
                position = position,
                createdAt = now,
            )
        entryDao.upsert(entry)
        queue(
            channel = OutboxChannels.ReadingOrderBooks,
            entityId = entry.syncId,
            patch = ReadingOrderBookMutation.Add(entry.syncId, orderId, bookId),
            op = OpKind.Create,
        )
        return entry
    }

    /** Stores [entries] in this sequence, writing only those that move. */
    private suspend fun renumber(entries: List<ReadingOrderBookEntity>) {
        entries.forEachIndexed { position, entry ->
            if (entry.position != position) entryDao.upsert(entry.copy(position = position))
        }
    }

    private suspend fun liveOrder(id: ReadingOrderId): ReadingOrderEntity? =
        orderDao.findById(id.value)?.takeIf { it.deletedAt == null }

    /** [raw] as it will be stored, when it is valid and no live order on [seriesId] but [renaming] has it. */
    private suspend fun checkedName(
        seriesId: String,
        raw: String,
        renaming: String? = null,
    ): AppResult<String> {
        val name = ReadingOrderName.validate(raw) ?: return AppResult.Failure(ReadingOrderError.InvalidName())
        val key = ReadingOrderName.normalize(name)
        val isTaken =
            orderDao.liveForSeries(seriesId).any { it.id != renaming && ReadingOrderName.normalize(it.name) == key }
        return if (isTaken) AppResult.Failure(ReadingOrderError.NameAlreadyExists()) else AppResult.Success(name)
    }
}

private fun ReadingOrderChoice?.toMutation(seriesId: SeriesId): ReadingOrderFollowMutation =
    if (this == null) {
        ReadingOrderFollowMutation.Clear(seriesId.value)
    } else {
        ReadingOrderFollowMutation.Choose(seriesId.value, kind, readingOrderIdOrNull()?.value)
    }

/** A kind this build doesn't know can only come from a newer server; it reads as Series order. */
private fun ReadingOrderFollowEntity.toChoice(): ReadingOrderChoice =
    ReadingOrderChoice.from(
        kind = ReadingOrderChoiceKind.entries.firstOrNull { it.name == choice } ?: ReadingOrderChoiceKind.SERIES,
        readingOrderId = readingOrderId?.let(::ReadingOrderId),
    )
