@file:MustUseReturnValues

package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPart
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.readingorder.PartMark
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import kotlinx.coroutines.flow.Flow

/**
 * Parts of books in reading orders (#1728): putting them there, and what the reader says about them.
 *
 * As [ReadingOrderRepository] has it, every write takes effect at once and syncs later. A server that doesn't know parts,
 * or that was never reached, is asked for nothing: the write fails with
 * [com.calypsan.listenup.api.error.TransportError.ServerTooOld] or
 * [com.calypsan.listenup.api.error.TransportError.ServerNeverReached], and nothing has changed.
 *
 * A part names its chapters as this device has them. Fails with
 * [com.calypsan.listenup.api.error.ReadingOrderError.InvalidInput] when the book has no such chapters, or the name is
 * blank or too long, and with [com.calypsan.listenup.api.error.BookError.HeldForReview] when the book is held for review.
 */
internal interface ReadingOrderParts {
    /**
     * How far the reader is with each of [parts], by entry id. Worked out from what they listened to, so it changes as
     * they play. One never started is there too.
     */
    fun observePartProgress(parts: List<ReadingOrderEntry.Part>): Flow<Map<ReadingOrderEntryId, PartProgress>>

    /** Those of [entryIds] that are parts in an order. */
    fun observeParts(entryIds: Set<ReadingOrderEntryId>): Flow<List<ReadingOrderEntry.Part>>

    /** The books on this device that a part can be taken of: those with more than one chapter. */
    fun observeDividableBooks(): Flow<Set<BookId>>

    /** Adds [parts] at the end, in this order, and returns their entry ids. Parts may overlap and repeat. */
    suspend fun addParts(
        id: ReadingOrderId,
        parts: List<ReadingOrderPart>,
    ): AppResult<List<ReadingOrderEntryId>>

    /** Gives the part [entryId] the name and the chapters of [part], in its place. It stays part of the same book. */
    suspend fun changePart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        part: ReadingOrderPart,
    ): AppResult<Unit>

    /**
     * Puts [parts] where their whole book [entryId] is now, as one edit, and returns their entry ids. The book is taken
     * out, unless [keepsBook]: then they come right behind it.
     */
    suspend fun splitBook(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        parts: List<ReadingOrderPart>,
        keepsBook: Boolean,
    ): AppResult<List<ReadingOrderEntryId>>

    /**
     * Puts the removed part [entryId] back right after [after], as [ReadingOrderRepository.restoreBook] does with a
     * book. It is the same entry again, so what anybody said about it counts again.
     */
    suspend fun restorePart(
        id: ReadingOrderId,
        entryId: ReadingOrderEntryId,
        after: ReadingOrderEntryId?,
    ): AppResult<Unit>

    /**
     * The reader finished the part [entryId], whatever they listened to. Returns what they had said before, for
     * [setPartMark] to undo it.
     */
    suspend fun markPartFinished(entryId: ReadingOrderEntryId): AppResult<PartMark>

    /**
     * The reader hasn't finished the part [entryId]. It gets back the progress it had; when what they listened to would
     * finish it all the same, it starts afresh. Returns what they had said before, for [setPartMark] to undo it.
     */
    suspend fun markPartNotFinished(entryId: ReadingOrderEntryId): AppResult<PartMark>

    /** Makes [mark] all the reader says about the part [entryId]. */
    suspend fun setPartMark(
        entryId: ReadingOrderEntryId,
        mark: PartMark,
    ): AppResult<Unit>
}
