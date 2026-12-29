package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.StateFlow

/**
 * [PlayerSession]'s Play for a part of a book, as an entry of its own in a reading order.
 *
 * @property onPlayer runs a command confined to the player scope.
 * @property takeOver these are the listener's doing, so they take over whatever a caller had begun.
 * @property askedAgain Play for a book that is loading already.
 * @property load loads a book at a place, whatever was loaded or on its way.
 * @property resume plays the book the engine holds.
 * @property goOnFrom plays the book the engine holds from a place.
 */
internal class PartPlay(
    private val part: PlayerPart,
    private val preparingBookId: StateFlow<BookId?>,
    private val onPlayer: (() -> Unit) -> Unit,
    private val loadedNow: () -> PlayerSessionState.Loaded?,
    private val takeOver: () -> Unit,
    private val askedAgain: (BookId) -> Unit,
    private val load: (BookId, PlaybackStart) -> Unit,
    private val resume: (BookId) -> Unit,
    private val goOnFrom: (BookId, positionMs: Long) -> Unit,
) {
    /**
     * Play [picked] from where the listener left it, else from its beginning. The part that is loaded goes on; a second
     * tap while it loads is swallowed.
     */
    fun play(picked: PlayingPart) =
        onPlayer {
            takeOver()
            val bookId = picked.bookId
            val isChosen = part.isChosen(picked)
            if (isChosen && preparingBookId.value == bookId) {
                askedAgain(bookId)
            } else {
                val held = loadedNow()?.takeIf { isChosen && it.bookId == bookId && it.isEngineBound }
                when {
                    held != null && part.isStopped(held) -> {
                        part.choose(picked)
                        resume(bookId)
                    }

                    held != null && part.goOnAs(picked) -> {
                        resume(bookId)
                    }

                    else -> {
                        part.choose(picked)
                        load(bookId, PlaybackStart.Part)
                    }
                }
            }
        }

    /** Play [picked] from its beginning, wherever the listener left it. */
    fun startOver(picked: PlayingPart) =
        onPlayer {
            takeOver()
            part.choose(picked)
            load(picked.bookId, PlaybackStart.At(picked.startMs))
        }

    /**
     * Go on past the end of the part that has ended, as the book. Not where the book ends too: there is nothing left but
     * its end credits.
     */
    fun keepPlaying() =
        onPlayer {
            val ended = loadedNow()?.takeIf { it.isEngineBound && it.phase == PlayerPhase.Finished }
            val endedPart = ended?.let { part.of(it.bookId) }
            if (endedPart != null && !endedPart.endsInCredits) {
                takeOver()
                if (part.canGoOnAsBook(ended, toMs = endedPart.stopMs)) {
                    part.goOnAsBook(endedPart.bookId, fromMs = endedPart.stopMs)
                    goOnFrom(endedPart.bookId, endedPart.stopMs)
                } else {
                    part.leaveForBook(endedPart.bookId)
                    load(endedPart.bookId, PlaybackStart.At(endedPart.stopMs))
                }
            }
        }
}
