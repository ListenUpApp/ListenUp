package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * What the loaded book is played as: a part of it, as an entry in a reading order, or the book itself.
 *
 * The listener can choose another part while the last one still sounds, and a player reports the end of a listen in its
 * own time. So what they chose ([loaded]) and what they were heard to play ([heardAs]) are kept apart: a late report
 * belongs to the part it was heard in.
 */
class PlayingParts {
    /** The part the loaded book is played as; null when it is the book itself, or nothing is loaded. */
    val loaded: StateFlow<PlayingPart?>
        field = MutableStateFlow<PlayingPart?>(null)

    /** The book chosen to be played as itself, and when, in epoch milliseconds. */
    private val chosenBook = atomic<Pair<BookId, Long>?>(null)

    /** What each book last sounded as; a null part is the book itself. */
    private val heard = atomic(emptyMap<BookId, PlayingPart?>())

    /** The part [bookId] is to be played as, or null for the book itself. */
    fun of(bookId: BookId): PlayingPart? = loaded.value?.takeIf { it.bookId == bookId }

    /** The listener chose [part]. */
    internal fun choose(part: PlayingPart) {
        chosenBook.value = null
        loaded.value = part
    }

    /** The listener chose the book [bookId] itself, at [atMs]. */
    internal fun chooseBook(
        bookId: BookId,
        atMs: Long,
    ) {
        chosenBook.value = bookId to atMs
        loaded.value = null
    }

    /** What sounds goes on as the book [bookId] itself, from where it is, chosen at [atMs]. */
    internal fun goOnAsBook(
        bookId: BookId,
        atMs: Long,
    ) {
        chooseBook(bookId, atMs)
        heard.update { it + (bookId to null) }
    }

    /** Nothing is loaded. */
    internal fun clear() {
        chosenBook.value = null
        loaded.value = null
    }

    /** When the listener chose what [bookId] is played as; 0 when this device doesn't know. */
    internal fun chosenAtMs(bookId: BookId): Long =
        of(bookId)?.chosenAtMs ?: chosenBook.value?.takeIf { [id, _] -> id == bookId }?.second ?: 0L

    /** The part being played has changed, or more is known of it: a new name, other chapters, the length of its book. */
    internal fun refresh(part: PlayingPart) {
        loaded.update { current ->
            if (current?.entryId == part.entryId) part.copy(chosenAtMs = current.chosenAtMs) else current
        }
    }

    /** [bookId] starts to sound as what was chosen. */
    internal fun started(bookId: BookId) = heard.update { it + (bookId to of(bookId)) }

    /** The part [bookId] was last heard as, or is about to be; null for the book itself. */
    internal fun heardAs(bookId: BookId): PlayingPart? {
        val heard = heard.value
        return if (bookId in heard) heard[bookId] else of(bookId)
    }
}
