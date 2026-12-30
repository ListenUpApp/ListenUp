package com.calypsan.listenup.client.playback

import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.domain.FinishedPolicy
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine

/** How far a newer row must be from the paused playhead before Play moves to it; closer is the same place. */
internal const val NEWER_POSITION_TOLERANCE_MS = 5_000L

/** Signed stream URLs this close to lapsing count as lapsed: they would die a few minutes into the listen. */
internal const val STREAM_URL_EXPIRY_MARGIN_MS = 5 * 60_000L

/** How [PlayerSession] resumes a book the engine holds, paused. */
internal sealed interface ResumePlan {
    /**
     * Another device has since finished the book, or played it as something else, a part of it or the book itself: a load
     * decides, as Play on a finished book does.
     */
    data object DecideByLoad : ResumePlan

    /** The stream's signed URLs have lapsed: prepare the book again at [positionMs], which signs fresh ones. */
    data class Reprepare(
        val positionMs: Long,
    ) : ResumePlan

    /** Play the engine as it is, after a seek to [seekToMs] if set; [isPicked] when the listener picked it. */
    data class Resume(
        val seekToMs: Long?,
        val isPicked: Boolean,
    ) : ResumePlan
}

/**
 * Decides how [PlayerSession] resumes a book the engine holds, paused, which never prepares it ([plan]), and where it
 * starts one a failure stopped, which always does ([restart]). Touched only on the player scope.
 *
 * Another device may have listened on since this one paused. Sync wrote its row into Room, but the engine never
 * heard: resuming from the old playhead would make this device's next save the newest place everywhere and
 * overwrite that progress. So a newer row moves the engine there first. No network on the tap: the row is what sync
 * already delivered. And a stream whose signed URLs have lapsed (a tab left open overnight) would fail at its next
 * request, so it is prepared again instead.
 */
