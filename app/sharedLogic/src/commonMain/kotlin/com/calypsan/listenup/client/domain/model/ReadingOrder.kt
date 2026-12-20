package com.calypsan.listenup.client.domain.model

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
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
 * @property lastChangedAt epoch ms of the latest change this device knows of: the order made, renamed or
 *   rearranged, or a book put in or taken out. Another device's rearranging is not known here.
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
internal data class ReadingOrderEntry(
    val id: ReadingOrderEntryId,
    val bookId: BookId,
)

/**
 * Every live reading order, and every choice the reader has made.
 *
 * @property choices the reader's own choice by series. A series with no key inherits from the series above it.
 */
internal data class ReadingOrders(
    val orders: List<ReadingOrder> = [],
    val choices: Map<SeriesId, ReadingOrderChoice> = emptyMap(),
)
