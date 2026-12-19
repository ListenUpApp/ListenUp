package com.calypsan.listenup.client.domain.readingorder

import com.calypsan.listenup.client.domain.model.BookListItem

/**
 * [books], given in Series order, by release date. Books with the same date keep their Series order, and so do
 * the undated ones, which come last.
 *
 * Dates compare as ISO text: `2006` before `2006-07-17` before `2007`. A book known only by its year therefore
 * comes before that year's dated books, and every pair of dates has one answer.
 */
internal fun publicationOrder(books: List<BookListItem>): List<BookListItem> =
    books
        .map { it to it.publicationDate }
        .sortedWith(compareBy(nullsLast()) { [_, date] -> date })
        .map { [book, _] -> book }

/** The year Publication order places this book in, or null when it is undated. */
internal val BookListItem.publicationYear: Int? get() = publicationDate?.run { take(YEAR_DIGITS).toInt() }

/**
 * What is known of the release date, as `yyyy`, `yyyy-mm` or `yyyy-mm-dd`.
 *
 * The server only keeps a [BookListItem.releaseDate] that falls in [BookListItem.publishYear]. An edit of the
 * year made on this device leaves the old date in place until the server answers, so here the year wins too.
 */
private val BookListItem.publicationDate: String?
    get() {
        val year = publishYear?.takeIf { it > 0 }?.run { toString().padStart(YEAR_DIGITS, '0') }
        val date = releaseDate?.let { ISO_DATE.matchAt(it, 0) }?.value
        return date?.takeIf { year == null || it.startsWith(year) } ?: year
    }

private const val YEAR_DIGITS = 4

private val ISO_DATE = Regex("""\d{4}(-\d{2}(-\d{2})?)?""")
