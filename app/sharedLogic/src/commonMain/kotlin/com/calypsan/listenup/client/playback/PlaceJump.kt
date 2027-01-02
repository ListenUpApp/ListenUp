package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.resubscribeOnFailure
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.model.listenerId
import com.calypsan.listenup.client.domain.readingorder.savedPlaceOf
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPrepareRepository
import com.calypsan.listenup.client.domain.repository.ServerSupport
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId
import kotlin.math.abs
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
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
 * others have nothing left to undo. A point whose offer has ended is gone from [undoPoints], so no later jump can
 * share it: the next one starts from the place and the finish the book has then. A process-lifetime object, like the
 * [PlayerSession] it drives: an Undo still works after the screen that offered it has gone.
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
    private val partsOnRecord: PartsOnRecord,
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
        val part = if (standing?.playheadBeside(place) == null) partAt(place) else standing.part
        return standsAt.takeIf { it.isPlaceLostTo(toMs, part) }
    }

    /** Play [bookId] from [toMs], and answer the way back. */
    fun jump(
        bookId: BookId,
        toMs: Long,
    ): JumpUndo {
        val point = undoPointFor(bookId)
        progressTracker.noteJump(bookId, toMs)
        session.playBook(bookId, toMs)
        return undoOf(point, goesOnAt = { toMs }) { toMs }
    }

    /** [placeLostBy] for playing [part], which goes on where it was left. One that plays already loses nothing. */
    suspend fun placeLostBy(part: PlayingPart): Long? {
        val standing = session.wayBack.standing
        if (standing?.isPlaying == true && standing.part?.entryId == part.entryId) return null
        val saved = (positions.get(part.bookId) as? AppResult.Success)?.data
        return placeLostBy(part.bookId, goesOnAt(part, saved))
    }

    /** Where playing [part] goes on with its book left at [saved]. */
    private suspend fun goesOnAt(
        part: PlayingPart,
        saved: PlaybackPosition?,
    ): Long =
        partsOnRecord.lastPlaceIn(
            part = part,
            saved = saved?.run { savedPlaceOf(positionMs, effectiveLastPlayedAtMs, readingOrderEntryId) },
        ) ?: part.startMs

    /** Whether a jump into [bookId] made now could be taken back with the connected server, live. */
    fun observeCanTakeBack(bookId: BookId): Flow<Boolean> =
        combine(
            support.observe(ServerFeature.UNDO_RELISTEN),
            positions.observe(bookId),
        ) { undoesFinishes, place -> undoesFinishes || place?.isFinished != true }.distinctUntilChanged()

    /** Play [part], and answer the way back to what its book and the player were doing. */
    fun playPart(part: PlayingPart): JumpUndo {
        val point = undoPointFor(part.bookId)
        session.partPlay.play(part)
        // Where it starts is known only once it is loaded.
        var startedAtMs: Long? = null
        return undoOf(
            point = point,
            goesOnAt = { place ->
                val isOwnPlace = place.readingOrderEntryId == part.entryId.value
                if (point.hadLoaded(part) && (isOwnPlace || !point.isOutrun)) null else goesOnAt(part, place)
            },
        ) { positionMs ->
            // The first position heard of may still be from before the load. Far from it is where the part really starts.
            startedAtMs?.takeIf { abs(positionMs - it) <= HEARD_TO_SETTLE_MS } ?: positionMs.also { startedAtMs = it }
        }
    }

    /** Play [part], which its book was left in: picked as the book, or to hear it again. That leaves no place behind. */
    fun goOnWith(part: PlayingPart) {
        session.partPlay.play(part)
    }

    /** Play [part] from its beginning, and answer the way back, as [playPart] does. */
    fun startPartOver(part: PlayingPart): JumpUndo {
        val point = undoPointFor(part.bookId)
        progressTracker.noteJump(part.bookId, part.startMs)
        session.partPlay.startOver(part)
        return undoOf(point, goesOnAt = { part.startMs }) { part.startMs }
    }

    /**
     * The way back from the jump of [point]. [goesOnAt] answers where that starts with the book left at a place, or null
     * when it goes on with what was loaded; [startedAt] answers where it starts, given a place the player has it at.
     */
    private fun undoOf(
        point: UndoPoint,
        goesOnAt: suspend (PlaybackPosition) -> Long?,
        startedAt: (positionMs: Long) -> Long,
    ): JumpUndo {
        jumpCount.value = point.number
        return JumpUndo(
            playing = {
                // A jump inside the playing book may play before its old place has been read, and Undo hangs on that.
                point.kept.awaitRead()
                playsFrom(point.bookId, startedAt) { latest -> latest == point.number && point in undoPoints }
                    .also { findPartOf(point.origin) }
            },
            left = { placeLeftBy(point, goesOnAt) },
            offered = { point in undoPoints && canPutBack(point.kept.origin) },
            spent = {
                awaitSpent(point)
                withdraw(point)
            },
            closed = { withdraw(point) },
            takeBack = { if (point in undoPoints && point.isOwn()) goBackTo(point) },
        )
    }

    /** Looks up the part that the place before the jump of [origin] is in: there is no time for that inside an Undo. */
    private suspend fun findPartOf(origin: UndoPoint) {
        val place = origin.kept.place
        origin.partOfPlace = place?.let { partAt(it) }?.copy(chosenAtMs = place.effectiveLastPlayedAtMs)
    }

    /** The part of its book that [place] was reached in, or null when that is the book itself. */
    private suspend fun partAt(place: PlaybackPosition): PlayingPart? =
        place.readingOrderEntryId?.let { partsOnRecord.find(ReadingOrderEntryId(it)) }

    /** The place in the book that the jump of [point] left, unless that is where it goes on, or the book was finished. */
    private suspend fun placeLeftBy(
        point: UndoPoint,
        goesOnAt: suspend (PlaybackPosition) -> Long?,
    ): Long? {
        point.kept.awaitRead()
        val origin = point.origin
        findPartOf(origin)
        val place = origin.kept.place?.takeUnless { it.isFinished } ?: return null
        val startMs = goesOnAt(place) ?: return null
        val leftMs = origin.playheadMs ?: place.positionMs
        val part = if (origin.playheadMs == null) origin.partOfPlace else origin.standing?.part
        return leftMs.takeIf { it.isPlaceLostTo(startMs, part) }
    }

    /**
     * Waits until [bookId] plays from where it [startedAt]: sound has moved on from there, or the book is over because there was
     * nothing left to play. False once it can't any more: the jump no longer [stands], with another one made since or
     * an Undo pressed, or another book was played, or nothing has played for [START_WAIT].
     */
    private suspend fun playsFrom(
        bookId: BookId,
        startedAt: (positionMs: Long) -> Long,
        stands: (latest: Int) -> Boolean,
    ): Boolean =
        withTimeoutOrNull(START_WAIT) {
            combine(jumpCount, session.state, session.positionMs) { latest, _, positionMs ->
                when {
                    !stands(latest) || session.currentBookId != bookId -> false
                    hasPlayed(bookId) { abs(positionMs - startedAt(positionMs)) } -> true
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
            ) { isLive, _, _, isOvertaken -> isLive && point.isOwn() && !isOvertaken }.first { !it }
    }

    /**
     * Answers, whenever it is asked, whether the listener signed in now still is: another's place or finish must never
     * land in this one's book.
     */
    fun sameListener(): () -> Boolean {
        val listenerId = authSession.authState.value.listenerId
        val signOuts = session.signOuts.value
        // The next sign-out ends it, while listenerId still stands.
        return { signOuts == session.signOuts.value && listenerId == authSession.authState.value.listenerId }
    }

    private fun hasPlayed(
        bookId: BookId,
        movedMs: () -> Long,
    ): Boolean {
        val loaded = session.loadedNow?.takeIf { it.bookId == bookId && it.isEngineBound } ?: return false
        val isPlaying = loaded.phase == PlayerPhase.Playing || loaded.phase == PlayerPhase.SleepFading
        return loaded.phase == PlayerPhase.Finished || (isPlaying && movedMs() in HEARD_TO_TELL_MS..HEARD_TO_SETTLE_MS)
    }

    /** A point for a jump into [bookId] now. While the listener has not settled there, it shares the last one's place. */
    private fun undoPointFor(bookId: BookId): UndoPoint {
        val heardMs = progressTracker.listen.heardMs(bookId)
        undoPoints.removeAll { !it.isOwn() }
        val earlier = undoPoints.lastOrNull { it.bookId == bookId && heardMs - it.heardMs < HEARD_TO_SETTLE_MS }
        return UndoPoint(
            number = jumpCount.value + 1,
            earlier = earlier,
            isOwn = sameListener(),
            kept = places.placeBefore(bookId, earlier?.kept),
            standing = session.wayBack.standing,
            heardMs = heardMs,
        ).also(undoPoints::add)
    }

    /**
     * The offer to undo the jump of [point] has ended, so there is nothing to go back to any more: not for it, nor for
     * the next jump. A jump made since finds out for itself whether it still can be undone.
     */
    private fun withdraw(point: UndoPoint) {
        undoPoints.removeAll { it.bookId == point.bookId && it.number in point.origin.number..point.number }
    }

    private fun goBackTo(point: UndoPoint) {
        val origin = point.origin
        // Going further back takes the later jumps into this book with it.
        undoPoints.removeAll { it.bookId == point.bookId && it.number >= origin.number }

        val isStillLoaded = session.currentBookId == point.bookId
        val isFinished = origin.kept.place?.isFinished == true
        val movedBack = point.heldStanding?.let { moveBackTo(it, isFinished) } == true
        places.putBack(
            before = point.kept,
            livePositionMs = { point.origin.playheadMs },
            keepsPlaying = movedBack,
        ) { point.isOwn() }
        // Once the listener has moved on to another book, the player is theirs: only the place goes back.
        if (movedBack || !isStillLoaded) return
        val before = point.playerBefore
        session.wayBack.returnTo(
            bookId = before?.bookId ?: point.bookId,
            isPlaying = before?.isPlaying == true,
            playedAs = if (point.isAsPlaced) origin.partOfPlace else before?.part,
            isAsPlaced = point.isAsPlaced,
        )
    }

    private fun moveBackTo(
        standing: PlayerStanding,
        isFinished: Boolean,
    ): Boolean {
        if (isFinished) standing.positionMs?.let { progressTracker.noteStillFinished(standing.bookId, it) }
        return session.wayBack.moveBackTo(standing)
    }
}

