package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.domain.FinishedPolicy

/** A place as it is kept: [positionMs] in the book, and the part it is in, null for the book itself. */
internal data class KeptPlace(
    val positionMs: Long,
    val entryId: String?,
) {
    /** The save of someone listening here at [speed]. */
    fun listenedTo(speed: Float) =
        PlaybackUpdate.PeriodicUpdate(positionMs = positionMs, speed = speed, readingOrderEntryId = entryId)

    /** The save of someone who starts to listen here at [speed]. */
    fun startedAt(speed: Float) =
        PlaybackUpdate.PlaybackStarted(positionMs = positionMs, speed = speed, readingOrderEntryId = entryId)
}

/** The part of [bookId] that was playing at [positionMs], or null when that is a place in the book itself. */
internal fun PlayingParts.partAt(
    bookId: BookId,
    positionMs: Long,
): PlayingPart? = heardAs(bookId)?.takeIf { it.holds(positionMs) }

/** [positionMs] of [bookId] as it is kept: in a part, where that keeps its places ([PlayingPart.placeToSave]). */
internal fun PlayingParts.placeIn(
    bookId: BookId,
    positionMs: Long,
): KeptPlace {
    val part = partAt(bookId, positionMs) ?: return KeptPlace(positionMs, entryId = null)
    return KeptPlace(part.placeToSave(positionMs), part.entryId.value)
}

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
): Boolean = FinishedPolicy.isFinished(positionMs, durationMs, flag = false) && partAt(bookId, positionMs) == null
