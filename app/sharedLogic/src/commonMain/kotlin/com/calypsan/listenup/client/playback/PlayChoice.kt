package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import kotlinx.coroutines.flow.StateFlow

/**
 * What [PlayerSession]'s Play of a book plays, answered before it is pressed. It asks what Play itself asks: whether the
 * whole book is over, whether the player goes on with what it holds ([HeldBookResume]), and else what a load decides
 * ([toPlay]).
 */
internal class PlayChoice(
    private val parts: PlayingParts,
    private val heldBook: HeldBookResume,
    private val loadedNow: () -> PlayerSessionState.Loaded?,
    private val stage: StateFlow<SessionStage?>,
    private val pendingStart: StateFlow<PlaybackStart>,
) {
    /** What Play of [bookId] plays, which was left at [place], with the parts as [find] knows them. */
    suspend fun of(
        bookId: BookId,
        place: PlaybackPosition?,
        find: suspend (ReadingOrderEntryId) -> PlayingPart?,
    ): PlayedNext {
        val loaded = loadedNow()?.takeIf { it.bookId == bookId }
        val chosen = parts.of(bookId)
        val isSounding = loaded?.isEngineBound == true && loaded.phase.isUnderWay
        val isHeldGoingOn = loaded.resumesOnPlay(bookId, stage.value) && heldBook.goesOnAsLoaded(bookId, place)
        val part =
            when {
                isSounding -> chosen?.named(find)
                chosen != null && place?.isFinishedSince(chosen) == true -> null
                isHeldGoingOn -> chosen?.named(find)
                else -> loadedAs(bookId, place, find)
            }
        val isElsewhere =
            !isSounding && loaded?.isEngineBound == true &&
                (part?.entryId != chosen?.entryId || heldBook.isPlaceFromElsewhere(bookId, place))
        return PlayedNext(part, place, isElsewhere)
    }

    /** What a load of [bookId] would decide. */
    private suspend fun loadedAs(
        bookId: BookId,
        place: PlaybackPosition?,
        find: suspend (ReadingOrderEntryId) -> PlayingPart?,
    ): PlayingPart? =
        parts.toPlay(
            bookId = bookId,
            place = resolveResumePosition(place, server = null),
            start = pendingStart.value.takeIf { stage.value?.bookId == bookId } ?: PlaybackStart.Resume,
            find = find,
        )

    /** This part, which goes on as it was loaded, by the name it has now. */
    private suspend fun PlayingPart.named(find: suspend (ReadingOrderEntryId) -> PlayingPart?): PlayingPart =
        find(entryId)?.let { copy(name = it.name) } ?: this
}

/**
 * What Play of a book plays.
 *
 * @property part the part of the book, or null for the book itself.
 * @property place where the book was left, or null when it was never played.
 * @property isElsewhere whether the player holds the book somewhere that Play does not go on from: [place] says where.
 */
internal data class PlayedNext(
    val part: PlayingPart?,
    val place: PlaybackPosition?,
    val isElsewhere: Boolean = false,
)
