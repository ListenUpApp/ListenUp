package com.calypsan.listenup.client.domain.model

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.client.domain.readingorder.BookStretch
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId

/**
 * One user-made order of a series' books, its entries first to last. It names books by id only, so an entry
 * may name a book this reader can't see: whoever shows the order leaves those out.
 *
 * @property seriesId the series the order was made for, at any level of the hierarchy.
 * @property createdBy the maker's user id.
 * @property makerName the maker's display name, or null until their profile has synced.
 * @property lastChangedAt epoch ms of the order's latest change: made, renamed or rearranged, or a book put in or
 *   taken out. The same on every device once they have synced.
 */
internal data class ReadingOrder(
    val id: ReadingOrderId,
    val seriesId: SeriesId,
    val name: String,
    val createdBy: String,
    val makerName: String?,
    val lastChangedAt: Long,
    val entries: List<ReadingOrderEntry>,
)

/** One place in a [ReadingOrder]. Keyed by [id], never by the book: one book may hold several places. */
internal sealed interface ReadingOrderEntry {
    val id: ReadingOrderEntryId

    /** The book it is, or is part of. */
    val bookId: BookId

    /** The whole book, from start to end. */
    data class WholeBook(
        override val id: ReadingOrderEntryId,
        override val bookId: BookId,
    ) : ReadingOrderEntry

    /**
     * A run of whole chapters of a book, from [first] to [last].
     *
     * @property endMs where the last chapter ends, in the time of the whole book.
     * @property hasLostChapters true when the book's chapters have changed and [first] or [last] can't be found again.
     *   The part then still runs between its old times, until someone who may edit the order chooses again.
     * @property isOutOfReach true when, besides, the book is now too short to reach the part's start.
     */
    data class Part(
        override val id: ReadingOrderEntryId,
        override val bookId: BookId,
        val name: String,
        val first: ReadingOrderPartChapter,
        val last: ReadingOrderPartChapter,
        val endMs: Long,
        val hasLostChapters: Boolean = false,
        val isOutOfReach: Boolean = false,
    ) : ReadingOrderEntry {
        /** Where in the book it is. */
        val stretch: BookStretch get() = BookStretch(first.startMs, endMs)
    }
}

/**
 * Every live reading order, and every choice the reader has made.
 *
 * @property readableBooks the books the orders name that are in the reader's library and not held for review, from any
 *   series or none. Empty when the server takes no book from outside an order's series: only that series' own count then.
 * @property choices the reader's own choice by series. A series with no key inherits from the series above it.
 */
internal data class ReadingOrders(
    val orders: List<ReadingOrder> = [],
    val choices: Map<SeriesId, ReadingOrderChoice> = emptyMap(),
    val readableBooks: Set<BookId> = emptySet(),
)
