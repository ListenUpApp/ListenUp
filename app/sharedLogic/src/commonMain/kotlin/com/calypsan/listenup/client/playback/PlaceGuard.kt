package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.onSuccess
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.currentEpochMilliseconds
import com.calypsan.listenup.core.error.ErrorBus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlin.concurrent.Volatile
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.update
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

private val logger = KotlinLogging.logger {}

/**
 * The place [bookId] had before a jump into it, for [PlaceGuard.putBack] to return it to. The guard fills it in: the
 * device's own row is read as the jump begins, and another device's newer place may turn up later.
 *
 * A jump made while an [earlier] one into the book is still offered back shares that one's place, unless the book turns
 * out to have been given a newer one since. Which of the two it is, is known once the jump's own turn has come.
 */
internal class PlaceBefore(
    val bookId: BookId,
    private val earlier: PlaceBefore? = null,
) {
    private val found = MutableStateFlow<FoundPlace?>(null)

    /** The [earlier] jump, whose place this one has until that is known not to stand any more. */
    private val shared: PlaceBefore? get() = earlier?.takeIf { found.value !is FoundPlace.Own }

    /** Whose place an undo goes back to: that of the first of the jumps that share it. */
    val origin: PlaceBefore get() = generateSequence(this, PlaceBefore::shared).last()

    /** When the jump was made, once that is known. */
    @Volatile
    var jumpedAtMs: Long? = null

    /** Whether the guard has filled this in. */
    val isKnown: Boolean get() = found.value != null

    /** The device's own row as the jump began, or why it couldn't be read; null until it has been. */
    val read: AppResult<PlaybackPosition?>? get() = (found.value as? FoundPlace.Own)?.row

    /** The jump begins with the book at [row]. */
    fun startsAt(row: AppResult<PlaybackPosition?>) {
        found.value = FoundPlace.Own(row)
    }

    /** The [earlier] jump's place still stands. */
    fun sharesEarlier() {
        found.value = FoundPlace.Earlier
    }

    /** Waits until the place to go back to is known. */
    suspend fun awaitRead() {
        val _ = found.filterNotNull().first()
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

    /**
     * Whether something newer than the jump has written the book's place since. It stays so: this player goes on saving
     * over what was written, and its saves say nothing of it.
     */
    @Volatile
    var isOvertaken = false

    /** The place to go back to. */
    val place: PlaybackPosition? get() = fromElsewhere ?: saved
}

/** What [PlaceGuard] found the place before a jump to be. */
private sealed interface FoundPlace {
    /** The one before the earlier jump. */
    data object Earlier : FoundPlace

    /** The book's own [row] as the jump began. */
    data class Own(
        val row: AppResult<PlaybackPosition?>,
    ) : FoundPlace
}

/** How many times the book had been put back when a save for it was asked for: see [PlaceGuard.later]. */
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

    /** What was asked for and has not landed yet. */
    private val waiting = atomic(emptySet<Job>())

    /**
     * Runs [block], whose saves for [bookId] count as asked for now. What the player reported before an undo belongs to
     * the jump, even when its save only gets here afterwards.
     */
    fun later(
        bookId: BookId,
        block: suspend () -> Unit,
    ) {
        val _ = begin(bookId, block)
    }

    /** [later], for a caller that waits for it. */
    fun begin(
        bookId: BookId,
        block: suspend () -> Unit,
    ): Job = scope.launch(AskedAfter(putBacksOf(bookId))) { block() }.also(::keepTrackOf)

    /** Waits until everything asked for so far has landed. [scope] ends with the profile and drops what still waits. */
    suspend fun awaitWaiting() = waiting.value.joinAll()

    /** How often [settle] has given up on saves. */
    private val givenUp = atomic(0)

    /**
     * [awaitWaiting] for a listener who is leaving, and only for so long: what has not had its turn within [limit] is
     * dropped. A save that is being written by then goes on, and the repository drops it once it isn't theirs any more.
     */
    suspend fun settle(limit: Duration) {
        val asked = waiting.value
        if (withTimeoutOrNull(limit) { asked.joinAll() } != null) return
        logger.warn { "Dropping ${asked.count { !it.isCompleted }} saves that didn't land within $limit" }
        givenUp.update { it + 1 }
        asked.forEach { it.cancel() }
    }

    private fun keepTrackOf(job: Job) {
        waiting.update { it + job }
        val _ = job.invokeOnCompletion { _ -> waiting.update { it - job } }
    }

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
        val givenUpBefore = givenUp.value
        return inTurn {
            if (givenUp.value != givenUpBefore) {
                logger.info { "Dropped a save for ${bookId.value}: whose it is has left" }
                AppResult.Success(Unit)
            } else if (bookId in setAside.value || askedAfter < putBacksOf(bookId)) {
                logger.info { "Dropped a save for ${bookId.value}: the listen it belongs to was undone" }
                AppResult.Success(Unit)
            } else {
                withContext(NonCancellable) {
                    if (bookId in lastSaved) {
                        saveJumpedInto(bookId, update)
                    } else {
                        positionRepository.savePlaybackState(bookId, update)
                    }
                }
            }
        }
    }

    /** Saves [update] for a book that has been jumped into, keeping track of whose place its row holds. */
    private suspend fun saveJumpedInto(
        bookId: BookId,
        update: PlaybackUpdate,
    ): AppResult<Unit> {
        val jumped = lastJumpInto(bookId)?.takeIf { it.isKnown }
        // The save is about to write over the row, and with it what anyone else had put there.
        val found = rowOf(bookId)
        jumped?.let { noticeNewerPlace(found, it) }
        return positionRepository.savePlaybackState(bookId, update).onSuccess {
            val left = rowOf(bookId)
            // A resting place gives way to newer listening, and a change of speed says nothing of the place: what
            // stands in the row is then no more this player's than it was.
            if (!left.isSameListeningAs(found)) {
                lastSaved[bookId] = left
                jumped?.hasSavedSince = true
                // The newest jump may share an earlier one's place; it has been saved all the same.
                jumpedFrom.value[bookId]?.takeIf(PlaceBefore::isKnown)?.hasSavedSince = true
            }
        }
    }

    /** [bookId]'s row, once every save and put-back asked for so far has landed. */
    suspend fun read(bookId: BookId): AppResult<PlaybackPosition?> = inTurn { positionRepository.get(bookId) }

    /** Playback of [bookId] really starts here: what the player reports about it from now on is saved. */
    fun started(bookId: BookId) = setAside.update { it - bookId }

    /**
     * The place [bookId] has now, before anything the caller starts next can move it: the read takes its turn ahead
     * of every save asked for after this call. With an [earlier] jump into the book, it is that one's place, for as long
     * as nothing newer has been written.
     */
    fun placeBefore(
        bookId: BookId,
        earlier: PlaceBefore? = null,
    ): PlaceBefore {
        val before = PlaceBefore(bookId, earlier)
        jumpedFrom.update { it + (bookId to before) }
        inTurnLater {
            before.jumpedAtMs = currentEpochMilliseconds()
            val shared = earlier?.origin
            shared?.let { noticeNewerPlace(rowOf(bookId), it) }
            if (shared?.isOvertaken == false) {
                before.sharesEarlier()
            } else {
                before.lastSaved = lastSaved.getOrPut(bookId) { null }
                before.startsAt(positionRepository.get(bookId))
            }
        }
        return before
    }

    /**
     * Whether something newer than the jump of [before] has written the book's place: another device got further, or the
     * listener marked it finished or started it over. Once true it stays true. [putBack] leaves such a place alone.
     * Before the jump has saved anything there is nothing to overtake: see [noticeNewerPlace].
     */
    fun observeOvertaken(before: PlaceBefore): Flow<Boolean> =
        positionRepository.observe(before.bookId).map {
            // In turn, so that a save of this player's own is known for one.
            inTurn {
                val origin = before.origin
                if (origin.hasSavedSince) noticeNewerPlace(rowOf(origin.bookId), origin)
                origin.isOvertaken
            }
        }

    /**
     * Take note when [row] is neither as the jump of [before] found it nor as this player left it: something newer than
     * the jump wrote it. From then on the jump is overtaken, unless it had not saved anything yet. A place that turns up
     * before that is the one to go back to.
     */
    private fun noticeNewerPlace(
        row: PlaybackPosition?,
        before: PlaceBefore,
    ) {
        if (row == null || isLeftByJump(row, before)) return
        if (before.hasSavedSince) before.isOvertaken = true else before.fromElsewhere = row
    }

    /** Whether [row] is as the jump of [before] found it or left it. */
    private fun isLeftByJump(
        row: PlaybackPosition,
        before: PlaceBefore,
    ): Boolean = [before.place, before.saved, lastSaved[before.bookId]].any(row::isSamePlaceAs)

    /**
     * The preparer is starting [bookId] and found [local] in Room and [server] on the server. When one is newer than
     * what this device had as the listener jumped, it is the place an undo goes back to.
     *
     * Once the jump has saved a place, only the server can tell of a newer one: another device's, which sync had not
     * brought yet. The save this start makes will outrank it, so this is the one chance to see it. It overtakes the
     * jump, and a new jump that is starting the book goes back to it. The server's copy of this player's own save is
     * no such place, whatever its time says, so the places are compared too.
     */
    suspend fun foundPlaces(
        bookId: BookId,
        local: PlaybackPosition?,
        server: PlaybackPositionSyncPayload?,
    ) = inTurn {
        val jump = jumpedFrom.value[bookId] ?: return@inTurn
        val origin = jump.origin
        val newest = newerPlace(local, server?.toPlace()) ?: return@inTurn
        if (origin.hasSavedSince) {
            if (newest === local || isLeftByJump(newest, origin)) return@inTurn
            origin.isOvertaken = true
            if (jump.hasSavedSince) return@inTurn
            jump.lastSaved = lastSaved[bookId]
            jump.startsAt(AppResult.Success(local))
        } else if (newerPlace(origin.place, newest) !== newest) {
            return@inTurn
        }
        val before = jump.origin
        // The server doesn't carry the day a book was started; this device's stands.
        before.fromElsewhere = newest.copy(startedAtMs = newest.startedAtMs ?: before.saved?.startedAtMs)
    }

    /**
     * Return the book of [before] to its place, or to [livePositionMs] in it when the playhead was ahead of what was
     * saved (asked for when it is known which place that is). Nothing is written when nothing has changed since the
     * jump, or when another device or the listener has written a newer place. Whatever the player reported so far is
     * no longer saved, and unless it [keepsPlaying] the book, nor is anything it still reports until the book next
     * starts.
     *
     * It is not written at all once the book is not [isTheirs] any more: its turn may come after another listener has
     * signed in.
     *
     * If the place can't be put back, the error is shown and the player's reports are saved again from then on. The
     * ones from before the undo stay dropped, so the row keeps the last place saved until the next save.
     */
    fun putBack(
        before: PlaceBefore,
        livePositionMs: () -> Long?,
        keepsPlaying: Boolean = false,
        isTheirs: () -> Boolean = { true },
    ) {
        val bookId = before.bookId
        dropReports(bookId, keepsPlaying)
        jumpedFrom.update { if (it[bookId]?.origin === before.origin) it - bookId else it }
        inTurnLater {
            if (!isTheirs()) return@inTurnLater
            val put = write(before.origin, livePositionMs())
            if (put is AppResult.Failure) {
                started(bookId)
                errorBus.emit(put.error)
            }
        }
    }

    /**
     * The listener starts [bookId] over, which [write] saves. Whatever the player reported so far is no longer saved, and
     * unless it [keepsPlaying] the book from its new place, nor is anything it still reports until the book next starts.
     * Saved whatever becomes of the caller. When it can't be, the player's reports are saved again from then on.
     */
    fun startOver(
        bookId: BookId,
        keepsPlaying: Boolean,
        write: suspend () -> AppResult<Unit>,
    ): Deferred<AppResult<Unit>> {
        dropReports(bookId, keepsPlaying)
        return scope
            .async(turns) {
                turn.withLock { write() }.also { if (it is AppResult.Failure) started(bookId) }
            }.also(::keepTrackOf)
    }

    /** What the player reported of [bookId] so far is not saved, nor what it reports next unless it [keepsPlaying] it. */
    private fun dropReports(
        bookId: BookId,
        keepsPlaying: Boolean,
    ) {
        putBacks.update { it + (bookId to (it[bookId] ?: 0) + 1) }
        if (!keepsPlaying) setAside.update { it + bookId }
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
        val isAsBefore = row.isSameRowAs(place) || (livePositionMs == null && row.isSameRowAs(before.saved))
        // A part that ended since may rest where it was, and be finished by that all the same.
        if (isAsBefore && !before.hasSavedSince) return AppResult.Success(Unit)
        if (before.isOvertaken || (row != null && !isLeftByJump(row, before))) {
            logger.info { "Undo came too late for ${bookId.value}: it has a newer place, which stands" }
            return AppResult.Success(Unit)
        }
        return positionRepository
            .savePlaybackState(bookId, PlaybackUpdate.PutBack(place, before.jumpedAtMs))
            .onSuccess {
                // A playhead is this player's own. Anything else is as much its own as it was before the jump.
                lastSaved[bookId] = if (livePositionMs != null) rowOf(bookId) else before.lastSaved
                logger.info { "Jump undone: ${bookId.value} is back at its place" }
            }
    }

    /** Runs [block] when its turn comes, which is ahead of anything asked for after this call. */
    private fun inTurnLater(block: suspend () -> Unit) = keepTrackOf(scope.launch(turns) { turn.withLock { block() } })

    /** The jump into [bookId] that can still be undone, as the one whose place an undo goes back to. */
    private fun lastJumpInto(bookId: BookId): PlaceBefore? = jumpedFrom.value[bookId]?.origin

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
        readingOrderEntryId = readingOrderEntryId,
    )

private fun PlaybackPosition.isSamePlaceAs(other: PlaybackPosition?): Boolean =
    other != null && positionMs == other.positionMs && isFinished == other.isFinished

/** Whether both record the same place, reached by the same listening. */
private fun PlaybackPosition?.isSameListeningAs(other: PlaybackPosition?): Boolean =
    isSameRowAs(other) && this?.lastPlayedAtMs == other?.lastPlayedAtMs

private fun PlaybackPosition?.isSameRowAs(other: PlaybackPosition?): Boolean =
    if (this == null || other == null) {
        this == other
    } else {
        isSamePlaceAs(other) && finishedAtMs == other.finishedAtMs && startedAtMs == other.startedAtMs &&
            readingOrderEntryId == other.readingOrderEntryId
    }
