package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.onSuccess
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.concurrent.Volatile
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.update
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val logger = KotlinLogging.logger {}

/**
 * The place [bookId] had before a jump into it, for [PlaceGuard.putBack] to return it to. The guard fills it in: the
 * device's own row is read as the jump begins, and another device's newer place may turn up later.
 */
internal class PlaceBefore(
    val bookId: BookId,
) {
    private val ownRow = MutableStateFlow<AppResult<PlaybackPosition?>?>(null)

    /** The device's own row as the jump began, or why it couldn't be read; null until it has been. */
    var read: AppResult<PlaybackPosition?>? by ownRow::value

    /** Waits until [read] is known. */
    suspend fun awaitRead() {
        val _ = ownRow.filterNotNull().first()
    }

    /** What this device had saved, or null when it was never started, or not read yet. */
    val saved: PlaybackPosition? get() = (read as? AppResult.Success)?.data

    /** A newer place another device got to, which this one had not heard of when the jump began. */
    @Volatile
    var fromElsewhere: PlaybackPosition? = null

    /** The last place this player had saved in the book as the jump began. */
    @Volatile
    var lastSaved: PlaybackPosition? = null

    /** Whether this player has saved a place in the book since the jump. */
    @Volatile
    var hasSavedSince = false

    /** The place to go back to. */
    val place: PlaybackPosition? get() = fromElsewhere ?: saved
}

/** How many times the book had been put back when a save for it was asked for: see [PlaceGuard.askedNow]. */
private class AskedAfter(
    val putBacks: Int,
) : AbstractCoroutineContextElement(AskedAfter) {
    companion object Key : CoroutineContext.Key<AskedAfter>
}

/**
 * Puts one writer's saves in order, so that undoing a jump can tell the ones before it from the ones after.
 *
 * The player reports the end of a listen in its own time, so its last saves can land after the undo. They belong to the
 * listen that was undone: from [putBack] until the book next starts ([started]), a save for it is dropped.
 *
 * Reads, saves and put-backs take turns, in the order they are asked for. A turn runs on [turns] from start to finish
 * and never on the caller's thread: Android blocks the main thread on a save as its service is torn down, and a turn
 * that needed that thread to finish would never end.
 *
 * @property turns runs what it is given in order.
 */
