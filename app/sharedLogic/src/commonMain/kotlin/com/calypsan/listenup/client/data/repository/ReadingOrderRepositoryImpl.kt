package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.ReadingOrderService
import com.calypsan.listenup.api.dto.ReadingOrderFollowMutation
import com.calypsan.listenup.api.dto.ReadingOrderMutation
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.getOrNull
import com.calypsan.listenup.api.result.mapSuspend
import com.calypsan.listenup.client.core.error.ErrorMapper
import com.calypsan.listenup.client.data.local.db.PlaybackPositionDao
import com.calypsan.listenup.client.data.local.db.PublicProfileDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderFollowDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderFollowEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartDao
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.readingorder.BookReadingState
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.ReadingOrderParts
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.domain.readingorder.ReadingOrderName
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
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
    private val partDao: ReadingOrderPartDao,
    private val followDao: ReadingOrderFollowDao,
    private val publicProfileDao: PublicProfileDao,
    private val playbackPositionDao: PlaybackPositionDao,
    private val offlineEditor: OfflineEditor,
    private val edits: ReadingOrderEdits,
    private val parts: ReadingOrderParts,
    private val authSession: AuthSession,
    private val channel: RpcChannel<ReadingOrderService>,
    private val appScope: CoroutineScope,
) : ReadingOrderRepository,
    ReadingOrderParts by parts {
    override fun observeReadingOrders(): Flow<ReadingOrders> =
        combine(
            flow = orderDao.observeLive(),
            flow2 = observeContents(),
            flow3 = followDao.observeLive(),
            flow4 = observeDisplayNames(),
        ) { orders, contents, follows, displayNames ->
            ReadingOrders(
                orders =
                    orders.map { order ->
                        ReadingOrder(
                            id = ReadingOrderId(order.id),
                            seriesId = SeriesId(order.seriesId),
                            name = order.name,
                            createdBy = order.createdBy,
                            makerName = displayNames[order.createdBy],
                            lastChangedAt = order.updatedAt,
                            entries = contents.entriesByOrder[order.id].orEmpty(),
                        )
                    },
                choices = follows.toChoices(),
                readableBooks = contents.readableBooks,
            )
        }.flowOn(IODispatcher) // groups the whole library's entries: keep it off the collector (Main).
            // Room re-runs a query on any write to its table, whether or not a row it returns changed.
            .distinctUntilChanged()

    /** What is in every order, whole books and parts in their one sequence. */
    private fun observeContents(): Flow<OrderContents> =
        combine(
            flow = entryDao.observeLive(),
            flow2 = partDao.observeLive(),
            flow3 = orderDao.observeReadableBooks().distinctUntilChanged(),
            flow4 = edits.observeTakesGuests(),
        ) { books, parts, readable, takesGuests ->
            val durations = readable.associate { it.bookId to it.durationMs }
            val placed =
                books.map { PlacedEntry(it.readingOrderId, it.position, it.toEntry()) } +
                    parts.map { part ->
                        val entry = part.toEntry(bookDurationMs = durations[BookId(part.bookId)])
                        PlacedEntry(part.readingOrderId, part.position, entry)
                    }
            OrderContents(
                entriesByOrder =
                    placed
                        .sortedWith(compareBy({ it.position }, { it.entry.id.value }))
                        .groupBy(keySelector = { it.orderId }, valueTransform = { it.entry }),
                readableBooks = if (takesGuests) durations.keys else emptySet(),
            )
        }

    override fun observeChoices(): Flow<Map<SeriesId, ReadingOrderChoice>> =
        followDao.observeLive().map { it.toChoices() }.distinctUntilChanged()

    override fun observeReadingStates(bookIds: Set<BookId>): Flow<Map<BookId, BookReadingState>> =
        playbackPositionDao
            .observeReadingProgress(bookIds.toList())
            .map { rows ->
                rows.associate { row -> row.bookId to row.toReadingState() }
            }.distinctUntilChanged()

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
        // An order that can never be filled is of no use, and everyone would see it.
        edits.refusalOfBooks() ?: offlineEditor.editTogether {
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
        edits.editOrder(id) { order ->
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
     * that series, which would come back; online, the delete would have cleared it along with the order.
     *
     * Runs in [appScope]: it can wait long for a drain, and a reader who closes the screen meanwhile has still asked
     * for the order to go.
     */
    override suspend fun delete(id: ReadingOrderId): AppResult<Unit> = appScope.async { deleteNow(id) }.await()

    private suspend fun deleteNow(id: ReadingOrderId): AppResult<Unit> {
        if (edits.liveOrder(id) == null) return AppResult.Success(Unit)
        return offlineEditor.delete(OutboxChannels.ReadingOrders, id.value, ReadingOrderMutation.Delete) {
            val order = edits.liveOrder(id) ?: return@delete false
            val now = currentEpochMilliseconds()
            orderDao.softDelete(id = order.id, deletedAt = now, revision = order.revision)
            entryDao.tombstoneAllOfOrder(id.value, now)
            // What the reader said about the parts goes nowhere: the server has no such part once the order is gone.
            partDao.everyPartOf(id.value).forEach { part ->
                withdraw(OutboxChannels.ReadingOrderPartMarks, "$ownerUserId:${part.id}", OpKind.Upsert)
            }
            partDao.forgetUnsentMarksOf(id.value)
            partDao.tombstoneAllOfOrder(id.value, now)
            followDao.liveForOrder(id.value).forEach { follow ->
                followDao.clear(id = follow.id, now = now)
                replaceQueued(
                    channel = OutboxChannels.ReadingOrderFollows,
                    entityId = follow.id,
                    patch = ReadingOrderFollowMutation.Clear(follow.seriesId),
                    op = OpKind.Upsert,
                )
            }
            true
        }
    }

    override suspend fun addBooks(
        id: ReadingOrderId,
        bookIds: List<BookId>,
    ): AppResult<Int> =
        edits.editBooks(id) { order ->
            edits.refusalOfHeld(bookIds)?.let { return@editBooks it }
            val present = entryDao.liveForOrder(order.id).mapTo(HashSet()) { it.bookId }
            val added = bookIds.filterNot { it.value in present }.distinct()
            edits.refusalOfGuests(order, added)?.let { return@editBooks it }
            val firstPosition = edits.nextPosition(order.id)
            val now = currentEpochMilliseconds()
            with(edits) {
                added.forEachIndexed { index, bookId ->
                    val _ =
                        addBook(orderId = order.id, bookId = bookId.value, position = firstPosition + index, now = now)
                }
            }
            if (added.isNotEmpty()) edits.markChanged(order)
            AppResult.Success(added.size)
        }

    /** The server puts an added book last, so a reorder behind the add moves it. */
    override suspend fun restoreBook(
        id: ReadingOrderId,
        bookId: BookId,
        after: ReadingOrderEntryId?,
    ): AppResult<Unit> =
        edits.editBooks(id) { order ->
            val current = edits.entriesOf(order.id)
            if (current.any { !it.isPart && it.bookId == bookId.value }) return@editBooks AppResult.Success(Unit)
            edits.refusalOfHeld([bookId])?.let { return@editBooks it }
            edits.refusalOfGuests(order, [bookId])?.let { return@editBooks it }
            with(edits) {
                val restored =
                    addBook(
                        orderId = order.id,
                        bookId = bookId.value,
                        position = nextPosition(order.id),
                        now = currentEpochMilliseconds(),
                    )
                moveBehind(order = order, current = current, restored = restored, after = after?.value)
            }
            edits.markChanged(order)
            AppResult.Success(Unit)
        }

    override suspend fun removeEntry(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> =
        edits.editBooks(id) { order ->
            val entry = edits.entriesOf(order.id).firstOrNull { it.id == entryId.value }
            if (entry != null) {
                with(edits) { remove(order.id, entry) }
                edits.markChanged(order)
            }
            AppResult.Success(Unit)
        }

    override suspend fun reorder(
        id: ReadingOrderId,
        orderedEntryIds: List<ReadingOrderEntryId>,
    ): AppResult<Unit> =
        edits.editBooks(id) { order ->
            val isMoved =
                with(edits) {
                    rearrange(
                        order = order,
                        current = entriesOf(order.id),
                        requested = orderedEntryIds.map { it.value },
                    )
                }
            if (isMoved) edits.markChanged(order)
            AppResult.Success(Unit)
        }

    override suspend fun followerCount(id: ReadingOrderId): Int? =
        channel.call(idempotent = true) { it.followerCount(id) }.getOrNull()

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

private fun List<ReadingOrderFollowEntity>.toChoices(): Map<SeriesId, ReadingOrderChoice> =
    associate { SeriesId(it.seriesId) to it.toChoice() }

/** A kind this build doesn't know can only come from a newer server; it reads as Series order. */
private fun ReadingOrderFollowEntity.toChoice(): ReadingOrderChoice =
    ReadingOrderChoice.from(
        kind = ReadingOrderChoiceKind.entries.firstOrNull { it.name == choice } ?: ReadingOrderChoiceKind.SERIES,
        readingOrderId = readingOrderId?.let(::ReadingOrderId),
    )

/** What is in the orders, by order id, and [ReadingOrders.readableBooks]. */
private data class OrderContents(
    val entriesByOrder: Map<String, List<ReadingOrderEntry>>,
    val readableBooks: Set<BookId>,
)

private data class PlacedEntry(
    val orderId: String,
    val position: Int,
    val entry: ReadingOrderEntry,
)

private fun ReadingOrderBookEntity.toEntry() = ReadingOrderEntry.WholeBook(ReadingOrderEntryId(syncId), BookId(bookId))
