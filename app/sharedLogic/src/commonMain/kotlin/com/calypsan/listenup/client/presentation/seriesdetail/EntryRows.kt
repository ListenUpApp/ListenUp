package com.calypsan.listenup.client.presentation.seriesdetail

import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.readingorder.guestNote
import com.calypsan.listenup.client.domain.readingorder.partNote
import com.calypsan.listenup.client.domain.readingorder.shownChapterNumbers
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.domain.BookProgress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

/**
 * What the rows of an order need besides the books of its series.
 *
 * @property guests the books from outside the series.
 * @property chapters the chapters of each book the order holds a part of.
 */
internal data class EntryBooks(
    val guests: Map<BookId, BookListItem> = emptyMap(),
    val chapters: Map<BookId, List<Chapter>> = emptyMap(),
)

/** The [EntryBooks] of [entries], live. [ofSeries] are the books of the order's series, which the caller has. */
internal fun BookRepository.observeEntryBooks(
    entries: List<ReadingOrderEntry>,
    ofSeries: Set<BookId>,
): Flow<EntryBooks> {
    val guestIds = entries.map { it.bookId }.distinct().filter { it !in ofSeries }
    val inParts =
        entries
            .filterIsInstance<ReadingOrderEntry.Part>()
            .map { it.bookId }
            .distinct()
    val guests = if (guestIds.isEmpty()) flowOf([]) else observeBookListItems(guestIds.map { it.value })
    val chapters: Flow<Map<BookId, List<Chapter>>> =
        if (inParts.isEmpty()) {
            flowOf(emptyMap())
        } else {
            combine(inParts.map { observeChapters(it.value) }) { lists -> inParts.zip(lists).toMap() }
        }
    return combine(guests, chapters) { books, byBook -> EntryBooks(books.associateBy { it.id }, byBook) }
}

/**
 * The row of [entry] at [number], or null while its book isn't there.
 *
 * @param books the books of the order's series by id, and [places] where each is listed.
 */
internal fun EntryBooks.rowOf(
    entry: ReadingOrderEntry,
    number: Int,
    books: Map<BookId, BookListItem>,
    places: Map<BookId, BookPlaceUi>,
): OrderedBookRow? {
    val listedAt = places[entry.bookId]
    val ofSeries = books[entry.bookId]?.takeIf { listedAt != null }
    val book = ofSeries ?: guests[entry.bookId] ?: return null
    val place = listedAt?.takeIf { ofSeries != null } ?: book.guestPlace()
    val part = entry as? ReadingOrderEntry.Part
    return OrderedBookRow(
        entryId = entry.id.value,
        number = number,
        book = book,
        place = place,
        part = part?.toUi(chapters[entry.bookId].orEmpty()),
        note =
            when {
                part != null -> partNote(part.name, book.title)
                ofSeries == null -> guestNote(book.series)
                else -> null
            },
    )
}

private fun BookListItem.guestPlace(): BookPlaceUi {
    val first = series.firstOrNull()
    return BookPlaceUi(seriesName = first?.seriesName.orEmpty(), isAlsoIn = false, sequence = first?.sequenceLabel)
}

/** This part as a row shows it, in a book with these [chapters]. */
internal fun ReadingOrderEntry.Part.toUi(chapters: List<Chapter>) =
    OrderedPartUi(
        name = name,
        chapters = chapters.shownChapterNumbers(first = first.number - 1, last = last.number - 1),
        durationMs = stretch.lengthMs,
        hasLostChapters = hasLostChapters,
    )

/** This progress in a part that is [lengthMs] long, or null when it isn't started. */
internal fun PartProgress.toEntryProgress(lengthMs: Long): EntryProgressUi? =
    when (this) {
        is PartProgress.Finished -> {
            EntryProgressUi.Finished
        }

        is PartProgress.InProgress -> {
            EntryProgressUi.InProgress(
                percent = percent,
                fraction = ((lengthMs - remainingMs).toFloat() / lengthMs).coerceIn(0f, 1f),
                remainingMs = remainingMs,
            )
        }

        is PartProgress.NotStarted -> {
            null
        }
    }

/**
 * Where a listener with this place is with the whole [book], or null when they haven't started it. A place reached in a
 * part of the book says nothing about the book itself.
 */
internal fun PlaybackPosition?.entryProgressIn(book: BookListItem): EntryProgressUi? {
    if (this == null || (readingOrderEntryId != null && !isFinished)) return null
    return when (val progress = BookProgress.of(positionMs, book.duration, isFinished)) {
        is BookProgress.Finished -> {
            EntryProgressUi.Finished
        }

        is BookProgress.InProgress -> {
            EntryProgressUi.InProgress(progress.percent, progress.fraction, progress.remainingMs)
        }

        is BookProgress.NotStarted -> {
            null
        }
    }
}
