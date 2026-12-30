package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.getAndUpdate
import kotlinx.atomicfu.update
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Loads whose audio may still reach the player. More than these are never on their way at once. */
private const val PREPARED_KEPT = 8

/**
 * What the loaded book is played as: a part of it, as an entry in a reading order, or the book itself.
 *
 * The listener can choose something else while the last part still sounds, and its load can come to nothing. So two things
 * are kept apart:
 * - what the listener chose ([loaded]), which the screens show and Play goes by;
 * - what the audio in the player is ([heldAs]), which everything the player does goes by: where it ends, what its places
 *   are places in, and whether it can finish the book.
 *
 * The audio gets its name when the player gets the audio ([handOver]), and from nothing else. The one exception is audio
 * that goes on under another name with no load ([goOnAs]).
 *
 * @property onBookPlaysOn is told of a book that plays on as itself, once only a part of it did: the book, the place it
 *   goes on from, and how long it is.
 */
class PlayingParts internal constructor(
    internal val onBookPlaysOn: (bookId: BookId, fromMs: Long, durationMs: Long) -> Unit,
) {
    constructor() : this(onBookPlaysOn = { _, _, _ -> })

    private val choice = atomic<PlayedAs?>(null)

    /** What the player has, from when it gets it until it gets something else: a late report belongs to that. */
    private val held = MutableStateFlow<PlayedAs?>(null)

    /** How often the listener chose something, so that audio prepared before they last did doesn't change the choice. */
    private val choices = atomic(0)

    /** What was prepared for the player and hasn't reached it, by the id that travels with the audio. */
    private val prepared = atomic(emptyMap<Long, Prepared>())
    private val lastId = atomic(0L)

    /** The audio the player was sent and hasn't taken yet: it still has what it had. */
    private val onItsWay = atomic<Sent?>(null)

    /** The part the loaded book is played as; null when it is the book itself, or nothing is loaded. */
    val loaded: StateFlow<PlayingPart?>
        field = MutableStateFlow<PlayingPart?>(null)

    /** The part the player has; null when it has a book itself, or nothing. */
    val heldPart: Flow<PlayingPart?> = held.map { it?.part }.distinctUntilChanged()

    /** The part [bookId] is to be played as, or null for the book itself. */
    fun of(bookId: BookId): PlayingPart? = choice.value?.takeIf { it.bookId == bookId }?.part

    /** The part the player has [bookId] as; null for the book itself, or when the player has another book. */
    fun heldAs(bookId: BookId): PlayingPart? = held.value?.takeIf { it.bookId == bookId }?.part

    /** When the listener chose what [bookId] is played as; later than any place while the player has yet to get it. */
    internal fun chosenAtMs(bookId: BookId): Long =
        choice.value?.takeIf { it.bookId == bookId }?.run { if (isAwaited) Long.MAX_VALUE else chosenAtMs } ?: 0L

    /** The listener chose [part]. */
    internal fun choose(part: PlayingPart) = choose(PlayedAs(part.bookId, part, part.chosenAtMs))

    /** The listener chose the book [bookId] itself, at [atMs]. */
    internal fun chooseBook(
        bookId: BookId,
        atMs: Long,
    ) = choose(PlayedAs(bookId, part = null, chosenAtMs = atMs))

    /**
     * The player turns to [bookId]: a part of another book is what is loaded no longer. What this one is played as
     * nobody has chosen by that, so its saved place still says.
     */
    internal fun turnTo(bookId: BookId) {
        if (choice.value?.bookId != bookId) goBackToPlace(bookId, part = null)
    }

    /**
     * What [bookId] is played as is for its saved place to say, whatever was chosen before. [part] is what that place is
     * in, to show until the book is loaded, or null when it is in none or that isn't known.
     */
    internal fun goBackToPlace(
        bookId: BookId,
        part: PlayingPart?,
    ) {
        choices.incrementAndGet()
        show(PlayedAs(bookId, part, part?.chosenAtMs ?: 0L))
    }

    private fun choose(chosen: PlayedAs) {
        choices.incrementAndGet()
        show(chosen.copy(isAwaited = true))
    }

    /** The app starts with [part] loaded, as it was left, unless the listener has chosen something already. */
    internal fun restore(part: PlayingPart) {
        if (choice.value == null) show(PlayedAs(part.bookId, part, part.chosenAtMs))
    }

    /** Nothing is loaded. The player may still report where it stopped, so what it had keeps its name. */
    internal fun clear() {
        choices.incrementAndGet()
        show(null)
    }

    /**
     * Whether the listener chose here what [bookId] is played as, after a place saved at [savedAtMs]. Until the
     * player gets it or sounds as it, their choice stands whatever other devices' clocks say.
     */
    internal fun isNewerChoice(
        bookId: BookId,
        savedAtMs: Long,
    ): Boolean {
        val chosen = choice.value?.takeIf { it.bookId == bookId } ?: return false
        return chosen.isAwaited || savedAtMs <= chosen.chosenAtMs
    }

    /**
     * Audio of [bookId] is prepared, to be played as [part] or, with null, as the book itself. Answers the id that
     * [handOver] takes once the player has that audio.
     */
    fun prepared(
        bookId: BookId,
        part: PlayingPart?,
    ): Long {
        val chosenAtMs = part?.chosenAtMs ?: choice.value?.takeIf { it.bookId == bookId && it.part == null }?.chosenAtMs
        val id = lastId.incrementAndGet()
        val audio = Prepared(PlayedAs(bookId, part, chosenAtMs ?: 0L), choices.value)
        prepared.update { kept ->
            (kept + (id to audio)).filterKeys { it > id - PREPARED_KEPT }
        }
        return id
    }

    /**
     * The audio that was [prepared] as [audioId] is sent to a player that takes it a moment later. Until it does
     * ([handOver]), what still sounds says nothing against the listener's choice.
     */
    internal fun sent(audioId: Long) {
        val given = prepared.value[audioId] ?: return
        onItsWay.value = Sent(audioId, given.audio.bookId)
    }

    /**
     * The player gets the audio that was [prepared] as [audioId], now. [silence] stops what it has, and is asked for only
     * when that goes by another name: its last place is still one in what it was. What lands is also what is loaded,
     * unless the listener has chosen something since it was prepared.
     */
    fun handOver(
        audioId: Long,
        silence: () -> Unit = {},
    ) {
        // Not when a later one has been sent since: that is still on its way.
        onItsWay.update { sent -> sent?.takeIf { it.audioId > audioId } }
        val given = prepared.getAndUpdate { it - audioId }[audioId] ?: return
        if (held.value?.part?.entryId != given.audio.part?.entryId) silence()
        held.value = given.audio
        if (given.choicesBefore == choices.value) show(given.audio)
    }

    /**
     * What the player has of [bookId] goes on as [part], or with null as the book itself, from where it is: the listener
     * chose that at [atMs], and it takes no load.
     */
    internal fun goOnAs(
        bookId: BookId,
        part: PlayingPart?,
        atMs: Long,
    ) {
        val audio = PlayedAs(bookId, part, atMs)
        choices.incrementAndGet()
        held.value = audio
        show(audio)
    }

    /**
     * The player sounds as something of [bookId] other than what was chosen, whose load came to nothing: what sounds is
     * what is loaded. Answers whether the choice gave way; one that is what sounds is awaited no longer, and one whose
     * audio is on its way to the player ([sent]) stands.
     */
    internal fun giveWay(bookId: BookId): Boolean {
        if (onItsWay.value?.bookId == bookId) return false
        val audio = held.value?.takeIf { it.bookId == bookId } ?: return false
        if (choice.value?.isSameAs(audio) == true) {
            choice.update { it?.copy(isAwaited = false) }
            return false
        }
        show(audio)
        return true
    }

    private fun show(chosen: PlayedAs?) {
        choice.value = chosen
        loaded.value = chosen?.part
    }
}

/**
 * [bookId] as [part], or as itself with null, chosen at [chosenAtMs].
 *
 * @property isAwaited whether the listener chose it and the player has neither got it nor sounded as it since.
 */
private data class PlayedAs(
    val bookId: BookId,
    val part: PlayingPart?,
    val chosenAtMs: Long,
    val isAwaited: Boolean = false,
) {
    fun isSameAs(other: PlayedAs): Boolean = bookId == other.bookId && part?.entryId == other.part?.entryId
}

/** Audio sent to the player, which hasn't taken it yet. */
private data class Sent(
    val audioId: Long,
    val bookId: BookId,
)

/** Audio prepared for the player, and how often the listener had chosen something by then. */
private data class Prepared(
    val audio: PlayedAs,
    val choicesBefore: Int,
)
