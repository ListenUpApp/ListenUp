package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.ReadingOrderPartMarkMutation
import com.calypsan.listenup.client.data.local.db.BookDao
import com.calypsan.listenup.client.data.local.db.ListeningEventDao
import com.calypsan.listenup.client.data.local.db.PlaybackPositionDao
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkEntity
import com.calypsan.listenup.client.data.sync.SentPartMarks
import com.calypsan.listenup.client.domain.readingorder.BookListening
import com.calypsan.listenup.client.domain.readingorder.BookStretch
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.readingorder.SavedPlace
import com.calypsan.listenup.client.domain.readingorder.markedFinished
import com.calypsan.listenup.client.domain.readingorder.partProgressOf
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.domain.BookProgress

/**
 * What saving the place in a book does to the marks on its parts in reading orders.
 *
 * A part marked as not finished counts only what is heard after that ([ReadingOrderPartMarkEntity.countsFrom]), until
 * the whole book is finished again: then everything counts ([clear]).
 *
 * A part whose end the listener gets to is finished. Mostly the listening says so. When they skipped there it doesn't,
 * and the part is marked, as if they had done it by hand ([finishAtItsEnd]).
 */
internal class PartMarksOnSave(
    private val markDao: ReadingOrderPartMarkDao,
    private val partDao: ReadingOrderPartDao,
    private val bookDao: BookDao,
    private val positionDao: PlaybackPositionDao,
    private val listeningEventDao: ListeningEventDao,
    private val sentMarks: SentPartMarks,
) {
    /**
     * Marks the part as finished if [update], stored already, says that the listener got to the end of it, and returns
     * that. Null when the part was finished before, which keeps its day, and when the book already rested at that end
     * ([before]): the reader may have marked the part as not finished since, and has not got there again. Null too when
     * there is no [userId] to keep it for.
     */
    suspend fun finishAtItsEnd(
        update: PlaybackUpdate,
        before: PlaybackPositionEntity?,
        now: Long,
        userId: suspend () -> String?,
    ): PartFinish? {
        val entryId = (update as? PlaybackUpdate.PeriodicUpdate)?.takeIf { it.reachesPartEnd }?.readingOrderEntryId
        val listener = entryId?.let { userId() } ?: return null
        val part = partDao.findById(entryId)?.takeIf { it.deletedAt == null } ?: return null
        val wasThere = before?.readingOrderEntryId == entryId && before.positionMs == update.positionMs
        // The last part of a book rests at its beginning, which says nothing of its end.
        if (wasThere && update.positionMs > part.firstStartMs) return null
        val bookId = BookId(part.bookId)
        val listening =
            listeningByBook(
                spans = listeningEventDao.heardSpans([bookId]),
                places = positionDao.readingProgress([bookId]),
            )
        val id = "$listener:$entryId"
        val stored = markDao.findById(id)
        val mark = stored?.takeIf { it.deletedAt == null }.toMark()
        val progress =
            partProgressOf(
                part = BookStretch(part.firstStartMs, part.endMs),
                book = listening[bookId] ?: BookListening(),
                mark = mark,
            )
        if (progress is PartProgress.Finished) return null
        val finished = stored.saying(mark = mark.markedFinished(now), id = id, entryId = entryId, now = now)
        markDao.upsert(finished)
        return PartFinish(mark = finished, saidBeforeMs = stored?.updatedAt ?: 0)
    }

    /**
     * Takes back what [finishAtItsEnd] made since the jump that [update] undoes, if it undoes one, unless something else
     * has been said since, here or on another device. The marks are as old again as what they say, so whatever another
     * device said after that wins over them.
     */
    suspend fun takeBack(
        update: PlaybackUpdate,
        finishedSince: (sinceMs: Long) -> List<PartFinish>,
    ): List<ReadingOrderPartMarkEntity> {
        val jumpedAt = (update as? PlaybackUpdate.PutBack)?.jumpedAtMs ?: return []
        return finishedSince(jumpedAt)
            .mapNotNull { finish ->
                val mark = markDao.findById(finish.mark.id)?.takeIf { it.isStill(finish.mark) }
                mark?.copy(finishedAt = null, updatedAt = finish.saidBeforeMs)
            }.onEach { markDao.upsert(it) }
    }

    /** Whether this mark is [finish], as this device made it or as the server has given it back. */
    private fun ReadingOrderPartMarkEntity.isStill(finish: ReadingOrderPartMarkEntity): Boolean =
        deletedAt == null &&
            (finishedAt == finish.finishedAt || sentMarks.isServersCopy(row = this, finish = finish))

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
 * A part finished only because the listener got to its end.
 *
 * @property mark what says so.
 * @property saidBeforeMs when the reader last said something about the part before that, 0 if never.
 */
internal data class PartFinish(
    val mark: ReadingOrderPartMarkEntity,
    val saidBeforeMs: Long,
)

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
