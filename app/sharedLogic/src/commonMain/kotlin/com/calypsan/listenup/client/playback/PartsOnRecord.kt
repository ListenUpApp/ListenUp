package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.readingorder.HeardWhen
import com.calypsan.listenup.client.domain.readingorder.SavedPlace
import com.calypsan.listenup.core.ReadingOrderEntryId
import kotlinx.coroutines.flow.Flow

/** The parts of books as this device knows them from the reading orders, for the player to start. */
internal interface PartsOnRecord {
    /** Every part of every order that [find] would answer, by its entry, live. */
    fun observeAll(): Flow<Map<ReadingOrderEntryId, PlayingPart>>

    /** The part [entryId] as it is now, or null when it is in no order any more or its book has become too short for it. */
    suspend fun find(entryId: ReadingOrderEntryId): PlayingPart?

    /**
     * Where [part] starts when the listener picks it, with its book left at [saved]: the last place they reached in it.
     * Null when it starts at its beginning, because they haven't started it, or are done with it and haven't started it
     * again.
     */
    suspend fun lastPlaceIn(
        part: PlayingPart,
        saved: SavedPlace?,
    ): Long?

    /** When the listener last heard [part], live, or null while nothing they heard of it counts. */
    fun observeLastHeard(part: PlayingPart): Flow<HeardWhen?>
}

/**
 * The part that a Play of a book goes on with, or null when the book itself plays: [loadedPart], unless the
 * whole book was finished since; else the one [place] was reached in, unless the player has the book as
 * itself ([isHeld]).
 */
internal suspend fun PartsOnRecord.partPlayedBy(
    place: PlaybackPosition?,
    loadedPart: PlayingPart?,
    isHeld: Boolean,
): PlayingPart? =
    when {
        loadedPart != null -> loadedPart.takeUnless { place?.isFinishedSince(it) == true }
        isHeld -> null
        else -> place?.readingOrderEntryId?.let { find(ReadingOrderEntryId(it)) }
    }

/**
 * Where [part] goes on when the listener picks it, with its book left at [saved], or null when that starts it at its
 * beginning.
 */
internal suspend fun PartsOnRecord.goesOnAt(
    part: PlayingPart,
    saved: SavedPlace?,
): Long? = lastPlaceIn(part, saved)?.let(part::goingOnFrom)
