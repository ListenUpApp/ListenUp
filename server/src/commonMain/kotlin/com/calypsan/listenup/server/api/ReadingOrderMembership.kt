package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ReadingOrderSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.domain.readingorder.ReadingOrderArrangement
import com.calypsan.listenup.server.auth.UserPrincipal
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.services.SeriesRepository
import com.calypsan.listenup.server.sync.AlongsideEntries
import com.calypsan.listenup.server.sync.EntryAppend
import com.calypsan.listenup.server.sync.ReadingOrderBookRepository
import com.calypsan.listenup.server.sync.ReadingOrderRepository

/** Most entry ids one reorder may name — a bound on the RPC frame. */
internal const val MAX_ENTRIES_PER_READING_ORDER_REORDER = 5_000

/**
 * The entries half of [ReadingOrderServiceImpl] (#962): subtree-only adds, idempotent removes and the
 * tolerant reorder, each addressing an entry by its own [ReadingOrderEntryId]. Callers have already passed
 * the edit gate, so nothing here checks who may edit.
 *
 * Whatever changes the entries moves the order's own row with them, in the same transaction: its `updatedAt` is
 * what tells every device when the order was last changed. A call that changes nothing leaves it alone.
 */
internal class ReadingOrderMembership(
    private val orders: ReadingOrderRepository,
    private val members: ReadingOrderBookRepository,
    private val seriesRepo: SeriesRepository,
    private val sqlDb: ListenUpDatabase,
    private val accessPolicy: BookAccessPolicy,
) {
    /**
     * Appends [bookId] to [order] as the entry [entryId]. The book must be one [caller] can see (else
     * NotFound, so its existence never leaks) and must sit in a series of the order's subtree. Replaying the
     * same entry, live or removed, changes nothing; an [entryId] taken by another order's or book's entry is
     * `InvalidInput`; a book already live in the order under another entry is `AlreadyInOrder` — a Success
     * there would leave the caller's optimistic entry under an id the server never stores. A removed book
     * comes back as a new entry, at the end. An order deleted since [order] was read is NotFound.
     */
    suspend fun add(
        order: ReadingOrderSyncPayload,
        caller: UserPrincipal,
        bookId: BookId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> {
        if (!accessPolicy.canAccess(caller.userId.value, caller.role, bookId.value)) {
            return AppResult.Failure(ReadingOrderError.NotFound(debugInfo = "book=${bookId.value}"))
        }
        val subtree = seriesRepo.liveTree().subtreeOf(order.seriesId)
        val bookSeries =
            suspendTransaction(sqlDb) {
                sqlDb.bookSeriesMembershipsQueries.seriesIdsForBook(bookId.value).executeAsList()
            }
        if (bookSeries.none { it in subtree }) {
            return AppResult.Failure(ReadingOrderError.BookOutsideSeries(debugInfo = "book=${bookId.value}"))
        }
        val appended =
            members.appendEntry(
                orderId = order.id,
                bookId = bookId.value,
                entryId = entryId,
                alongside = touching(order),
            )
        return when (appended) {
            EntryAppend.APPENDED, EntryAppend.REPLAYED -> {
                AppResult.Success(Unit)
            }

            EntryAppend.ALREADY_IN_ORDER -> {
                AppResult.Failure(ReadingOrderError.AlreadyInOrder(debugInfo = "book=${bookId.value}"))
            }

            EntryAppend.ORDER_GONE -> {
                AppResult.Failure(ReadingOrderError.NotFound(debugInfo = "order=${order.id}"))
            }

            EntryAppend.ID_TAKEN -> {
                AppResult.Failure(
                    ReadingOrderError.InvalidInput(debugInfo = "entry=${entryId.value} names another order or book"),
                )
            }
        }
    }

    /**
     * Takes the entry [entryId] out of [order]. An entry that isn't live in this order — unknown, already
     * removed, or another order's — is already where the caller wants it.
     */
    suspend fun remove(
        order: ReadingOrderSyncPayload,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit> {
        val _ = members.removeEntry(order.id, entryId, touching(order))
        return AppResult.Success(Unit)
    }

    /**
     * Rearranges [order]'s entries by [ReadingOrderArrangement]; only rows whose position changes are rewritten.
     */
    suspend fun reorder(
        order: ReadingOrderSyncPayload,
        orderedEntryIds: List<ReadingOrderEntryId>,
    ): AppResult<Unit> {
        if (orderedEntryIds.size > MAX_ENTRIES_PER_READING_ORDER_REORDER) {
            return AppResult.Failure(
                ReadingOrderError.InvalidInput(debugInfo = "reorder of ${orderedEntryIds.size} ids"),
            )
        }
        val requested = orderedEntryIds.map { it.value }
        members.rewritePositions(order.id, touching(order)) { current ->
            ReadingOrderArrangement.arrange(current, requested)
        }
        return AppResult.Success(Unit)
    }

    private fun touching(order: ReadingOrderSyncPayload): AlongsideEntries =
        { suppressed, capture ->
            with(orders) { touchOrder(ReadingOrderId(order.id), suppressed, capture) }
        }
}
