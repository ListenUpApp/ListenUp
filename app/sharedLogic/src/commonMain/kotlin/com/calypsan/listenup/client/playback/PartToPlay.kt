package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.readingorder.savedPlaceOf
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId

/** Decides what a start plays, a part of its book or the book itself, and where in the part it goes on. */
internal class PartToPlay(
    private val parts: PlayingParts,
    private val onRecord: PartsOnRecord,
) {
    /**
     * What [bookId] is played as, which was left at [place]: what the listener chose here, unless another device played
     * it as something else since. Their place says what that was. A book finished elsewhere leaves the part loaded: that
     * says nothing of where they are in the part.
     *
     * A loaded part that is in no order any more plays on as it was. And a [start] the listener picked outside the part
     * their place is in, with that part not loaded, is one in the book itself.
     */
    suspend fun decide(
        bookId: BookId,
        place: ResolvedResumePosition?,
        start: PlaybackStart,
        bookDurationMs: Long,
    ): PlayingPart? {
        val loaded = parts.of(bookId)
        val leftAs = place?.readingOrderEntryId?.let(::ReadingOrderEntryId)
        val isLoadedStill =
            place == null || parts.isNewerChoice(bookId, place.lastPlayedAtMs) ||
                (loaded != null && (leftAs == loaded.entryId || (leftAs == null && place.isFinished)))
        val part =
            if (isLoadedStill) {
                loaded?.let { onRecord.find(it.entryId)?.copy(chosenAtMs = it.chosenAtMs) ?: it }
            } else {
                leftAs
                    ?.let { onRecord.find(it) }
                    ?.takeIf { start !is PlaybackStart.At || it.holds(start.positionMs) }
                    ?.copy(chosenAtMs = place.lastPlayedAtMs)
            }
        return part?.copy(bookDurationMs = bookDurationMs)
    }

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
