package com.calypsan.listenup.server.services

import com.calypsan.listenup.server.logging.loggerFor
import com.calypsan.listenup.server.util.runCatchingCancellable
import kotlin.time.Instant
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private val log = loggerFor<PlaybackPositionCascade>()

/** Inputs to the post-commit completion/start cascade for a saved playback position. */
internal data class PositionCascadeEvent(
    val userId: String,
    val bookId: String,
    val finished: Boolean,
    val priorFinished: Boolean,
    val existedBefore: Boolean,
    val completedAtMs: Long,
    val startedAtMs: Long?,
    val restartedAtMs: Long,
    val updatePresence: Boolean,
    val undo: RelistenUndo? = null,
)

/**
 * Fires the de-nested completion/start cascade after a position row commits.
 * Shared between live [PlaybackPositionRepository.recordPositionDetailed] (`updatePresence = true`)
 * and historical import writes (`updatePresence = false`, so imported history never announces
 * stale readers as live).
 */
internal class PlaybackPositionCascade(
    private val statsRecorder: StatsRecorder?,
    private val activeSessionRepo: ActiveSessionRepository?,
) {
    /**
     * Saves a place through [save] and fires the cascade for the event it returns, if any. A caller who goes away
     * can't stop it once [save] has begun.
     *
     * When the place [finishes] the book, both happen under the recorder's lock for [userId]
     * ([StatsRecorder.commitAndRecord]). Any other place skips that lock unless it has something to record: a
     * player saves one every few seconds.
     */
    suspend fun <T> saveAndFire(
        userId: String,
        finishes: Boolean,
        save: suspend () -> Pair<T, PositionCascadeEvent?>,
    ): T {
        if (finishes && statsRecorder != null) {
            return statsRecorder.commitAndRecord(userId) {
                val [result, event] = save()
                if (event != null) updatePresence(event)
                result to event?.let(::statsEventOf)
            }
        }
        return withContext(NonCancellable) {
            val [result, event] = save()
            if (event != null) fire(event)
            result
        }
    }

    suspend fun fire(event: PositionCascadeEvent) {
        updatePresence(event)
        statsEventOf(event)?.let { statsRecorder?.record(it) }
    }

    /**
     * Takes the reader off the "listening now" list on a finish, and puts or keeps them on it otherwise.
     * Best-effort: [ActiveSessionRepository]'s cleanup drops a stale row, but nothing would redo the reads and
     * announcements that a failure here kept from being recorded.
     */
    private suspend fun updatePresence(event: PositionCascadeEvent) {
        runCatchingCancellable {
            if (event.finished && !event.priorFinished) {
                activeSessionRepo?.deleteForUserBook(event.userId, event.bookId)
            } else if (!event.finished && event.updatePresence) {
                val _ = activeSessionRepo?.startOrRefresh(event.userId, event.bookId)
            }
        }.onFailure { failure ->
            log.warn(failure) { "presence update failed user=${event.userId} book=${event.bookId}" }
        }
    }

    /** What the saved place means for the listener's stats, or `null` for one that neither starts nor finishes a book. */
    private fun statsEventOf(event: PositionCascadeEvent): StatsEvent? =
        when {
            event.finished && event.priorFinished -> {
                null
            }

            event.finished -> {
                StatsEvent.BookCompleted(
                    userId = event.userId,
                    bookId = event.bookId,
                    occurredAt = Instant.fromEpochMilliseconds(event.completedAtMs),
                    startedAt = event.startedAtMs?.let(Instant::fromEpochMilliseconds),
                    undo = event.undo,
                )
            }

            event.existedBefore && !event.priorFinished -> {
                null
            }

            else -> {
                StatsEvent.BookRestarted(
                    userId = event.userId,
                    bookId = event.bookId,
                    occurredAt = Instant.fromEpochMilliseconds(event.restartedAtMs),
                    isReread = event.existedBefore,
                )
            }
        }
}