internal class PlaceGuard(
    private val positionRepository: PlaybackPositionRepository,
    private val scope: CoroutineScope,
    private val errorBus: ErrorBus,
    private val turns: CoroutineDispatcher,
) {
    private val turn = Mutex()

    /** Books put back by [putBack] that have not started again since. */
    private val setAside = atomic(emptySet<BookId>())

    /** How many times each book has been put back. */
    private val putBacks = atomic(emptyMap<BookId, Int>())

    /** The place each book had before the newest jump into it, while that jump can still be undone. */
    private val jumpedFrom = atomic(emptyMap<BookId, PlaceBefore>())

    /**
     * The last place this player saved in each book since the first jump into it, which tells its own saves from
     * another device's place and from the listener marking the book finished. Touched only during a turn.
     */
    private val lastSaved = mutableMapOf<BookId, PlaybackPosition?>()

    private suspend fun <T> inTurn(block: suspend () -> T): T = withContext(turns) { turn.withLock { block() } }

    /**
     * Marks the saves made in this context as asked for now. What the player reported before an undo belongs to the
     * jump, even when its save only gets here afterwards.
     */
    fun askedNow(bookId: BookId): CoroutineContext = AskedAfter(putBacksOf(bookId))

    private fun putBacksOf(bookId: BookId): Int = putBacks.value[bookId] ?: 0

    /**
     * Save [update] for [bookId], or drop it when the listen it belongs to was undone. A save that has begun is
     * finished, even when its caller is cancelled: half a save would leave a place here that nobody could account for.
     */
    suspend fun save(
        bookId: BookId,
        update: PlaybackUpdate,
    ): AppResult<Unit> {
        val askedAfter = currentCoroutineContext()[AskedAfter]?.putBacks ?: putBacksOf(bookId)
        return inTurn {
            if (bookId in setAside.value || askedAfter < putBacksOf(bookId)) {
                logger.info { "Dropped a save for ${bookId.value}: the listen it belongs to was undone" }
                AppResult.Success(Unit)
            } else {
                withContext(NonCancellable) {
                    positionRepository.savePlaybackState(bookId, update).onSuccess {
                        if (bookId in lastSaved) lastSaved[bookId] = rowOf(bookId)
                        jumpedFrom.value[bookId]?.hasSavedSince = true
                    }
                }
            }
        }
    }

    /** [bookId]'s row, once every save and put-back asked for so far has landed. */
    suspend fun read(bookId: BookId): AppResult<PlaybackPosition?> = inTurn { positionRepository.get(bookId) }

    /** Playback of [bookId] really starts here: what the player reports about it from now on is saved. */
    fun started(bookId: BookId) = setAside.update { it - bookId }

    /**
     * The place [bookId] has now, before anything the caller starts next can move it: the read takes its turn ahead
     * of every save asked for after this call.
     */
    fun placeBefore(bookId: BookId): PlaceBefore {
        val before = PlaceBefore(bookId)
        jumpedFrom.update { it + (bookId to before) }
        inTurnLater {
            before.lastSaved = lastSaved.getOrPut(bookId) { null }
            before.read = positionRepository.get(bookId)
        }
        return before
    }

    /**
     * Another jump goes into the book of [before], which still stands for the listener's place there, unless the row
     * was written by something other than this player since: another device, or the listener marking the book finished.
     */
    fun checkStillCurrent(before: PlaceBefore) =
        inTurnLater {
            val row = rowOf(before.bookId)
            if (isOvertaken(row, before)) before.fromElsewhere = row
        }

    /**
     * Whether something newer than the jump of [before] has written the book's place, each time that changes: another
     * device got further, or the listener marked it finished. [putBack] leaves such a place alone. Before the jump has
     * saved anything there is nothing to overtake: a place that turns up then is the one to go back to ([foundPlaces]).
     */
    fun observeOvertaken(before: PlaceBefore): Flow<Boolean> =
        positionRepository.observe(before.bookId).map {
            // In turn, so that a save of this player's own is known for one.
            inTurn { before.hasSavedSince && isOvertaken(rowOf(before.bookId), before) }
        }

    private fun isOvertaken(
        row: PlaybackPosition?,
        before: PlaceBefore,
    ): Boolean = row != null && !isLeftByJump(row, before)

    /** Whether [row] is as the jump of [before] found it or left it; if not, something newer than the jump wrote it. */
    private fun isLeftByJump(
        row: PlaybackPosition,
        before: PlaceBefore,
    ): Boolean = [before.place, before.saved, lastSaved[before.bookId]].any(row::isSamePlaceAs)

    /**
     * The preparer is starting [bookId] and found [local] in Room and [server] on the server. When one is newer than
     * what this device had as the listener jumped, it is the place an undo goes back to. Once the jump has saved
     * anything, both may be the jump's own, so nothing is learned from them.
     */
    fun foundPlaces(
        bookId: BookId,
        local: PlaybackPosition?,
        server: PlaybackPositionSyncPayload?,
    ) {
        val before = jumpedFrom.value[bookId]?.takeUnless { it.hasSavedSince } ?: return
        val newest = newerPlace(local, server?.toPlace()) ?: return
        if (newerPlace(before.place, newest) !== newest) return
        // The server doesn't carry the day a book was started; this device's stands.
        before.fromElsewhere = newest.copy(startedAtMs = newest.startedAtMs ?: before.saved?.startedAtMs)
    }

    /**
     * Return the book of [before] to its place, or to [livePositionMs] in it when the playhead was ahead of what was
     * saved. Nothing is written when nothing has changed since the jump, or when another device or the listener has
     * written a newer place. Whatever the player reported so far is no longer saved, and unless it [keepsPlaying] the
     * book, nor is anything it still reports until the book next starts.
     *
     * It is not written at all once the book is not [isTheirs] any more: its turn may come after another listener has
     * signed in.
     *
     * If the place can't be put back, the error is shown and the player's reports are saved again from then on. The
     * ones from before the undo stay dropped, so the row keeps the last place saved until the next save.
     */
    fun putBack(
        before: PlaceBefore,
        livePositionMs: Long?,
        keepsPlaying: Boolean = false,
        isTheirs: () -> Boolean = { true },
    ) {
        val bookId = before.bookId
        putBacks.update { it + (bookId to (it[bookId] ?: 0) + 1) }
        if (!keepsPlaying) setAside.update { it + bookId }
        jumpedFrom.update { if (it[bookId] === before) it - bookId else it }
        inTurnLater {
            if (!isTheirs()) return@inTurnLater
            val put = write(before, livePositionMs)
            if (put is AppResult.Failure) {
                started(bookId)
                errorBus.emit(put.error)
            }
        }
    }

    private suspend fun write(
        before: PlaceBefore,
        livePositionMs: Long?,
    ): AppResult<Unit> {
        val bookId = before.bookId
        (before.read as? AppResult.Failure)?.takeIf { before.fromElsewhere == null }?.let { return it }
        val place = before.place?.run { copy(positionMs = livePositionMs ?: positionMs) }
        val row = rowOf(bookId)
        // A place only the server knows yet needs no writing either: while the row stands as it did, sync brings it.
        val isUntouched = row.isSameRowAs(place) || (livePositionMs == null && row.isSameRowAs(before.saved))
        if (isUntouched) return AppResult.Success(Unit)
        if (isOvertaken(row, before)) {
            logger.info { "Undo came too late for ${bookId.value}: it has a newer place, which stands" }
            return AppResult.Success(Unit)
        }
        return positionRepository.savePlaybackState(bookId, PlaybackUpdate.PutBack(place)).onSuccess {
            // A playhead is this player's own. Anything else is as much its own as it was before the jump.
            lastSaved[bookId] = if (livePositionMs != null) rowOf(bookId) else before.lastSaved
            logger.info { "Jump undone: ${bookId.value} is back at its place" }
        }
    }

    /** Runs [block] when its turn comes, which is ahead of anything asked for after this call. */
    private fun inTurnLater(block: suspend () -> Unit) {
        val _ = scope.launch(turns) { turn.withLock { block() } }
    }

    private suspend fun rowOf(bookId: BookId): PlaybackPosition? =
        (positionRepository.get(bookId) as? AppResult.Success)?.data
}

