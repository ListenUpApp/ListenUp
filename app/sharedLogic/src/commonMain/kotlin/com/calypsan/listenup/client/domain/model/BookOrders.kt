package com.calypsan.listenup.client.domain.model

/**
 * The reading orders that hold one book, as Book Detail lists them. Those made for outer series come first, then by
 * name.
 *
 * @property lines those the reader follows on a series that holds the book: one line each.
 * @property others the rest, which one quiet line counts.
 */
data class BookOrders(
    val lines: List<BookOrderLine> = [],
    val others: List<BookOrderRow> = [],
)

/**
 * "Book 4 of 12 in Ultimate Read Order": the book's place in an order the reader follows.
 *
 * @property seriesId the series page to open: the outermost that shows them this order and holds the book.
 */
data class BookOrderLine(
    val orderId: String,
    val orderName: String,
    val number: Int,
    val total: Int,
    val seriesId: String,
)

/**
 * The book's place in an order the reader doesn't follow for it.
 *
 * @property makerName who made it, or null until their profile has synced.
 * @property seriesId the series the order was made for, which is the page to open.
 */
data class BookOrderRow(
    val orderId: String,
    val orderName: String,
    val makerName: String?,
    val number: Int,
    val total: Int,
    val seriesId: String,
    val seriesName: String,
)
