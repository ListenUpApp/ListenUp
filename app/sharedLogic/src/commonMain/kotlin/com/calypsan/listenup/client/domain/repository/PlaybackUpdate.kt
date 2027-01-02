package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.client.domain.model.PlaybackPosition

/**
 * Sealed hierarchy describing every distinct write pattern that can mutate a
 * book's playback position. Funnels every write — player events, user commands,
 * cross-device firehose merges — through a single repository entry point
 * ([PlaybackPositionRepository.savePlaybackState]).
 *
 * The player-event variants describe distinct semantic
 * intents even when their persistence shapes overlap (e.g., Position /
 * PlaybackPaused / PeriodicUpdate all save position+speed but represent
 * different events). Three additional variants (MarkComplete / DiscardProgress /
 * Restart) describe user commands from BookDetail menu actions.
 *
 * The five preference variants (Speed, SpeedReset, VolumeBoost, BoostReset, MeasuredGain) are not claims about
 * place. Their `positionMs` is where the player is while the listener is listening, and null otherwise: the player
 * of a resting book may be behind another device, so the stored row then keeps its own place.
 *
 * The updates that say where the listener is ([PlaybackStarted], [PeriodicUpdate], [RestingPlace]) also say what they
 * are playing: `readingOrderEntryId` is the part of the book in a reading order, or null for the book itself.
 *
 * Single-writer ownership rule: every mutation of `playback_positions` MUST
 * route through one of these variants. Adding a new write pattern means adding
 * a new variant — the sealed `when` exhaustiveness compile-error reminds every
 * consumer to handle it.
 */
sealed interface PlaybackUpdate {
    /** Periodic position save (no session-state side effects). */
    data class Position(
        val positionMs: Long,
        val speed: Float,
    ) : PlaybackUpdate

    /** Explicit user-driven speed change. Sets hasCustomSpeed = [custom]. */
    data class Speed(
        val positionMs: Long?,
        val speed: Float,
        val custom: Boolean,
    ) : PlaybackUpdate

    /** User reset to global default speed. Sets hasCustomSpeed = false. */
    data class SpeedReset(
        val positionMs: Long?,
        val defaultSpeed: Float,
    ) : PlaybackUpdate

    /** Explicit user-driven volume-boost change. Sets hasCustomBoost = [custom]. */
    data class VolumeBoost(
        val boostDb: Float,
        val custom: Boolean,
        val positionMs: Long?,
    ) : PlaybackUpdate

    /** User reset to global default volume boost. Sets hasCustomBoost = false. */
    data class BoostReset(
        val defaultBoostDb: Float,
        val positionMs: Long?,
    ) : PlaybackUpdate

    /** Loudness measurement arrived for this book. Sets ONLY measuredGainDb — never hasCustomBoost. */
    data class MeasuredGain(
        val gainDb: Float,
        val positionMs: Long?,
    ) : PlaybackUpdate

    /** Player started playback. Records startedAt if currently null. */
    data class PlaybackStarted(
        val positionMs: Long,
        val speed: Float,
        val readingOrderEntryId: String? = null,
    ) : PlaybackUpdate

    /** Player paused. */
    data class PlaybackPaused(
        val positionMs: Long,
        val speed: Float,
    ) : PlaybackUpdate

    /**
     * Periodic flush during active playback (every 5-10 s, by platform). [reachesPartEnd] says that the listener has got
     * to the end of the part they play, heard or skipped, which finishes it. [positionMs] doesn't always tell: the last
     * part of a book rests at its beginning.
     */
    data class PeriodicUpdate(
        val positionMs: Long,
        val speed: Float,
        val readingOrderEntryId: String? = null,
        val reachesPartEnd: Boolean = false,
    ) : PlaybackUpdate

    /**
     * The place a book that is not being played was left at: [positionMs], where the listener was at [observedAt].
     * Only a retry of what the pause already recorded, so it never outranks newer listening: it is stored, and sent
     * to the server, only when the stored row is older than [observedAt]. A null [observedAt] means nobody here saw
     * the listener leave, which can only fill in a book with no row yet.
     *
     * [finished] says the place is past the story, in the end credits; the book is then finished under the same
     * condition, with [positionMs] at its end.
     */
    data class RestingPlace(
        val positionMs: Long,
        val observedAt: Long?,
        val finished: Boolean,
        val readingOrderEntryId: String? = null,
    ) : PlaybackUpdate

    /** Player reached end of book. Sets isFinished = true; queues MarkComplete pending-op. */
    data class BookFinished(
        val finalPositionMs: Long,
    ) : PlaybackUpdate

    /** User command: mark complete from BookDetail menu. */
    data class MarkComplete(
        val startedAt: Long?,
        val finishedAt: Long?,
    ) : PlaybackUpdate

    /**
     * The reader said at [atMs] that hearing all its parts has finished this book. Finishes it as of then and answers the
     * question they were asked, in one write. It may be saved later, so it gives way to listening on another device that
     * came in since: then it changes nothing, and the question stays open.
     */
    data class FinishedByParts(
        val atMs: Long,
    ) : PlaybackUpdate

    /** User command: discard progress (reset to 0 + isFinished=false). */
    data object DiscardProgress : PlaybackUpdate

    /**
     * A new listen-through begins at [positionMs]: 0 when the book starts over, or where playback begins, as after a
     * jump. isFinished=false; resets startedAt to now — new reading session. The place goes with it in one write, or
     * other devices would have the book at 0 until the next save, and for good if none came.
     */
    data class Restart(
        val positionMs: Long,
    ) : PlaybackUpdate

    /**
     * User command: dismiss Home's "just finished" card for this book on every device (spec S2), at [atMs]. Sets only
     * the dismissal, and only upward; never touches position, finish or lastPlayedAt — dismissing is not listening.
     */
    data class DismissFinishedCard(
        val atMs: Long,
    ) : PlaybackUpdate

    /**
     * The reader answered, or left alone, the question whether they have finished this book, which they get once they
     * finished all its parts. It isn't asked again on any device unless they discard their progress after [atMs]. Never
     * touches position, finish or lastPlayedAt.
     */
    data class SettlePartsQuestion(
        val atMs: Long,
    ) : PlaybackUpdate

    /**
     * Undo a jump: the book goes back to [place], its finish and dates included, or to not started when it had no
     * place (null). It wins over what the jump itself saved, here and on every other device, but not over what another
     * device has saved since. Speed and boost are left as they are. Parts of the book finished only by getting to their
     * ends since [jumpedAtMs], when the jump was made, are not finished any more.
     */
    data class PutBack(
        val place: PlaybackPosition?,
        val jumpedAtMs: Long? = null,
    ) : PlaybackUpdate
}