/**
 * Where a listener was before they jumped into a book.
 *
 * @property number which jump this was, counting them all.
 * @property earlier the jump into the same book before this one, when that is still offered back.
 * @property isOwn whether they are still the one signed in.
 * @property kept the place the book had.
 * @property standing the player as it stood, or null when it was empty.
 * @property heardMs how much of the book had been heard, in all.
 */
private class UndoPoint(
    val number: Int,
    private val earlier: UndoPoint?,
    val isOwn: () -> Boolean,
    val kept: PlaceBefore,
    val standing: PlayerStanding?,
    val heardMs: Long,
) {
    val bookId: BookId get() = kept.bookId

    /** The jump before this one, when both go back to the same place. */
    private val shared: UndoPoint? get() = earlier?.takeIf { kept.origin === it.kept.origin }

    /** This jump and those before it that share its place, newest first. */
    private val sharing: Sequence<UndoPoint> get() = generateSequence(this, UndoPoint::shared)

    /** The jump whose place an undo goes back to: the first of those that share it. */
    val origin: UndoPoint get() = sharing.last()

    /** The player as it stood in the same book, or null when it had another book or none. */
    private val standingInBook: PlayerStanding? get() = standing?.takeIf { it.bookId == bookId }

    /** The player as it stood before the last jump that came from outside the book, of those that share the place. */
    val playerBefore: PlayerStanding?
        get() = (sharing.firstOrNull { it.standingInBook == null } ?: origin).standing

    /** The part that the place in [kept] is in, once it has been looked up. */
    var partOfPlace: PlayingPart? = null
        get() = field?.takeIf { it.entryId.value == kept.place?.readingOrderEntryId }

    /** Whether the place to go back to says what the book is played as then, and not what the player had it as. */
    val isAsPlaced: Boolean
        get() {
            val before = playerBefore ?: return true
            val place = origin.kept.place
            if (before.bookId != bookId || place == null) return false
            return (!before.isPlaying || origin.kept.fromElsewhere != null) && before.isOutdatedBy(place)
        }

    /** The playhead at the jump, where it knows better than the saved place; null where the saved place does. */
    val playheadMs: Long?
        get() = standingInBook?.takeIf { kept.fromElsewhere == null }?.playheadBeside(kept.saved)

    /** Whether the player had [part] loaded before the first of the jumps that share the place. */
    fun hadLoaded(part: PlayingPart): Boolean = origin.standingInBook?.part?.entryId == part.entryId

    /** Whether the book then had a newer place than the player had it at: another device listened on. */
    val isOutrun: Boolean get() = origin.run { standingInBook != null && playheadMs == null }

    /**
     * Where to move the player when it still holds the book, or null when only a fresh load will do: the player had
     * another book, or none ready, or the place to go back to is a finish it rested at, came from another device or is one
     * in something else of the book than the player had.
     */
    val heldStanding: PlayerStanding?
        get() {
            val held = origin.standingInBook?.takeIf { it.isHeld && playerBefore?.bookId == bookId } ?: return null
            if (isAsPlaced) return null
            val place = origin.kept.place
            if (origin.kept.fromElsewhere != null || (place?.isFinished == true && !held.isPlaying)) return null
            return held.copy(positionMs = origin.playheadMs ?: place?.positionMs)
        }
}

