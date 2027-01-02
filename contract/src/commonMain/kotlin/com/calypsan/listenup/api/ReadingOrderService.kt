package com.calypsan.listenup.api

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import kotlinx.rpc.annotations.Rpc

/**
 * RPC contract for reading orders (#962): named, ordered lists of books and parts of books (#1728), each belonging to
 * exactly one series at any level of the hierarchy, and each user's choice of order per series.
 *
 * Every mutation is idempotent on replay, because every client write goes through the outbox. Orders,
 * their entries, the caller's choices and the caller's marks on parts reach clients through the `reading_orders`,
 * `reading_order_books`, `reading_order_parts`, `reading_order_follows` and `reading_order_part_marks` sync domains,
 * and the cursored pull is the correctness path. The one read method, [followerCount], answers what no client can work out: a choice
 * syncs only to the person who made it.
 *
 * Who may do what:
 * - making an order needs the "make reading orders" permission (ROOT/ADMIN hold it implicitly); a
 *   member without it gets [com.calypsan.listenup.api.error.AuthError.PermissionDenied];
 * - changing one needs ROOT/ADMIN, or being its maker, else
 *   [com.calypsan.listenup.api.error.ReadingOrderError.Forbidden]; a maker who no longer holds the permission gets
 *   [com.calypsan.listenup.api.error.AuthError.PermissionDenied];
 * - following, and marking a part one can see, need nothing.
 *
 * An order whose series is not live (deleted, merged away or purged) is dormant: every write to it is
 * [com.calypsan.listenup.api.error.ReadingOrderError.NotFound], and it comes back with its series.
 */
@Rpc
interface ReadingOrderService {
    /**
     * Makes an order named [name] on [seriesId] under the client-minted [id]. Replaying the same [id] as
     * its maker is Success and changes nothing; an [id] that exists otherwise is `Forbidden`. Fails with
     * `InvalidName`, `NameAlreadyExists`, or `NotFound` when the series is not live.
     */
    suspend fun createReadingOrder(
        id: ReadingOrderId,
        seriesId: SeriesId,
        name: String,
    ): AppResult<Unit>

    /** Renames the order. Renaming to its current name is Success. Fails with `InvalidName` or `NameAlreadyExists`. */
    suspend fun renameReadingOrder(
        id: ReadingOrderId,
        name: String,
    ): AppResult<Unit>

    /**
     * Deletes the order, its memberships, and every user's follow of it (those series inherit again).
     * Deleting a deleted order is `NotFound`; the client's outbox sender treats that as done.
     */
    suspend fun deleteReadingOrder(id: ReadingOrderId): AppResult<Unit>

    /**
     * Appends [bookId] to the order as a new entry under the client-minted, opaque [entryId]
     * (SERVER-SYNC-04). Replaying the same entry, live or removed, is Success and changes nothing; an
     * [entryId] already taken by any other entry is `InvalidInput`. Fails with `AlreadyInOrder` when the whole book is
     * already in the order under another entry, and `NotFound` when the caller can't see the book. The book may be
     * from outside the order's series; a server without [com.calypsan.listenup.api.dto.ServerFeature.READING_ORDER_GUESTS]
     * refuses such a guest with `BookOutsideSeries`.
     */
    suspend fun addBookToReadingOrder(
        id: ReadingOrderId,
        bookId: BookId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit>

    /**
     * Appends [part] to the order as a new entry under the client-minted, opaque [entryId]. Parts may overlap, repeat,
     * and stand beside their whole book. Replaying the same entry, live or removed, is Success and changes nothing; an
     * [entryId] already taken by any other entry is `InvalidInput`, and so is a name that isn't valid, or chapters the
     * book doesn't have exactly as sent, first to last. `NotFound` when the caller can't see the book.
     */
    suspend fun addReadingOrderPart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): AppResult<Unit>

    /**
     * Gives the part [entryId] the name and the chapters of [part], in its place. Everyone's marks on it stay, unless
     * the old and the new chapters have nothing in common: it is another story then. They also stay when the old
     * chapters were lost, because the change then says where the same story is now. Fails as [addReadingOrderPart]
     * does, with `InvalidInput` for another book, and with `NotFound` when the part is no longer in the order.
     */
    suspend fun changeReadingOrderPart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): AppResult<Unit>

    /**
     * Puts the removed part [entryId] back, at the end of the order, under its old id, so that everyone's marks on it
     * count again: what undoing a removal does. It is a call of its own because [addReadingOrderPart] can't tell an
     * undo from its own replay. Success when the part is there already. `NotFound` when the order never had it, or the
     * caller can't see its book.
     */
    suspend fun restoreReadingOrderPart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit>

    /**
     * Stores what the caller says about the part [entryId]: that they finished it at [finishedAt], and that only their
     * listening from [countsFrom] on counts for it. Both replace what was stored, null included, so undoing a mark is
     * sending the earlier one. A time in the future becomes now. `NotFound` when the caller can't see the part.
     *
     * [countsFrom] doesn't outlive a finish of the whole book made at that time or later: that finish clears it on all
     * the book's parts, or, if it reached the server first, [countsFrom] isn't stored. [finishedAt] stays.
     */
    suspend fun markReadingOrderPart(
        entryId: ReadingOrderEntryId,
        finishedAt: Long?,
        countsFrom: Long?,
    ): AppResult<Unit>

    /** Takes the entry [entryId], a whole book or a part, out of the order. Removing an unknown or already-removed entry is Success. */
    suspend fun removeReadingOrderEntry(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
    ): AppResult<Unit>

    /**
     * Rearranges the order's entries, whole books and parts alike, tolerantly: the listed live entries in the given order, and every unlisted
     * one still right behind the entry it followed, or at the front if it was there. So a caller who can't see
     * some of the books, or whose app doesn't know parts, doesn't move them for everyone who can. Unknown and removed ids are ignored, so a reorder
     * queued offline still applies after another device added a book. More than 5,000 ids is `InvalidInput`.
     */
    suspend fun reorderReadingOrder(
        id: ReadingOrderId,
        orderedEntryIds: List<ReadingOrderEntryId>,
    ): AppResult<Unit>

    /**
     * Makes [choice] the caller's order on [seriesId]. A user-made order must live on the series itself
     * or one of its ancestors, else `ChoiceUnavailable`. `NotFound` when the series is not live.
     */
    suspend fun chooseReadingOrder(
        seriesId: SeriesId,
        choice: ReadingOrderChoice,
    ): AppResult<Unit>

    /** Clears the caller's choice on [seriesId], so the series inherits again. Idempotent. */
    suspend fun clearReadingOrderChoice(seriesId: SeriesId): AppResult<Unit>

    /**
     * How many people follow the order, the caller included. Someone who follows it on several series counts
     * once. Open to those who may change the order: `NotFound` and `Forbidden` as for a rename.
     */
    suspend fun followerCount(id: ReadingOrderId): AppResult<Int>
}
