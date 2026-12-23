package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.concurrent.Volatile
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.update
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
    /** The read of [saved], to wait for or to learn that it failed. */
    val read = CompletableDeferred<AppResult<PlaybackPosition?>>()

    /** What this device had saved, or null when it was never started, or not read yet. */
    @Volatile
    var saved: PlaybackPosition? = null

    /** A newer place another device got to, which this one had not heard of when the jump began. */
    @Volatile
    var fromElsewhere: PlaybackPosition? = null

    /** The last place saved here since the jump, which tells the jump's own saves from another device's. */
    @Volatile
    var savedSince: PlaybackPosition? = null

    /** The place to go back to. */
    val place: PlaybackPosition? get() = fromElsewhere ?: saved
}

/**
 * Puts one writer's saves in order, so that undoing a jump can tell the ones before it from the ones after.
 *
 * The player reports the end of a listen in its own time, so its last saves can land after the undo. They belong to the
 * listen that was undone: from [putBack] until the book next starts ([started]), a save for it is dropped.
 */
internal class PlaceGuard(
    private val positionRepository: PlaybackPositionRepository,
    private val scope: CoroutineScope,
    private val errorBus: ErrorBus,
) {
    private val writes = Mutex()

    /** Books put back by [putBack] that have not started again since. */
    private val setAside = atomic(emptySet<BookId>())

    /** The newest put-back of each book; a read waits for it. */
    private val putBacks = atomic(emptyMap<BookId, Job>())

    /** The place each book had before the newest jump into it, while that jump can still be undone. */
    private val jumpedFrom = atomic(emptyMap<BookId, PlaceBefore>())

    /**
     * Save [update] for [bookId], or drop it when the book is set aside. A save that has begun is finished, even when
     * its caller is cancelled: half a save would leave a place here that nobody could account for.
     */
    suspend fun save(
        bookId: BookId,
        update: PlaybackUpdate,
    ): AppResult<Unit> =
        writes.withLock {
            if (bookId in setAside.value) {
                logger.info { "Dropped a save for ${bookId.value}: the listen it belongs to was undone" }
                AppResult.Success(Unit)
            } else {
                withContext(NonCancellable) {
                    val saved = positionRepository.savePlaybackState(bookId, update)
                    jumpedFrom.value[bookId]?.let { before -> before.savedSince = rowOf(bookId) }
                    saved
                }
            }
        }

    /** [bookId]'s row, once every save asked for so far, and any put-back under way, has landed. */
    suspend fun read(bookId: BookId): AppResult<PlaybackPosition?> {
        putBacks.value[bookId]?.join()
        return writes.withLock { positionRepository.get(bookId) }
    }

    /** Playback of [bookId] really starts here: what the player reports about it from now on is saved. */
    fun started(bookId: BookId) = setAside.update { it - bookId }

    /**
     * The place [bookId] has now, before anything the caller starts next can move it: the read takes its turn ahead
     * of every save asked for after this call.
     */
    fun placeBefore(bookId: BookId): PlaceBefore {
        val before = PlaceBefore(bookId)
        val _ =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val read = read(bookId)
                before.saved = (read as? AppResult.Success)?.data
                before.read.complete(read)
            }
        jumpedFrom.update { it + (bookId to before) }
        return before
    }

    /**
     * Another jump goes into the book of [before], which still stands for the listener's place there, unless the row
     * was written by something other than this player since: another device, or the listener marking the book finished.
     */
    fun checkStillCurrent(before: PlaceBefore) {
        val _ =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                writes.withLock {
                    val row = rowOf(before.bookId) ?: return@withLock
                    if (!row.isSamePlaceAs(before.place) && !row.isSamePlaceAs(before.savedSince)) {
                        before.fromElsewhere = row
                    }
                }
            }
    }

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
        val before = jumpedFrom.value[bookId]?.takeIf { it.savedSince == null } ?: return
        val newest = newerPlace(local, server?.toPlace()) ?: return
        if (newerPlace(before.place, newest) !== newest) return
        // The server doesn't carry the day a book was started; this device's stands.
        before.fromElsewhere = newest.copy(startedAtMs = newest.startedAtMs ?: before.saved?.startedAtMs)
    }

    /**
     * Return the book of [before] to its place, or to [livePositionMs] in it when the playhead was ahead of what was
     * saved. Nothing is written when nothing has changed since the jump. Unless the player [keepsPlaying] the book,
     * nothing it still reports is saved until the book next starts. If the place can't be put back, the saves stand.
     */
    fun putBack(
        before: PlaceBefore,
        livePositionMs: Long?,
        keepsPlaying: Boolean = false,
    ) {
        val bookId = before.bookId
        if (!keepsPlaying) setAside.update { it + bookId }
        jumpedFrom.update { if (it[bookId] === before) it - bookId else it }
        val job =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val read = before.read.await()
                val put =
                    if (read is AppResult.Failure && before.fromElsewhere == null) {
                        read
                    } else {
                        writes.withLock { write(before, livePositionMs) }
                    }
                when (put) {
                    is AppResult.Success -> {
                        logger.info { "Jump undone: ${bookId.value} is back at its place" }
                    }

                    is AppResult.Failure -> {
                        started(bookId)
                        errorBus.emit(put.error)
                    }
                }
            }
        putBacks.update { it + (bookId to job) }
    }

    private suspend fun write(
        before: PlaceBefore,
        livePositionMs: Long?,
    ): AppResult<Unit> {
        val place = before.place?.run { copy(positionMs = livePositionMs ?: positionMs) }
        val row = rowOf(before.bookId)
        // A place only the server knows yet needs no writing either: while the row stands as it did, sync brings it.
        val isUntouched = row.isSameRowAs(place) || (livePositionMs == null && row.isSameRowAs(before.saved))
        if (isUntouched) return AppResult.Success(Unit)
        return positionRepository.savePlaybackState(before.bookId, PlaybackUpdate.PutBack(place))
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
