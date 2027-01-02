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
 * @property parts the names of its parts, when the order holds those and not the whole book: "The Ferry, Lucky Tom
 *   and 7 more in Winter, in order", with no number. The next to hear come first, those they finished last.
 */
data class BookOrderLine(
    val orderId: String,
    val orderName: String,
    val number: Int,
    val total: Int,
    val seriesId: String,
    val parts: List<String> = [],
)

/**
 * The book's place in an order the reader doesn't follow for it.
 *
 * @property makerName who made it, or null until their profile has synced.
 * @property seriesId the series the order was made for, which is the page to open, showing this order without
 *   following it.
 * @property followingOn the name of another series the reader follows this order on, one that doesn't hold this book:
 *   "Following on The Stormlight Archive". Null for every other row, which says nothing.
 * @property parts as in [BookOrderLine].
 */
data class BookOrderRow(
    val orderId: String,
    val orderName: String,
    val makerName: String?,
    val number: Int,
    val total: Int,
    val seriesId: String,
    val seriesName: String,
    val followingOn: String? = null,
    val parts: List<String> = [],
)
