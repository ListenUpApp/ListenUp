package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.resubscribeOnFailure
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.listenerId
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPrepareRepository
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.core.BookId
import kotlin.math.abs
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.withTimeoutOrNull

/**
 * How much is heard at a new place before it is the listener's place in the book. Until then they are still looking
 * around, and Undo takes them back to where they were before the first of their jumps.
 */
internal const val HEARD_TO_SETTLE_MS = 60_000L

/**
 * How far the playhead has moved once a jump is heard. A player that still loads or has stalled reports the place it
 * was sent to, give or take a few milliseconds.
 */
private const val HEARD_TO_TELL_MS = 250L

/** How long a jump may take to play, a server converting the book first included. */
private val START_WAIT = 2.minutes

/**
 * Plays a book from a place the listener picked out of their history, and can take it back.
 *
 * A jump overwrites the place of the book it goes into, so the place is kept first, and [JumpUndo] puts it back.
 * Several jumps in one book share the place kept at the first ([HEARD_TO_SETTLE_MS]), and once that is put back the
 * others have nothing left to undo. A process-lifetime object, like the [PlayerSession] it drives: an Undo still works
 * after the screen that offered it has gone.
 *
 * Called on the player's thread, inside the tap: a browser only lets a page start sound there.
 */
internal class PlaceJump(
    private val session: PlayerSession,
    private val progressTracker: ProgressTracker,
    private val positions: PlaybackPositionRepository,
    private val server: PlaybackPrepareRepository,
    private val support: ServerSupport,
    private val books: BookRepository,
    private val authSession: AuthSession,
) {
    private val places: PlaceGuard get() = progressTracker.places

    /** What can still be undone, oldest first. */
    private val undoPoints = mutableListOf<UndoPoint>()

    /** How many jumps have been made: one that is not the latest any more can't come to play. */
    private val jumpCount = MutableStateFlow(0)

    /**
     * The place in [bookId] that playing it from [toMs] would lose, or null when none would be: it was never started,
     * it is finished, or it already stands there. Asks the server too, briefly, for a place another device got to.
     */
    suspend fun placeLostBy(
        bookId: BookId,
        toMs: Long,
    ): Long? {
        val standing = session.wayBack.standing?.takeIf { it.bookId == bookId }
        val here = (positions.get(bookId) as? AppResult.Success)?.data
        // A book playing here is wherever it is playing.
        val elsewhere =
            if (standing?.isPlaying == true) {
                null
            } else {
                (server.getPosition(bookId) as? AppResult.Success)?.data?.toPlace()
            }
        val place = newerPlace(here, elsewhere)?.takeUnless { it.isFinished } ?: return null
        val standsAt = standing?.playheadBeside(place) ?: place.positionMs
        return standsAt.takeIf { it > 0L && abs(it - toMs) > NEWER_POSITION_TOLERANCE_MS }
    }

    /** Play [bookId] from [toMs], and answer the way back. */
    fun jump(
        bookId: BookId,
        toMs: Long,
    ): JumpUndo {
        val point = undoPointFor(bookId)
        progressTracker.noteJump(bookId, toMs)
        session.playBook(bookId, toMs)
        val number = jumpCount.updateAndGet { it + 1 }
        return JumpUndo(
            playing = {
                // A jump inside the playing book may play before its old place has been read, and Undo hangs on that.
                point.kept.awaitRead()
                playsFrom(bookId, toMs) { latest -> latest == number && point in undoPoints }
            },
            offered = { point in undoPoints && canPutBack(point.kept) },
            spent = { awaitSpent(point) },
            takeBack = { if (point in undoPoints && isOwn(point)) goBackTo(point) },
        )
    }

    /**
     * Waits until [bookId] plays from [toMs]: sound has moved on from there, or the book is over because there was
     * nothing left to play. False once it can't any more: the jump no longer [stands], with another one made since or
     * an Undo pressed, or another book was played, or nothing has played for [START_WAIT].
     */
    private suspend fun playsFrom(
        bookId: BookId,
        toMs: Long,
        stands: (latest: Int) -> Boolean,
    ): Boolean =
        withTimeoutOrNull(START_WAIT) {
            combine(jumpCount, session.state, session.positionMs) { latest, _, positionMs ->
                when {
                    !stands(latest) || session.currentBookId != bookId -> false
                    hasPlayed(bookId, movedMs = abs(positionMs - toMs)) -> true
                    else -> null
                }
            }.filterNotNull().first()
        } ?: false

    /**
     * Whether the server takes [kept] back for what it is. Any place that is not a finish is an ordinary save to it; one
     * that couldn't be told yet may be a finish.
     */
    private fun canPutBack(kept: PlaceBefore): Boolean =
        support.supports(ServerFeature.UNDO_RELISTEN) || (kept.read != null && kept.place?.isFinished != true)

    /**
     * Waits until [point] is out of reach: its book is not in the library any more, its listener has signed out, or the
     * book has a newer place than the jump left it, which stands.
     */
    private suspend fun awaitSpent(point: UndoPoint) {
        val _ =
            combine(
                flow = books.observeIsBookLive(point.bookId.value).resubscribeOnFailure("placeJump.book"),
                flow2 = authSession.authState,
                flow3 = session.signOuts,
                flow4 = places.observeOvertaken(point.kept).resubscribeOnFailure("placeJump.place"),
            ) { isLive, _, _, isOvertaken -> isLive && isOwn(point) && !isOvertaken }.first { !it }
    }

    /** Whether the listener who made [point] is the one signed in: another's place must never land in this one's book. */
    private fun isOwn(point: UndoPoint): Boolean =
        point.signOuts == session.signOuts.value && point.listenerId == authSession.authState.value.listenerId

    private fun hasPlayed(
        bookId: BookId,
        movedMs: Long,
    ): Boolean {
        val loaded = session.loadedNow?.takeIf { it.bookId == bookId && it.isEngineBound } ?: return false
        val isPlaying = loaded.phase == PlayerPhase.Playing || loaded.phase == PlayerPhase.SleepFading
        return loaded.phase == PlayerPhase.Finished || (isPlaying && movedMs in HEARD_TO_TELL_MS..HEARD_TO_SETTLE_MS)
    }

    /** The point the last jump into [bookId] made, while the listener has not settled there since; else a new one. */
    private fun undoPointFor(bookId: BookId): UndoPoint {
        val standing = session.wayBack.standing
        val heardMs = progressTracker.heardMs(bookId)
        undoPoints.removeAll { !isOwn(it) }
        val open = undoPoints.lastOrNull { it.bookId == bookId && heardMs - it.heardMs < HEARD_TO_SETTLE_MS }
        if (open == null) {
            return UndoPoint(
                listenerId = authSession.authState.value.listenerId,
                signOuts = session.signOuts.value,
                kept = places.placeBefore(bookId),
                standingInBook = standing?.takeIf { it.bookId == bookId },
                playerBefore = standing,
                heardMs = heardMs,
            ).also(undoPoints::add)
        }
        places.checkStillCurrent(open.kept)
        open.heardMs = heardMs
        // Another book has been on the player since: that is where this jump leaves from.
        if (standing?.bookId != bookId) open.playerBefore = standing
        return open
    }

    private fun goBackTo(point: UndoPoint) {
        // Going further back takes the later jumps into this book with it.
        val undone = undoPoints.dropWhile { it !== point }.filter { it.bookId == point.bookId }
        undoPoints.removeAll(undone)

        val isStillLoaded = session.currentBookId == point.bookId
        val playheadMs = point.playheadMs
        val movedBack = point.heldStanding?.let(session.wayBack::moveBackTo) == true
        places.putBack(point.kept, livePositionMs = playheadMs, keepsPlaying = movedBack) { isOwn(point) }
        // Once the listener has moved on to another book, the player is theirs: only the place goes back.
        if (movedBack || !isStillLoaded) return
        val before = point.playerBefore
        session.wayBack.returnTo(before?.bookId ?: point.bookId, isPlaying = before?.isPlaying == true)
    }
}

