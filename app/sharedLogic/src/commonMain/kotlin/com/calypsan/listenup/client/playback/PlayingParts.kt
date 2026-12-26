package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the loaded book is played as: a part of it, as an entry in a reading order, or the book itself.
 *
 * The listener can choose another part while the last one still sounds, its load can come to nothing, and a player
 * reports the end of a listen in its own time. So three things are kept apart, and each has one thing that changes it:
 * - what the listener chose ([loaded]);
 * - what the audio in the player was prepared as ([held]), which only giving it something else changes ([handOver]),
 *   whatever was chosen since and whatever became of its load;
 * - what the listener was heard to play ([heardAs]), which is settled as the audio starts ([started]). A late report
 *   belongs to that.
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

    /** What the audio the player has of each book was prepared as; a null part is the book itself. */
    private val held = atomic(emptyMap<BookId, PlayingPart?>())

    /** How things stood before the last [handOver], until what it gave the player starts. */
    private val beforeHandOver = atomic<BeforeHandOver?>(null)

    /** What each book last sounded as; a null part is the book itself. */
    private val heard = atomic(emptyMap<BookId, PlayingPart?>())

    /** The part [bookId] is to be played as, or null for the book itself. */
    fun of(bookId: BookId): PlayingPart? = loaded.value?.takeIf { it.bookId == bookId }

    /**
     * The part [bookId] sounds as, or null for the book itself. While another part is on its way, and after its load came
     * to nothing, that is the one before. From when the player is given the next one until that starts, it is neither:
     * the places the player still tells are not that part's.
     */
    fun soundingAs(bookId: BookId): PlayingPart? = heldAs(bookId)?.takeIf { it.entryId == heardAs(bookId)?.entryId }

    /** The listener chose [part]. */
    internal fun choose(part: PlayingPart) {
        chosenBook.value = null
        justChosen.value = part.bookId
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
        loaded.value = null
    }

    /**
     * What the player has goes on as the book [bookId] itself, from where it is, chosen at [atMs]. It may be paused
     * there: then nothing has started yet, and [isLeftUnplayed].
     */
    internal fun goOnAsBook(
        bookId: BookId,
        atMs: Long,
    ) {
        chooseBook(bookId, atMs)
        heard.update { it + (bookId to null) }
    }

    /** [bookId], of [durationMs], went on as itself while it sounds, so no start will be reported of it at [fromMs]. */
    internal fun playsOnAsBook(
        bookId: BookId,
        fromMs: Long,
        durationMs: Long,
    ) {
        startAs(bookId, null)
        onBookPlaysOn(bookId, fromMs, durationMs)
    }

    /** Whether the player still has [bookId] as a part that was left for the book itself, which has not played since. */
    internal fun isLeftUnplayed(bookId: BookId): Boolean = of(bookId) == null && heldAs(bookId) != null

    /** Nothing is loaded. */
    internal fun clear() {
        chosenBook.value = null
        justChosen.value = null
        held.value = emptyMap()
        beforeHandOver.value = null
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
    }

    /**
     * What [bookId] was [settle]d as is ready, and the player is given it. While the book [isSounding], what is heard is
     * still what was chosen before, until it starts again.
     */
    internal fun handOver(
        bookId: BookId,
        isSounding: Boolean,
    ) {
        beforeHandOver.value = BeforeHandOver(bookId, held = held.value, heard = heard.value)
        val given = bookId to of(bookId)
        held.update { it + given }
        if (!isSounding) heard.update { it + given }
    }

    /** The player did not take what [handOver] gave it of [bookId], so it still has what it had before. */
    internal fun takeBack(bookId: BookId) {
        val before = beforeHandOver.getAndSet(null)?.takeIf { it.bookId == bookId } ?: return
        held.update { it.withEntryOf(before.held, bookId) }
        heard.update { it.withEntryOf(before.heard, bookId) }
    }

    /**
     * [bookId] starts to sound at [positionMs], as what the player has of it: a headset can start that whatever was
     * chosen since. When the book itself was chosen, a part goes on as the book, except where only the part can play
     * without finishing the book.
     */
    internal fun started(
        bookId: BookId,
        positionMs: Long,
    ) {
        val given = heldAs(bookId)
        val goesOnAsTheBook = heardAs(bookId) == null || given?.canGoOnAsTheBook(positionMs) == true
        val isLeftForTheBook = of(bookId) == null && goesOnAsTheBook
        startAs(bookId, given.takeUnless { isLeftForTheBook })
    }

    private fun startAs(
        bookId: BookId,
        part: PlayingPart?,
    ) {
        beforeHandOver.value = null
        if (justChosen.value == bookId && part?.entryId == of(bookId)?.entryId) justChosen.value = null
        held.update { it + (bookId to part) }
        heard.update { it + (bookId to part) }
    }

    /**
     * The part the player has [bookId] as, or is to when it has nothing of it yet; null for the book itself. A part that
     * is still the chosen one is given as it was last chosen: its ends may have been edited since it was prepared.
     */
    private fun heldAs(bookId: BookId): PlayingPart? {
        val chosen = of(bookId)
        val held = held.value
        if (bookId !in held) return chosen
        val part = held[bookId]
        return if (part?.entryId == chosen?.entryId) chosen else part
    }

    /** The part [bookId] was last heard as, or is about to be; null for the book itself. */
    internal fun heardAs(bookId: BookId): PlayingPart? {
        val heard = heard.value
        return if (bookId in heard) heard[bookId] else of(bookId)
    }
}

/** What each book was held and heard as before the player was given something else of [bookId]. */
private data class BeforeHandOver(
    val bookId: BookId,
    val held: Map<BookId, PlayingPart?>,
    val heard: Map<BookId, PlayingPart?>,
)

/** This with [bookId] as it is in [other], which may be not at all. */
private fun Map<BookId, PlayingPart?>.withEntryOf(
    other: Map<BookId, PlayingPart?>,
    bookId: BookId,
): Map<BookId, PlayingPart?> = if (bookId in other) this + (bookId to other[bookId]) else this - bookId
