package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.domain.FinishedPolicy

/** Seeking to the very end of a part would already be the first moment of the next chapter. */
private const val SHORT_OF_THE_END_MS = 1L

/** A place this close to the end is the end: playing from it would stop again at once. */
private const val AT_THE_END_MS = 1_000L

/** An engine asked for the start can report a moment before it. */
private const val EARLY_MS = 1_000L

/** How far before the end credits a place is kept: another device may know the book as a little shorter. */
private const val CREDITS_MARGIN_MS = 1_000L

/**
 * A part of a book, from [startMs] up to [endMs], played as an entry of its own in a reading order. It stops at its end
 * and never finishes the book. Everything here is book time.
 *
 * @property chosenAtMs when the listener chose it, in epoch milliseconds: a place in the book itself that another device
 *   saved later is newer than that choice.
 */
data class PlayingPart(
    val entryId: ReadingOrderEntryId,
    val bookId: BookId,
    val name: String,
    val startMs: Long,
    val endMs: Long,
    val bookDurationMs: Long,
    val chosenAtMs: Long = 0L,
) {
    /** The last place in the part, where the player stops. */
    val stopMs: Long get() = endMs - SHORT_OF_THE_END_MS

    /** The last place in the book that doesn't count as finishing it. */
    private val lastUnfinishedMs: Long
        get() =
            FinishedPolicy.creditsStartMs(bookDurationMs)?.let { (it - CREDITS_MARGIN_MS).coerceAtLeast(0) }
                ?: Long.MAX_VALUE

    /** Whether the part ends in the end credits of the book, so that playing on from there would finish the book. */
    val endsInCredits: Boolean get() = stopMs > lastUnfinishedMs

    /** Whether the player has reached the end. */
    fun isAtEnd(positionMs: Long): Boolean = positionMs >= stopMs

    /**
     * Whether a player that breaks at [failedAtMs] has played all there is to hear of the part: it ends with the book,
     * and [failedAtMs] is in the book's last second.
     */
    fun isHeardOut(failedAtMs: Long): Boolean =
        endsInCredits && FinishedPolicy.failureEndsBook(positionMs = failedAtMs, durationMs = bookDurationMs)

    /** How much of the part is left to hear from [positionMs], a place in the book. */
    fun leftMs(positionMs: Long): Long = endMs - positionMs.coerceIn(startMs, endMs)

    /** Whether [placeMs], a place in the book, is one of the part's own. */
    fun holds(placeMs: Long): Boolean = placeMs >= startMs && placeMs < endMs

    /** The nearest place in the part. */
    fun clamp(positionMs: Long): Long = positionMs.coerceIn(startMs, stopMs)

    /** Whether [positionMs] is before the part, and not only as far as a player that was asked for the start can be off. */
    fun isBefore(positionMs: Long): Boolean = positionMs < startMs - EARLY_MS

    /**
     * Where a Play that knows nothing of parts, as a headset's, has to start with the player at [positionMs]: over again
     * at the end, or once the audio [hasEnded]. Null when it goes on from there.
     */
    fun startsOverAt(
        positionMs: Long,
        hasEnded: Boolean,
    ): Long? = startMs.takeIf { hasEnded || isAtEnd(positionMs) }

    /**
     * What to keep of a listener at [positionMs]. In the end credits every device would take the place for the end of the
     * book, so it stays just before them; and once the part has ended there, it goes back to its start.
     */
    fun placeToSave(positionMs: Long): Long =
        when {
            !isAtEnd(positionMs) -> minOf(positionMs, lastUnfinishedMs)
            endsInCredits -> minOf(startMs, lastUnfinishedMs)
            else -> stopMs
        }

    /**
     * Whether [placeMs] is where a listener who got to the end is kept ([placeToSave]). For a part that ends in the end
     * credits that is its start, where one who has only begun it is too: [PartsOnRecord.isFinished] tells them apart.
     */
    internal fun mayHaveEndedAt(placeMs: Long): Boolean =
        placeMs >= stopMs - AT_THE_END_MS || placeMs == placeToSave(stopMs)

    /** Whether the book itself can play on from [positionMs]: further on it would be finished a moment later. */
    internal fun canGoOnAsTheBook(positionMs: Long): Boolean = positionMs <= lastUnfinishedMs

    /** Whether [placeMs] is somewhere to come back to: past the part's start and short of its end, or outside it. */
    fun isPartwayAt(placeMs: Long): Boolean =
        placeMs !in startMs..endMs || (placeMs > startMs && goingOnFrom(placeMs) != null)

    /** [placeMs] when the part can go on from there; null when that is its end, or outside it. */
    fun goingOnFrom(placeMs: Long): Long? = placeMs.takeIf { it >= startMs && it < stopMs - AT_THE_END_MS }
}

/** This entry as the player plays it, in a book of [bookDurationMs], or 0 when that isn't known yet. */
internal fun ReadingOrderEntry.Part.toPlayingPart(bookDurationMs: Long) =
    PlayingPart(
        entryId = id,
        bookId = bookId,
        name = name,
        startMs = stretch.startMs,
        endMs = stretch.endMs,
        bookDurationMs = bookDurationMs,
    )

/** Whether the book itself was finished after [part] of it was chosen and played, as when the listener marks it. */
internal fun PlaybackPosition.isFinishedSince(part: PlayingPart): Boolean =
    isFinishedAsBook && effectiveLastPlayedAtMs >= part.chosenAtMs

/** Whether the book itself was finished, and no part of it has played since: a finished book stays so while one does. */
internal val PlaybackPosition.isFinishedAsBook: Boolean get() = isFinished && readingOrderEntryId == null
