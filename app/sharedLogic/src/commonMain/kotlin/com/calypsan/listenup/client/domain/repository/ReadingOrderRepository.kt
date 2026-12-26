@file:MustUseReturnValues

package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.readingorder.BookReadingState
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import kotlinx.coroutines.flow.Flow

/**
 * Reading orders (#962): the user-made orders in the library, and which order the reader follows on each series.
 *
 * Every write is offline-first: it takes effect at once and syncs when there is a connection. Writing to an order
 * that is gone fails with [com.calypsan.listenup.api.error.ReadingOrderError.NotFound]. Who may edit an order is
 * for the caller to ask first; a write the server refuses is undone when it syncs, and reported.
 */
internal interface ReadingOrderRepository : ReadingOrderParts {
    /** Every live order and the reader's choices. Emits again only when one of them changes. */
    fun observeReadingOrders(): Flow<ReadingOrders>

    /** The reader's choices alone, by series: a handful of rows, however large the library. */
    fun observeChoices(): Flow<Map<SeriesId, ReadingOrderChoice>>

    /**
     * Where the reader is with each of [bookIds], leaving out those they never started. Emits again only when a book
     * changes state: a position saved while playing changes none.
     */
    fun observeReadingStates(bookIds: Set<BookId>): Flow<Map<BookId, BookReadingState>>

    /**
     * Makes [choice] the reader's order on [seriesId], or with null clears it, so the series inherits from the
     * one above it. Offline-first: it takes effect at once and syncs when there is a connection.
     */
    suspend fun choose(
        seriesId: SeriesId,
        choice: ReadingOrderChoice?,
    ): AppResult<Unit>

    /**
     * Makes an empty order on [seriesId] and returns its id. Fails with `InvalidName`, or `NameAlreadyExists` when
     * the series has another order by that name, before writing anything. Following it is a separate [choose].
     *
     * A server that takes no books into an order gets none either: that fails with
     * [com.calypsan.listenup.api.error.TransportError.ServerTooOld], or with
     * [com.calypsan.listenup.api.error.TransportError.ServerNeverReached] before the server was ever reached.
     */
    suspend fun create(
        seriesId: SeriesId,
        name: String,
    ): AppResult<ReadingOrderId>

    /** Renames the order, with the name checks of [create]. Giving it the name it has changes nothing. */
    suspend fun rename(
        id: ReadingOrderId,
        name: String,
    ): AppResult<Unit>

    /**
     * Deletes the order, its entries and the reader's follows of it; what was still waiting to sync about it is
     * dropped. Deleting an order that is already gone succeeds. It waits for a sync in progress to finish, and
     * once asked for it happens even if the caller is cancelled meanwhile.
     *
     * If the server refuses the delete, the order and its entries come back, but the reader's follows don't: each was
     * cleared by an edit of its own, which the server has already taken.
     */
    suspend fun delete(id: ReadingOrderId): AppResult<Unit>

    /**
     * Adds [bookIds] at the end, in this order, skipping books already in it. Returns how many were added. If any
     * is held for review, fails with [com.calypsan.listenup.api.error.BookError.HeldForReview] and adds none.
     *
     * They may come from outside the order's series, if the server allows that; otherwise it fails with
     * [com.calypsan.listenup.api.error.TransportError.ServerTooOld] and adds none.
     */
    suspend fun addBooks(
        id: ReadingOrderId,
        bookIds: List<BookId>,
    ): AppResult<Int>

    /** Takes one entry out. An entry that is no longer in the order is already where the caller wants it. */
    suspend fun removeEntry(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit>

    /**
     * Puts a removed book back right after the entry [after], or first when that is null, as the reader sees the
     * order: entries they can't see keep their places. If [after] is no longer in the order, the book goes at the end.
     *
     * To undo a removal, pass the entry directly before the removed one in
     * [com.calypsan.listenup.client.domain.model.ReadingOrder.entries], whether its book is hidden, held for review or
     * neither, and not the row shown above it. Only then does an unseen book between the two stay where it was.
     *
     * The book returns as a new entry, because the server keeps a removed entry removed. A book that is already in the
     * order stays where it is. Fails with [com.calypsan.listenup.api.error.BookError.HeldForReview] if the book is held
     * for review, and as [addBooks] does if it is from outside the order's series. To put back a part of a book, use
     * [restorePart].
     */
    suspend fun restoreBook(
        id: ReadingOrderId,
        bookId: BookId,
        after: ReadingOrderEntryId?,
    ): AppResult<Unit>

    /**
     * Puts the entries in the order given. An entry not listed stays right behind the one it follows now, or at the
     * front if it is there, so books the reader can't see keep their neighbours. Ids that are not in the order are
     * ignored.
     */
    suspend fun reorder(
        id: ReadingOrderId,
        orderedEntryIds: List<ReadingOrderEntryId>,
    ): AppResult<Unit>

    /** How many people follow it, the caller included; null when the server can't say (offline, older server). */
    suspend fun followerCount(id: ReadingOrderId): Int?
}