/** The newer of two places by when each was last played; [local] when they tie. */
internal fun newerPlace(
    local: PlaybackPosition?,
    other: PlaybackPosition?,
): PlaybackPosition? =
    when {
        local == null -> other
        other == null -> local
        other.effectiveLastPlayedAtMs > local.effectiveLastPlayedAtMs -> other
        else -> local
    }

/** The server's position as this device would keep it. */
internal fun PlaybackPositionSyncPayload.toPlace() =
    PlaybackPosition(
        bookId = bookId,
        positionMs = positionMs,
        playbackSpeed = playbackSpeed,
        hasCustomSpeed = hasCustomSpeed,
        volumeBoostDb = volumeBoostDb,
        hasCustomBoost = hasCustomBoost,
        measuredGainDb = measuredGainDb,
        updatedAtMs = updatedAt,
        syncedAtMs = updatedAt,
        lastPlayedAtMs = lastPlayedAt,
        isFinished = finished,
        finishedAtMs = finishedAt,
        finishedCardDismissedAtMs = finishedCardDismissedAt,
    )

private fun PlaybackPosition.isSamePlaceAs(other: PlaybackPosition?): Boolean =
    other != null && positionMs == other.positionMs && isFinished == other.isFinished

private fun PlaybackPosition?.isSameRowAs(other: PlaybackPosition?): Boolean =
    if (this == null || other == null) {
        this == other
    } else {
        isSamePlaceAs(other) && finishedAtMs == other.finishedAtMs && startedAtMs == other.startedAtMs
    }
