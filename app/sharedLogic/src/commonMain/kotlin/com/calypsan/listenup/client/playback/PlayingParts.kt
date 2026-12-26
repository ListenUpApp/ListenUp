package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the loaded book is played as: a part of it, as an entry in a reading order, or the book itself.
 *
 * The listener can choose another part while the last one still sounds, and a player reports the end of a listen in its
 * own time. So what they chose ([loaded]) and what they were heard to play ([heardAs]) are kept apart: a late report
 * belongs to the part it was heard in.
 *
 * @property onBookPlaysOn is told of a book that plays on as itself, once only a part of it did: the book, the place it
 *   goes on from, and how long it is.
 */
class PlayingParts internal constructor(
    private val onBookPlaysOn: (bookId: BookId, fromMs: Long, durationMs: Long) -> Unit,
) {
    constructor() : this(onBookPlaysOn = { _, _, _ -> })

    /** The part the loaded book is played as; null when it is the book itself, or nothing is loaded. */
    val loaded: StateFlow<PlayingPart?>
        field = MutableStateFlow<PlayingPart?>(null)

    /** The book chosen to be played as itself, and when, in epoch milliseconds. */
    private val chosenBook = atomic<Pair<BookId, Long>?>(null)

    /** The book whose choice has not started yet. */
    private val justChosen = atomic<BookId?>(null)

    /** The book whose choice has not been prepared yet, so that the player still holds what was chosen before. */
    private val unprepared = atomic<BookId?>(null)

    /** What each book last sounded as; a null part is the book itself. */
    private val heard = atomic(emptyMap<BookId, PlayingPart?>())

    /** The part [bookId] is to be played as, or null for the book itself. */
    fun of(bookId: BookId): PlayingPart? = loaded.value?.takeIf { it.bookId == bookId }

    /**
     * The part [bookId] sounds as, or null for the book itself. Not yet [of] while a choice is on its way: until it
     * starts, the player still holds what was heard before, and its places are not that part's.
     */
    fun soundingAs(bookId: BookId): PlayingPart? = of(bookId)?.takeIf { it.entryId == heardAs(bookId)?.entryId }

    /** The listener chose [part]. */
    internal fun choose(part: PlayingPart) {
        chosenBook.value = null
        justChosen.value = part.bookId
        unprepared.value = part.bookId
        loaded.value = part
    }

    /** The app starts with [part] loaded, as it was left, unless the listener has chosen something already. */
    internal fun restore(part: PlayingPart) {
        if (chosenBook.value == null) loaded.compareAndSet(null, part)
    }

    /** The listener chose the book [bookId] itself, at [atMs]. */
    internal fun chooseBook(
        bookId: BookId,
        atMs: Long,
    ) {
        chosenBook.value = bookId to atMs
        justChosen.value = bookId
        unprepared.value = bookId
        loaded.value = null
    }

    /** What sounds goes on as the book [bookId] itself, from where it is, chosen at [atMs]. */
    internal fun goOnAsBook(
        bookId: BookId,
        atMs: Long,
    ) {
        chooseBook(bookId, atMs)
        justChosen.value = null
        unprepared.value = null
        heard.update { it + (bookId to null) }
    }

    /** [bookId], of [durationMs], went on as itself while it sounds, so no start will be reported of it at [fromMs]. */
    internal fun playsOnAsBook(
        bookId: BookId,
        fromMs: Long,
        durationMs: Long,
    ) = onBookPlaysOn(bookId, fromMs, durationMs)

    /** Nothing is loaded. */
    internal fun clear() {
        chosenBook.value = null
        justChosen.value = null
        unprepared.value = null
        loaded.value = null
    }

    /**
     * Whether the listener chose here what [bookId] is played as, after a place saved at [savedAtMs]. Until it starts,
     * their choice stands whatever other devices' clocks say.
     */
    internal fun isNewerChoice(
        bookId: BookId,
        savedAtMs: Long,
    ): Boolean {
        val chosenAtMs = of(bookId)?.chosenAtMs ?: chosenBook.value?.takeIf { [id, _] -> id == bookId }?.second
        return chosenAtMs != null && (justChosen.value == bookId || savedAtMs <= chosenAtMs)
    }

    /**
     * [bookId] is about to be played as [part], or as itself: what the listener chose, with what is known of it now, or
     * what another device made of it since.
     */
    internal fun settle(
        bookId: BookId,
        part: PlayingPart?,
    ) {
        loaded.value = part
        if (part != null) chosenBook.value = null
        if (justChosen.value != bookId) justChosen.value = null
        unprepared.value = null
    }

    /**
     * [bookId] starts to sound as what was chosen. While that is still being prepared, a headset can only start what the
     * player has: the part before it.
     */
    internal fun started(bookId: BookId) {
        val isAnother = of(bookId)?.entryId != heardAs(bookId)?.entryId
        if (unprepared.value == bookId && isAnother) return
        if (justChosen.value == bookId) justChosen.value = null
        heard.update { it + (bookId to of(bookId)) }
    }

    /** The part [bookId] was last heard as, or is about to be; null for the book itself. */
    internal fun heardAs(bookId: BookId): PlayingPart? {
        val heard = heard.value
        return if (bookId in heard) heard[bookId] else of(bookId)
    }
}