internal class HeldBookResume(
    private val engine: PlayerEngine,
    readout: PlayerReadout,
    private val parts: PlayingParts,
    private val nowMillis: () -> Long,
    private val goesOn: (BookId) -> Boolean,
) {
    private val engineBound: StateFlow<Boolean> = readout.engineBound
    private val pendingStart: StateFlow<PlaybackStart> = readout.pendingStart
    private val savedPosition: StateFlow<PlaybackPosition?> = readout.savedPosition
    private val durationMs: StateFlow<Long> = readout.durationMs

    /**
     * The newest position-row stamp this device accounts for on the engine-bound book: the row it bound with, then
     * its own saves. Null while the engine holds nothing for the stage. Written on the player scope, and read by whoever
     * asks what Play plays.
     */
    private val ownPositionStamp = MutableStateFlow<Long?>(null)

    /**
     * Keep [ownPositionStamp], for the session's lifetime. A row that changes while the engine plays, or that lands
     * within [NEWER_POSITION_TOLERANCE_MS] of the playhead, is this device's own save (the periodic tick, the pause,
     * a seek). A row that lands far from a paused playhead was written elsewhere and synced in: it is left newer.
     */
    suspend fun accountForOwnPositionWrites() {
        combine(engineBound, savedPosition) { bound, row -> bound to row }.collect { [bound, row] ->
            val own = ownPositionStamp.value
            ownPositionStamp.value =
                when {
                    !bound -> null
                    own == null -> row?.effectiveLastPlayedAtMs ?: Long.MIN_VALUE
                    row != null && isOwnPositionWrite(row) -> maxOf(own, row.effectiveLastPlayedAtMs)
                    else -> own
                }
        }
    }

    /**
     * How to resume [bookId] in a book of [durationMs]: from [startAtMs] when the listener picked a place, else from
     * a newer place another device saved, else from the playhead.
     */
    fun plan(
        bookId: BookId,
        startAtMs: Long?,
        durationMs: Long,
    ): ResumePlan {
        val newer = if (startAtMs == null) newerPositionFromElsewhere(bookId) else null
        if (newer != null && !isPlaceInWhatIsLoaded(newer)) return ResumePlan.DecideByLoad
        if (newer != null) ownPositionStamp.value = newer.effectiveLastPlayedAtMs
        val target = (startAtMs ?: newer?.positionMs)?.coerceIn(0L, (durationMs - 1).coerceAtLeast(0L))
        return if (streamUrlsHaveLapsed(bookId)) {
            ResumePlan.Reprepare(target ?: engine.positionMs.value)
        } else {
            ResumePlan.Resume(seekToMs = target, isPicked = startAtMs != null)
        }
    }

    /** Whether Play of [bookId], held and left at [place], goes on with what is loaded, and doesn't leave it to a load. */
    fun goesOnAsLoaded(
        bookId: BookId,
        place: PlaybackPosition?,
    ): Boolean = newerPositionFromElsewhere(bookId, place)?.let(::isPlaceInWhatIsLoaded) ?: true

    /** Whether [place] is where another device has got to in [bookId] since the player had it. */
    fun isPlaceFromElsewhere(
        bookId: BookId,
        place: PlaybackPosition?,
    ): Boolean = newerPositionFromElsewhere(bookId, place) != null

    /** Whether [newer] is a place to go on from in what its book is played as here. */
    private fun isPlaceInWhatIsLoaded(newer: PlaybackPosition): Boolean =
        !isOver(newer) && newer.readingOrderEntryId == parts.of(BookId(newer.bookId))?.run { entryId.value }

    /**
     * Where the listener's Play starts [loaded] when it has to be prepared: where they moved it since, else its saved
     * place. A finished book starts over, unless a failure broke off its listen, which no failed Retry or dismissal
     * ends. A finish on another device since does end it, and so does having nothing left to hear. A finished book that a
     * part of it was left for has not played since, so the chapter it was left for is where it starts.
     */
    fun startOnPlay(loaded: PlayerSessionState.Loaded): PlaybackStart {
        val part = parts.of(loaded.bookId)
        if (part != null && loaded.phase == PlayerPhase.Finished) return PlaybackStart.At(part.startMs)
        val isOver = newerPositionFromElsewhere(loaded.bookId)?.let(::isOver) == true || isAtItsEnd(loaded.bookId)
        val startsOver =
            loaded.phase == PlayerPhase.Finished && (part != null || parts.heldAs(loaded.bookId) == null)
        val pending = pendingStart.value.takeUnless { startsOver } ?: PlaybackStart.Resume
        return if (pending == PlaybackStart.Resume && !isOver && goesOn(loaded.bookId)) PlaybackStart.GoOn else pending
    }

    /** Whether [bookId] is finished, and saved where nothing is left to hear. A finish in the credits is saved there. */
    private fun isAtItsEnd(bookId: BookId): Boolean {
        val row = savedPosition.value?.takeIf { it.bookId == bookId.value && it.isFinished } ?: return false
        return FinishedPolicy.failureEndsBook(row.positionMs, durationMs.value)
    }

    /**
     * Where [loaded] starts again after a failure: a pending move the listener made since, which was never saved; else
     * the saved place, when another device's is newer; else the engine's own place, unless that is 0 (a reset player,
     * never a reason to lose the saved place). A book the engine never took replays the pending start, like Play, which
     * the bar's Retry takes for the listen a failure broke off, if there is one ([PlayerRetry.fromBar]). The engine's
     * place is no new listen either when it [goesOn] with one.
     */
    fun restart(loaded: PlayerSessionState.Loaded): PlaybackStart {
        val pending = pendingStart.value
        val playheadMs = engine.positionMs.value
        return when {
            !loaded.isEngineBound || pending is PlaybackStart.At -> pending
            playheadMs <= 0 || newerPositionFromElsewhere(loaded.bookId) != null -> PlaybackStart.Resume
            else -> PlaybackStart.At(playheadMs, isGoingOn = goesOn(loaded.bookId))
        }
    }

    /** The book's Room row, [place], when it is newer than this device's own and elsewhere in the book, else null. */
    private fun newerPositionFromElsewhere(
        bookId: BookId,
        place: PlaybackPosition? = savedPosition.value,
    ): PlaybackPosition? {
        val row = place?.takeIf { it.bookId == bookId.value } ?: return null
        val own = ownPositionStamp.value ?: return null
        if (row.effectiveLastPlayedAtMs <= own) return null
        return when {
            isOver(row) -> row

            // Only the finish of the book: that says nothing of where the listener is in a part of it.
            row.isFinished && row.readingOrderEntryId == null -> null

            else -> row.takeUnless(::isAtThePlayhead)
        }
    }

    /** Whether [row] leaves nothing to go on with: the finish of a book is one of the book itself, not of a part of it. */
    private fun isOver(row: PlaybackPosition): Boolean = row.isFinished && parts.of(BookId(row.bookId)) == null

    /** Whether the engine streams [bookId] from signed URLs that have lapsed, or will within the margin. */
    private fun streamUrlsHaveLapsed(bookId: BookId): Boolean {
        val held = engine.timeline.value?.takeIf { it.bookId == bookId } ?: return false
        val expiresAt = held.urlsExpireAtMs ?: return false
        return !held.isFullyDownloaded && nowMillis() >= expiresAt - STREAM_URL_EXPIRY_MARGIN_MS
    }

    private fun isOwnPositionWrite(row: PlaybackPosition): Boolean =
        engine.phase.value == EnginePhase.PLAYING ||
            engine.phase.value == EnginePhase.BUFFERING ||
            isAtThePlayhead(row)

    /** Whether [row] is the place the engine's playhead is kept as: that of a part never lies in the end credits. */
    private fun isAtThePlayhead(row: PlaybackPosition): Boolean {
        val playheadMs = engine.positionMs.value
        val keptMs = parts.heldAs(BookId(row.bookId))?.placeToSave(playheadMs) ?: playheadMs
        return abs(row.positionMs - keptMs) <= NEWER_POSITION_TOLERANCE_MS
    }
}
