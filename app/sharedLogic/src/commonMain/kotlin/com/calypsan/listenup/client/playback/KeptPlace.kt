package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.domain.FinishedPolicy

/**
 * A place as it is kept: [positionMs] in the book, and the part it is in, null for the book itself. [isPartEnd] when the
 * player is at the end of that part, wherever the part keeps its place then.
 */
internal data class KeptPlace(
    val positionMs: Long,
    val entryId: String?,
    val isPartEnd: Boolean = false,
) {
    /** The save of someone listening here at [speed]. */
    fun listenedTo(speed: Float) =
        PlaybackUpdate.PeriodicUpdate(
            positionMs = positionMs,
            speed = speed,
            readingOrderEntryId = entryId,
            reachesPartEnd = isPartEnd,
        )

    /** The save of someone who starts to listen here at [speed]. */
    fun startedAt(speed: Float) =
        PlaybackUpdate.PlaybackStarted(positionMs = positionMs, speed = speed, readingOrderEntryId = entryId)
}

/**
 * [positionMs] of [bookId] as it is kept: in the part the player has, where that keeps its places
 * ([PlayingPart.placeToSave]). Null for a place before the part: the listener was not there, the player was only moved
 * there by something that doesn't know of parts, and it is put back.
 */
internal fun PlayingParts.placeIn(
    bookId: BookId,
    positionMs: Long,
): KeptPlace? {
    val part = heldAs(bookId) ?: return KeptPlace(positionMs, entryId = null)
    if (part.isBefore(positionMs)) return null
    return part.keptAt(positionMs)
}

/** The place kept of a listener who is at [positionMs] of the book as this part of it plays. */
internal fun PlayingPart.keptAt(positionMs: Long) =
    KeptPlace(positionMs = placeToSave(positionMs), entryId = entryId.value, isPartEnd = isAtEnd(positionMs))

/**
 * Whether a resting place of [positionMs] in a book of [durationMs] is inside its end credits. Every path that
 * persists a place the listener left the book at (a pause, a seek while paused, a save-now) asks this, so a
 * book left in its credits is finished however it was left: the credits are not the story, and no end-of-book
 * signal will ever come. Readers that see only the flag (the preparer, the player's phase) rely on it. The end of
 * the last part of a book is no finish of the book, so nowhere in a part is.
 */
internal fun PlayingParts.isInEndCredits(
    bookId: BookId,
    positionMs: Long,
    durationMs: Long,
): Boolean = FinishedPolicy.isFinished(positionMs, durationMs, flag = false) && heldAs(bookId) == null
