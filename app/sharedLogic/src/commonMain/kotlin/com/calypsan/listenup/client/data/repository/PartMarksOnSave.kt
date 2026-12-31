package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.ReadingOrderPartMarkMutation
import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkEntity
import com.calypsan.listenup.client.domain.readingorder.SavedPlace
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.domain.BookProgress

/**
 * What finishing a book does to its parts in reading orders. A part marked as not finished counts only what is heard
 * after that ([ReadingOrderPartMarkEntity.countsFrom]), until the whole book is finished again: then everything counts.
 */
internal class PartMarksAtFinish(
    private val markDao: ReadingOrderPartMarkDao,
    private val bookDao: BookDao,
) {
    /**
     * Lets everything count again if [update] finished [bookId], whose place was [before]. Returns the marks the
     * server has to be told of: it does the same itself when it hears of a finish, but a place in the end credits
     * finishes the book on this device only. Playing on in end credits the listener had already reached finishes
     * nothing: a mark they made in between stands.
     */
    suspend fun clear(
        bookId: BookId,
        update: PlaybackUpdate,
        before: PlaybackPositionEntity?,
        now: Long,
    ): List<ReadingOrderPartMarkEntity> {
        val finishMadeAt = update.finishMadeAt(before, now)
        if (finishMadeAt != null) {
            markDao.bookFinished(bookId, finishMadeAt)
            return []
        }
        val heard = update.placeHeard(now) ?: return []
        val marks = markDao.countingFromUntil(bookId, until = heard.savedAtMs)
        if (marks.isEmpty()) return []
        val durationMs = bookDao.totalDurationOf(bookId) ?: return []
        val isFinished = BookProgress.of(heard.positionMs, durationMs, finishedFlag = false) == BookProgress.Finished
        if (!isFinished || before.wasFinished(durationMs)) return []
        markDao.bookFinished(bookId, heard.savedAtMs)
        return marks.map { it.copy(countsFrom = null) }
    }
}

/**
 * When the reader finished the book, if this update does that to a place that was [before]: the moment they acted,
 * whatever day they gave it. Null for any other update, a finish put back included: that one is old.
 */
internal fun PlaybackUpdate.finishMadeAt(
    before: PlaybackPositionEntity?,
    now: Long,
): Long? =
    when (this) {
        is PlaybackUpdate.BookFinished,
        is PlaybackUpdate.MarkComplete,
        -> now

        is PlaybackUpdate.FinishedByParts -> atMs

        is PlaybackUpdate.RestingPlace -> (observedAt ?: now).takeIf { finished && !before.isDone() }

        is PlaybackUpdate.Position,
        is PlaybackUpdate.Speed,
        is PlaybackUpdate.SpeedReset,
        is PlaybackUpdate.VolumeBoost,
        is PlaybackUpdate.BoostReset,
        is PlaybackUpdate.MeasuredGain,
        is PlaybackUpdate.PlaybackStarted,
        is PlaybackUpdate.PlaybackPaused,
        is PlaybackUpdate.PeriodicUpdate,
        is PlaybackUpdate.DiscardProgress,
        is PlaybackUpdate.Restart,
        is PlaybackUpdate.DismissFinishedCard,
        is PlaybackUpdate.SettlePartsQuestion,
        is PlaybackUpdate.PutBack,
        -> null
    }

/** This mark as it is sent. */
internal fun ReadingOrderPartMarkEntity.toMutation() =
    ReadingOrderPartMarkMutation(entryId = entryId, finishedAt = finishedAt, countsFrom = countsFrom)

private fun PlaybackPositionEntity?.isDone(): Boolean = this?.isFinished == true

/** Whether the book, [durationMs] long, counted as finished here: marked so, or left in its end credits. */
private fun PlaybackPositionEntity?.wasFinished(durationMs: Long): Boolean =
    this != null && BookProgress.of(positionMs, durationMs, isFinished) == BookProgress.Finished

/** Where the listener was heard to be in the book itself; null when the update says nothing of that. */
private fun PlaybackUpdate.placeHeard(now: Long): SavedPlace? =
    when (this) {
        is PlaybackUpdate.Position -> SavedPlace(positionMs, now)

        is PlaybackUpdate.PlaybackPaused -> SavedPlace(positionMs, now)

        is PlaybackUpdate.PeriodicUpdate -> SavedPlace(positionMs, now)

        is PlaybackUpdate.RestingPlace -> SavedPlace(positionMs, observedAt ?: now)

        is PlaybackUpdate.Speed,
        is PlaybackUpdate.SpeedReset,
        is PlaybackUpdate.VolumeBoost,
        is PlaybackUpdate.BoostReset,
        is PlaybackUpdate.MeasuredGain,
        is PlaybackUpdate.PlaybackStarted,
        is PlaybackUpdate.BookFinished,
        is PlaybackUpdate.MarkComplete,
        is PlaybackUpdate.FinishedByParts,
        is PlaybackUpdate.DiscardProgress,
        is PlaybackUpdate.Restart,
        is PlaybackUpdate.DismissFinishedCard,
        is PlaybackUpdate.SettlePartsQuestion,
        is PlaybackUpdate.PutBack,
        -> null
    }