/**
 * This standing's playhead, unless the saved [place] knows better. A playing book is ahead of its last save. A paused
 * one was saved as it paused, so a row far from its playhead is newer: another device listened on.
 */
private fun PlayerStanding.playheadBeside(place: PlaybackPosition?): Long? =
    positionMs?.takeIf { isPlaying || place == null || abs(it - place.positionMs) <= NEWER_POSITION_TOLERANCE_MS }

/**
 * Whether going on from [toMs] loses this place, reached in [part] or, without one, in the book itself. A part that has
 * ended, or has only been opened, holds no place: there is nothing in it to come back to.
 */
private fun Long.isPlaceLostTo(
    toMs: Long,
    part: PlayingPart?,
): Boolean = this > 0L && abs(this - toMs) > NEWER_POSITION_TOLERANCE_MS && part?.isPartwayAt(this) != false

/** The way back from one jump: see [PlaceJump]. Only the first [undo] does anything. */
class JumpUndo internal constructor(
    private val playing: suspend () -> Boolean,
    private val left: suspend () -> Long?,
    private val offered: () -> Boolean,
    private val spent: suspend () -> Unit,
    private val closed: () -> Unit,
    takeBack: () -> Unit,
) {
    private var pending: (() -> Unit)? = takeBack

    /** Waits until the book plays from the place it was sent to. False when it won't: the player says why. */
    suspend fun awaitPlaying(): Boolean = playing()

    /** The place in the book that was left, in milliseconds, or null when none was lost: that is known in a moment. */
    internal suspend fun placeLeft(): Long? = left()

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

    /**
     * The listener closed the offer of [undo]: the jump stands, and the next one's Undo goes back to where they are by
     * then, not to before this one.
     */
    fun letGo() {
        pending = null
        closed()
    }

    /** Put the book back where it was, and the player back to what it was doing. */
    fun undo() {
        val takeBack = pending ?: return
        pending = null
        takeBack()
    }
}