/**
 * Where a listener was before they jumped into a book.
 *
 * @property listenerId who they are.
 * @property signOuts how many sign-outs there had been. The next one ends this, while [listenerId] still stands.
 * @property kept the place the book had.
 * @property standingInBook the player as it stood in the same book, or null when it had another book or none.
 * @property playerBefore the player as it stood before the last jump that came from outside the book; null when empty.
 * @property heardMs how much of the book had been heard, in all, at the last jump into it.
 */
private class UndoPoint(
    val listenerId: String?,
    val signOuts: Int,
    val kept: PlaceBefore,
    val standingInBook: PlayerStanding?,
    var playerBefore: PlayerStanding?,
    var heardMs: Long,
) {
    val bookId: BookId get() = kept.bookId

    /** The playhead at the jump, where it knows better than the saved place; null where the saved place does. */
    val playheadMs: Long?
        get() = standingInBook?.takeIf { kept.fromElsewhere == null }?.playheadBeside(kept.saved)

    /**
     * Where to move the player when it still holds the book, or null when only a fresh load will do: the player had
     * another book, or none ready, or the place to go back to is a finish or came from another device.
     */
    val heldStanding: PlayerStanding?
        get() {
            val stoodHere =
                playerBefore?.bookId == bookId && kept.place?.isFinished != true && kept.fromElsewhere == null
            val held = standingInBook?.takeIf { it.isHeld && stoodHere } ?: return null
            return held.copy(positionMs = playheadMs ?: kept.saved?.positionMs)
        }
}

/**
 * This standing's playhead, unless the saved [place] knows better. A playing book is ahead of its last save. A paused
 * one was saved as it paused, so a row far from its playhead is newer: another device listened on.
 */
private fun PlayerStanding.playheadBeside(place: PlaybackPosition?): Long? =
    positionMs?.takeIf { isPlaying || place == null || abs(it - place.positionMs) <= NEWER_POSITION_TOLERANCE_MS }

/** The way back from one jump: see [PlaceJump]. Only the first [undo] does anything. */
class JumpUndo internal constructor(
    private val playing: suspend () -> Boolean,
    private val offered: () -> Boolean,
    private val spent: suspend () -> Unit,
    takeBack: () -> Unit,
) {
    private var pending: (() -> Unit)? = takeBack

    /** Waits until the book plays from the place it was sent to. False when it won't: the player says why. */
    suspend fun awaitPlaying(): Boolean = playing()

    /**
     * Whether to offer [undo]: false when the connected server would take it for something else. Ask once
     * [awaitPlaying] has answered, since only then is the place to go back to known for certain.
     */
    fun canUndo(): Boolean = offered()

    /**
     * Waits until [undo] can't do what it says any more, so that an offer of it goes: the book has left the library, the
     * listener has signed out, which connecting to another server does too, or the book has a newer place by now: another
     * device got further, or it was marked finished.
     */
    suspend fun awaitSpent() {
        spent()
    }

    /** Put the book back where it was, and the player back to what it was doing. */
    fun undo() {
        val takeBack = pending ?: return
        pending = null
        takeBack()
    }
}
