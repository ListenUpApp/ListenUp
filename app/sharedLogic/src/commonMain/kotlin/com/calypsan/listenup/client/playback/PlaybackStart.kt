package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.model.Chapter

/**
 * Where a load starts, as the listener asked for it. The preparer turns it into a book position only after
 * reconciling this device's saved position with the server's (newer wins), so nothing asked for before Play
 * can resume from a stale local row and overwrite another device's progress.
 */
sealed interface PlaybackStart {
    /** The reconciled saved position, backed up by auto-rewind (a plain Play, a Retry, Listen again). */
    data object Resume : PlaybackStart

    /**
     * Where the book was, to go on as before: [Resume], except that a finished book goes on from its saved place and
     * stays finished, where a Play would start it over.
     */
    data object GoOn : PlaybackStart

    /**
     * The part of the book the listener picked just now: from the last place they reached in it, or from its beginning
     * when they are done with it. Once it is loaded it goes on by [Resume].
     */
    data object Part : PlaybackStart

    /**
     * Exactly [positionMs], book-relative: a place the listener picked (a chapter tap, the scrubber), or where the
     * engine was. [isGoingOn] when a failure broke off their listen, which goes on from there as before ([GoOn]).
     */
    data class At(
        val positionMs: Long,
        val isGoingOn: Boolean = false,
    ) : PlaybackStart

    /**
     * [moves] made from where the listener is (skips, previous/next chapter) on a book not yet prepared,
     * replayed in order from the reconciled saved position, with no auto-rewind.
     */
    data class Moved(
        val moves: List<PlaybackMove>,
    ) : PlaybackStart
}

/** Whether this start goes on with a listen, so that a finished book stays finished. */
internal val PlaybackStart.goesOn: Boolean
    get() = this == PlaybackStart.GoOn || (this is PlaybackStart.At && isGoingOn)

/** One relative move, measured from wherever the listener is when it is applied. */
sealed interface PlaybackMove {
    /** [deltaMs] of book time: negative is back. Already scaled by the speed at the moment of the skip. */
    data class Skip(
        val deltaMs: Long,
    ) : PlaybackMove

    /** The current chapter's start once it has run for more than 3 s, else the previous chapter's. */
    data object PreviousChapter : PlaybackMove

    /** The next chapter's start; nothing at the last chapter. */
    data object NextChapter : PlaybackMove
}

/**
 * Where [moves] land from [fromMs] in a book of [durationMs] with [chapters]. Pure; the one replay, used both
 * for what a not-prepared book shows and, inside the preparer, for where it starts. Clamped into the book, or into the
 * [part] of it that plays.
 */
internal fun landingMs(
    fromMs: Long,
    moves: List<PlaybackMove>,
    chapters: List<Chapter>,
    durationMs: Long,
    part: PlayingPart? = null,
): Long {
    val firstMs = part?.startMs ?: 0L
    val lastMs = part?.stopMs ?: (durationMs - 1).coerceAtLeast(0L)
    return moves
        .fold(fromMs.coerceIn(firstMs, lastMs)) { at, move ->
            when (move) {
                is PlaybackMove.Skip -> at + move.deltaMs
                PlaybackMove.PreviousChapter -> ChapterNavigation.previousStartMs(at, chapters) ?: at
                PlaybackMove.NextChapter -> ChapterNavigation.nextStartMs(at, chapters) ?: part?.stopMs ?: at
            }.coerceIn(firstMs, lastMs)
        }
}

/** This start with [move] added: a picked place moves at once (it is already absolute); anything else is replayed. */
internal fun PlaybackStart.then(
    move: PlaybackMove,
    chapters: List<Chapter>,
    durationMs: Long,
    part: PlayingPart? = null,
): PlaybackStart =
    when (this) {
        PlaybackStart.Resume, PlaybackStart.GoOn, PlaybackStart.Part -> {
            PlaybackStart.Moved([move])
        }

        is PlaybackStart.Moved -> {
            PlaybackStart.Moved(moves + move)
        }

        is PlaybackStart.At -> {
            copy(
                positionMs =
                    landingMs(
                        fromMs = positionMs,
                        moves = [move],
                        chapters = chapters,
                        durationMs = durationMs,
                        part = part,
                    ),
            )
        }
    }
