package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.readingorder.savedPlaceOf
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId

/** Decides what a start plays, a part of its book or the book itself, and where in the part it goes on. */
internal class PartToPlay(
    private val parts: PlayingParts,
    private val onRecord: PartsOnRecord,
) {
    /** What [bookId] is played as, which was left at [place] and is [bookDurationMs] long: [toPlay]. */
    suspend fun decide(
        bookId: BookId,
        place: ResolvedResumePosition?,
        start: PlaybackStart,
        bookDurationMs: Long,
    ): PlayingPart? = parts.toPlay(bookId, place, start, onRecord::find)?.copy(bookDurationMs = bookDurationMs)

    /**
     * Where [part] goes on. Its own place always counts, also when enough of it was heard to call it finished: the
     * listener may still want its last minute. One they have just picked ([PlaybackStart.Part]) starts over then.
     */
    suspend fun placeIn(
        part: PlayingPart,
        start: PlaybackStart,
        place: ResolvedResumePosition?,
    ): Long {
        val isOwnPlace = place?.readingOrderEntryId == part.entryId.value && start != PlaybackStart.Part
        val goesOnFrom =
            if (isOwnPlace) {
                part.goingOnFrom(place.positionMs)
            } else {
                onRecord.goesOnAt(
                    part = part,
                    saved =
                        place?.run { savedPlaceOf(positionMs, lastPlayedAtMs, readingOrderEntryId) },
                )
            }
        return goesOnFrom ?: part.startMs
    }
}

/**
 * What [bookId] is played as, which was left at [place]: what the listener chose here, unless another device played it
 * as something else since. Their place says what that was, a part that [find] knows or the book itself. A book finished
 * elsewhere leaves the part loaded: that says nothing of where they are in the part.
 *
 * A loaded part that is in no order any more plays on as it was. And a [start] the listener picked outside the part
 * their place is in, with that part not loaded, is one in the book itself.
 */
internal suspend fun PlayingParts.toPlay(
    bookId: BookId,
    place: ResolvedResumePosition?,
    start: PlaybackStart,
    find: suspend (ReadingOrderEntryId) -> PlayingPart?,
): PlayingPart? {
    val loaded = of(bookId)
    val leftAs = place?.readingOrderEntryId?.let(::ReadingOrderEntryId)
    val isLoadedStill =
        place == null || isNewerChoice(bookId, place.lastPlayedAtMs) ||
            (loaded != null && (leftAs == loaded.entryId || (leftAs == null && place.isFinished)))
    return if (isLoadedStill) {
        loaded?.let { find(it.entryId)?.copy(chosenAtMs = it.chosenAtMs) ?: it }
    } else {
        leftAs
            ?.let { find(it) }
            ?.takeIf { start !is PlaybackStart.At || it.holds(start.positionMs) }
            ?.copy(chosenAtMs = place.lastPlayedAtMs)
    }
}
