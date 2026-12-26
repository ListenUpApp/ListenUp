package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.ReadingOrderBookMutation
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.dto.ReadingOrderPartMutation
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.connection.refusalOf
import com.calypsan.listenup.client.data.local.db.CollectionBookDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartEntity
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.OutboxBatch
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.domain.readingorder.ReadingOrderArrangement
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow

/** One live entry of an order, whichever of the two tables it is in: whole books and parts share one sequence. */
internal data class StoredEntry(
    val id: String,
    val bookId: String,
    val position: Int,
    val isPart: Boolean,
)

/** The steps every edit of what is in a reading order is made of. They run inside [editOrder]'s one transaction. */
internal class ReadingOrderEdits(
    private val orderDao: ReadingOrderDao,
    private val entryDao: ReadingOrderBookDao,
    private val partDao: ReadingOrderPartDao,
    private val collectionBookDao: CollectionBookDao,
    private val offlineEditor: OfflineEditor,
    private val serverSupport: ServerSupport,
) {
    /** Runs [edit] on the live order [id] in one transaction, or fails with NotFound when it is gone. */
    suspend fun <R> editOrder(
        id: ReadingOrderId,
        edit: suspend OutboxBatch.(ReadingOrderEntity) -> AppResult<R>,
    ): AppResult<R> =
        offlineEditor.editTogether {
            liveOrder(id)?.let { edit(it) }
                ?: AppResult.Failure(ReadingOrderError.NotFound(debugInfo = "order=${id.value}"))
        }

    /** [editOrder] for changing which books are in the order, or their sequence: refused where the server can't. */
    suspend fun <R> editBooks(
        id: ReadingOrderId,
        edit: suspend OutboxBatch.(ReadingOrderEntity) -> AppResult<R>,
    ): AppResult<R> = refusalOfBooks() ?: editOrder(id, edit)

    /** The refusal to put books in any order, or null where the server takes them. */
    fun refusalOfBooks(): AppResult.Failure? =
        if (serverSupport.supports(ServerFeature.EDIT_READING_ORDER)) {
            null
        } else {
            serverSupport.refusalOf(ServerFeature.EDIT_READING_ORDER)
        }

    suspend fun liveOrder(id: ReadingOrderId): ReadingOrderEntity? =
        orderDao.findById(id.value)?.takeIf { it.deletedAt == null }

    /** A refusal naming those of [bookIds] that are held for review, or null when none is. */
    suspend fun refusalOfHeld(bookIds: List<BookId>): AppResult.Failure? {
        val held = collectionBookDao.heldBookIds().toSet()
        val refused = bookIds.filter { it.value in held }
        if (refused.isEmpty()) return null
        return AppResult.Failure(BookError.HeldForReview(debugInfo = "held=${refused.joinToString { it.value }}"))
    }

    /**
     * The refusal when any of [bookIds] is from outside the series [order] was made for, and the server takes no such
     * book; null when they can all be added. The call that adds one is the same as for any other book, so nothing else
     * would stop it here.
     */
    suspend fun refusalOfGuests(
        order: ReadingOrderEntity,
        bookIds: List<BookId>,
    ): AppResult.Failure? {
        if (serverSupport.supports(ServerFeature.READING_ORDER_GUESTS)) return null
        val ids = bookIds.map { it.value }
        val ofSeries = orderDao.booksOfSeries(order.seriesId, ids).toSet()
        return if (ids.all { it in ofSeries }) null else serverSupport.refusalOf(ServerFeature.READING_ORDER_GUESTS)
    }

    /**
     * Whether a book from outside an order's series counts in it: only where the server takes such books. Anywhere else
     * one that has left the series shows nowhere and takes no number.
     */
    fun observeTakesGuests(): Flow<Boolean> = serverSupport.observe(ServerFeature.READING_ORDER_GUESTS)

    /** The live entries of [orderId], first to last. */
    suspend fun entriesOf(orderId: String): List<StoredEntry> {
        val books =
            entryDao.liveForOrder(orderId).map {
                StoredEntry(id = it.syncId, bookId = it.bookId, position = it.position, isPart = false)
            }
        val parts =
            partDao.liveForOrder(orderId).map {
                StoredEntry(id = it.id, bookId = it.bookId, position = it.position, isPart = true)
            }
        return (books + parts).sortedWith(compareBy({ it.position }, { it.id }))
    }

    /** The position behind every entry [orderId] has had. */
    suspend fun nextPosition(orderId: String): Int =
        maxOf(entryDao.maxPosition(orderId) ?: -1, partDao.maxPosition(orderId) ?: -1) + 1

    /** Puts [bookId] in the order as a new entry the server hasn't acknowledged, and queues its add. */
    suspend fun OutboxBatch.addBook(
        orderId: String,
        bookId: String,
        position: Int,
        now: Long,
    ): StoredEntry {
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
        return StoredEntry(id = entry.syncId, bookId = bookId, position = position, isPart = false)
    }

    /** Puts [part], which ends at [endMs], in the order as a new entry, as [addBook] does a book. */
    suspend fun OutboxBatch.addPart(
        orderId: String,
        part: ReadingOrderPart,
        endMs: Long,
        position: Int,
        now: Long,
    ): StoredEntry {
        val id = Uuid.random().toString()
        partDao.upsert(
            ReadingOrderPartEntity(
                id = id,
                readingOrderId = orderId,
                bookId = part.bookId.value,
                position = position,
                name = part.name,
                firstNumber = part.first.number,
                firstTitle = part.first.title,
                firstStartMs = part.first.startMs,
                lastNumber = part.last.number,
                lastTitle = part.last.title,
                lastStartMs = part.last.startMs,
                endMs = endMs,
                createdAt = now,
            ),
        )
        queue(
            channel = OutboxChannels.ReadingOrderParts,
            entityId = id,
            patch = ReadingOrderPartMutation.Add(entryId = id, readingOrderId = orderId, part = part),
            op = OpKind.Create,
        )
        return StoredEntry(id = id, bookId = part.bookId.value, position = position, isPart = true)
    }

    /**
     * Takes [entry] out of the order and queues that. When it is a book split into the parts [replacedBy], the server
     * hears of it only once it has them all.
     */
    suspend fun OutboxBatch.remove(
        orderId: String,
        entry: StoredEntry,
        replacedBy: List<StoredEntry> = [],
    ) {
        val now = currentEpochMilliseconds()
        if (entry.isPart) {
            partDao.softDelete(id = entry.id, deletedAt = now, revision = partDao.revisionOf(entry.id) ?: 0)
            queue(
                channel = OutboxChannels.ReadingOrderParts,
                entityId = entry.id,
                patch = ReadingOrderPartMutation.Remove(entryId = entry.id, readingOrderId = orderId),
                op = OpKind.Delete,
            )
        } else {
            entryDao.tombstoneBySyncId(entry.id, now, entryDao.revisionOfSyncId(entry.id) ?: 0)
            queue(
                channel = OutboxChannels.ReadingOrderBooks,
                entityId = entry.id,
                patch = ReadingOrderBookMutation.Remove(entry.id, orderId, replacedBy.map { it.id }),
                op = OpKind.Delete,
            )
        }
    }

    /**
     * Rearranges [current], the live entries of [order], by the rule the server uses, and queues the result. Returns
     * false, queuing nothing, when that moves nothing.
     *
     * The op is keyed by the order and replaces one still queued, so a run of drags offline leaves one. It names every
     * entry this device has, not only those [requested]: replacing a fuller op with a shorter one would lose moves
     * the device has already made.
     */
    suspend fun OutboxBatch.rearrange(
        order: ReadingOrderEntity,
        current: List<StoredEntry>,
        requested: List<String>,
    ): Boolean {
        val currentIds = current.map { it.id }
        val arranged = ReadingOrderArrangement.arrange(currentIds, requested)
        if (arranged == currentIds) return false
        val byId = current.associateBy { it.id }
        arranged.forEachIndexed { position, id ->
            val entry = byId.getValue(id)
            if (entry.position != position) moveTo(entry, position)
        }
        queue(
            channel = OutboxChannels.ReadingOrderBooks,
            entityId = order.id,
            patch = ReadingOrderBookMutation.Reorder(order.id, arranged),
            coalesce = true,
        )
        return true
    }

    /**
     * Moves [restored], just put at the end of [current], right behind the entry [after], or first when that is null.
     * An entry no screen shows can't be [after], so it is placed among those the reader sees, and the unseen ones keep
     * their places. It stays at the end when [after] is no longer in the order.
     */
    suspend fun OutboxBatch.moveBehind(
        order: ReadingOrderEntity,
        current: List<StoredEntry>,
        restored: StoredEntry,
        after: String?,
    ) {
        val unseen = (entryDao.unseenInOrder(order.id) + partDao.unseenInOrder(order.id)).toSet() - after
        val seen = current.map { it.id }.filterNot { it in unseen }
        val found = seen.indexOf(after)
        val index = if (after != null && found < 0) seen.size else found + 1
        val _ =
            rearrange(
                order = order,
                current = current + restored,
                requested = seen.take(index) + restored.id + seen.drop(index),
            )
    }

    /**
     * Notes on the order's own row that its entries changed, as the server does when the edit reaches it. Never sets
     * the time back, in case this device's clock is behind the server's.
     */
    suspend fun markChanged(order: ReadingOrderEntity) =
        orderDao.upsert(order.copy(updatedAt = maxOf(order.updatedAt, currentEpochMilliseconds())))

    private suspend fun moveTo(
        entry: StoredEntry,
        position: Int,
    ) = if (entry.isPart) partDao.moveTo(entry.id, position) else entryDao.moveTo(entry.id, position)
}
