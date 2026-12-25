package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId

/** The part [entryId] of [bookId], from [startMs] up to [endMs], in a book of [bookDurationMs]. */
internal fun playingPart(
    bookId: BookId,
    startMs: Long,
    endMs: Long,
    bookDurationMs: Long,
    entryId: String = "entry-$startMs",
    name: String = "The Snow Queen",
    chosenAtMs: Long = 0,
) = PlayingPart(
    entryId = ReadingOrderEntryId(entryId),
    bookId = bookId,
    name = name,
    startMs = startMs,
    endMs = endMs,
    bookDurationMs = bookDurationMs,
    chosenAtMs = chosenAtMs,
)
