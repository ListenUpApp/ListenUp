package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.StateFlow

/**
 * [PlayerSession]'s Play as the listener asks for it: of a book, or of a part of one that is an entry of its own in a
 * reading order.
 *
 * @property onPlayer runs a command confined to the player scope.
 * @property takeOver these are the listener's doing, so they take over whatever a caller had begun.
 * @property askedAgain Play for a book that is loading already.
 * @property load loads a book at a place, whatever was loaded or on its way.
 * @property resume plays the book the engine holds, from a place if one is given, else loads it.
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
    private val resume: (BookId, startAtMs: Long?) -> Unit,
    private val goOnFrom: (BookId, positionMs: Long) -> Unit,
) {
    /**
     * [PlayerSession.playBook]. With [isWholeBook], from [startAtMs], or once the whole book is finished, a part of
     * [bookId] that is loaded is left for the book itself; else a book left partway through a part goes on with that.
     */
    fun playBook(
        bookId: BookId,
        startAtMs: Long?,
        isWholeBook: Boolean,
    ) {
        onPlayer {
            // The listener's Play, of any book, makes whatever a caller began the listener's: the caller can't call it off.
            takeOver()
            val isBookItself = isWholeBook || startAtMs != null || part.isBookOver(bookId)
            val left = if (isBookItself) part.of(bookId) else null
            if (left == null && startAtMs == null && preparingBookId.value == bookId) {
                // A plain repeat tap for the book already preparing is swallowed (a double tap).
                askedAgain(bookId)
            } else {
                if (left == null && isBookItself) part.chooseBook(bookId)
                val start = left?.let { part.openBook(it, startAtMs, loadedNow()) }
                if (start == null) resume(bookId, startAtMs) else load(bookId, start)
            }
        }
    }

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
                        resume(bookId, null)
                    }

                    held != null && part.goOnAs(picked) -> {
                        resume(bookId, null)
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
