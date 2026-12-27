package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.BookId
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.update
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * The listen on this device, as [ProgressTracker] is told of it: which book plays, or where one rests and since when, and
 * how long each book has played.
 */
internal class ListenSession(
    private val nowMillis: () -> Long,
) {
    val state: StateFlow<SessionState>
        field = MutableStateFlow<SessionState>(SessionState.Idle)

    /** How long each book has been playing in the listens that have ended; [heardMs] adds the one under way. */
    private val heardBefore = atomic(emptyMap<BookId, Long>())

    /** The rate of the listen; 1.0 when there is none. */
    val speed: Float
        get() =
            when (val s = state.value) {
                is SessionState.Active -> s.speed
                is SessionState.Paused -> s.speed
                SessionState.Idle -> 1.0f
            }

    /** The session of [bookId] while it is playing; null when it is paused, or the session is another book's or none. */
    fun playing(bookId: BookId): SessionState.Active? =
        (state.value as? SessionState.Active)?.takeIf { it.bookId == bookId }

    /** The session of [bookId] while it is paused; null when it is playing, or the session is another book's or none. */
    fun paused(bookId: BookId): SessionState.Paused? =
        (state.value as? SessionState.Paused)?.takeIf { it.bookId == bookId }

    /** How long [bookId] has been playing on this device since the app started, in clock time. */
    fun heardMs(bookId: BookId): Long =
        (heardBefore.value[bookId] ?: 0L) + (playing(bookId)?.playedForMs(nowMillis()) ?: 0L)

    /** [bookId] plays from [positionMs], and takes over from the listen under way. */
    fun begin(
        bookId: BookId,
        positionMs: Long,
        speed: Float,
    ) {
        val now = nowMillis()
        close()
        state.value =
            SessionState.Active(
                bookId = bookId,
                playbackStartPositionMs = positionMs,
                playbackStartedAt = now,
                speed = speed,
            )
    }

    /** [bookId] rests at [positionMs] from now on: it was playing until then, or was paused short of there. */
    fun rest(
        bookId: BookId,
        positionMs: Long,
    ) {
        val now = nowMillis()
        if (playing(bookId) != null) close()
        state.update { current ->
            when {
                current is SessionState.Active && current.bookId == bookId -> {
                    SessionState.Paused(
                        bookId = current.bookId,
                        playbackStartPositionMs = current.playbackStartPositionMs,
                        playbackStartedAt = current.playbackStartedAt,
                        positionMs = positionMs,
                        restingSince = now,
                        speed = current.speed,
                    )
                }

                current is SessionState.Paused && current.bookId == bookId -> {
                    current.copy(positionMs = positionMs, restingSince = now)
                }

                else -> {
                    current
                }
            }
        }
    }

    /**
     * A paused [bookId] is at [positionMs]. When that is not where it was, the listener has moved it, and it has
     * rested there only since now. Not every platform reports such a move as it happens: Android's player can be
     * moved from a notification or a headset, so a save that finds it elsewhere is the first this hears of it.
     */
    fun foundAt(
        bookId: BookId,
        positionMs: Long,
    ) {
        val now = nowMillis()
        state.update { current ->
            val hasMoved =
                current is SessionState.Paused && current.bookId == bookId &&
                    !isSamePlace(current.positionMs, positionMs)
            if (hasMoved) current.copy(positionMs = positionMs, restingSince = now) else current
        }
    }

    /** A paused [bookId] was prepared again and sits at [startMs]. The listener didn't move it, so it rests as long as before. */
    fun preparedAt(
        bookId: BookId,
        startMs: Long,
    ) = state.update { current ->
        val paused = (current as? SessionState.Paused)?.takeIf { it.bookId == bookId }
        paused?.copy(positionMs = startMs) ?: current
    }

    /** [bookId], playing or paused, goes at [speed]. */
    fun changeSpeed(
        bookId: BookId,
        speed: Float,
    ) = state.update { current ->
        when {
            current is SessionState.Active && current.bookId == bookId -> current.copy(speed = speed)
            current is SessionState.Paused && current.bookId == bookId -> current.copy(speed = speed)
            else -> current
        }
    }

    /** The listen under way, if there is one, is over where nobody saw it end: nothing plays any more. */
    fun end() {
        if (state.value is SessionState.Active) finish()
    }

    /** Nothing is listened to any more: the book is finished. */
    fun finish() {
        close()
        state.value = SessionState.Idle
    }

    /** Adds the listen under way to [heardMs], as it ends or another one takes over from it. */
    private fun close() {
        val ending = state.value as? SessionState.Active ?: return
        val playedMs = ending.playedForMs(nowMillis())
        heardBefore.update { it + (ending.bookId to (it[ending.bookId] ?: 0L) + playedMs) }
    }
}

/** How long this listen has lasted at [nowMs]; never negative, whatever the clock did. */
private fun SessionState.Active.playedForMs(nowMs: Long): Long = (nowMs - playbackStartedAt).coerceAtLeast(0L)
