package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.readingorder.HeardWhen
import com.calypsan.listenup.client.domain.readingorder.SavedPlace
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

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

/** No book has parts. */
internal object NoPartsOnRecord : PartsOnRecord by KnownParts()

/** The reading orders hold [parts], of which the listener is done with the [finished] ones and hasn't started the others. */
internal class KnownParts(
    private vararg val parts: PlayingPart,
    private val finished: Set<ReadingOrderEntryId> = emptySet(),
) : PartsOnRecord {
    override fun observeAll(): Flow<Map<ReadingOrderEntryId, PlayingPart>> = flowOf(parts.associateBy { it.entryId })

    override suspend fun find(entryId: ReadingOrderEntryId): PlayingPart? = parts.find { it.entryId == entryId }

    override suspend fun lastPlaceIn(
        part: PlayingPart,
        saved: SavedPlace?,
    ): Long? = null

    override suspend fun isFinished(part: PlayingPart): Boolean = part.entryId in finished

    override fun observeLastHeard(part: PlayingPart): Flow<HeardWhen?> = flowOf(null)
}
