package com.calypsan.listenup.client.domain.model

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId

/** The whole book [bookId] in an order, as most orders have nothing else. */
internal fun ReadingOrderEntry(
    id: ReadingOrderEntryId,
    bookId: BookId,
): ReadingOrderEntry = ReadingOrderEntry.WholeBook(id, bookId)

/** The part of [book] from [startMs] to [endMs], one chapter named [name], as the entry [id]. */
internal fun partEntry(
    id: String,
    book: String,
    startMs: Long = 0,
    endMs: Long = 3_600_000,
    name: String = id,
): ReadingOrderEntry.Part {
    val only = ReadingOrderPartChapter(number = 1, title = name, startMs = startMs)
    return ReadingOrderEntry.Part(
        id = ReadingOrderEntryId(id),
        bookId = BookId(book),
        name = name,
        first = only,
        last = only,
        endMs = endMs,
    )
}
