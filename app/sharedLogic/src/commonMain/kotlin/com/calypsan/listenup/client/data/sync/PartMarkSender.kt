package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.ReadingOrderService
import com.calypsan.listenup.api.SyncStreamService
import com.calypsan.listenup.api.dto.ReadingOrderPartMarkMutation
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.ReadingOrderPartMarkSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.client.data.local.db.PlaybackPositionDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkEntity
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ReadingOrderEntryId

private const val PAGE_LIMIT = 100

/**
 * Sends what the reader says about a part. The server keeps whichever mark reaches it last, so one made offline would
 * replace what was said on another device since. This asks the server for its mark first, and leaves a newer one alone:
 * the re-read that follows every sent mark then brings it here.
 */
internal class PartMarkSender(
    private val readingOrders: RpcChannel<ReadingOrderService>,
    private val syncStream: RpcChannel<SyncStreamService>,
    private val markDao: ReadingOrderPartMarkDao,
    private val partDao: ReadingOrderPartDao,
    private val positionDao: PlaybackPositionDao,
    private val sentMarks: SentPartMarks,
) {
    /** Sends [mutation], the mark with [id]. Success when the server has it, or something newer. */
    suspend fun send(
        id: String,
        mutation: ReadingOrderPartMarkMutation,
    ): AppResult<Unit> {
        val mine = markDao.findById(id) ?: return tell(mutation)
        val last = sentMarks.last(id)
        val theirs =
            when (val found = changedSince(mine)) {
                is AppResult.Failure -> return found
                is AppResult.Success -> found.data?.takeUnless { last?.isStoredAs(it) == true }
            }
        val next =
            when {
                theirs == null -> last.followedBy(mine, mutation)
                theirs.standsAgainst(mine, mutation) -> return DONE
                else -> SentPartMark(mutation, saidAt = mutation.saidAt(mine), replaced = theirs)
            }
        sentMarks.note(id, next)
        return when (val told = tell(next.mutation)) {
            is AppResult.Failure -> told
            is AppResult.Success -> noteStored(mine, next)
        }
    }

    /**
     * What to send for [mutation], the row [mine], when the server has heard of nothing since this mark. An undo of this
     * one brings back what another device had said before, unless the reader has said something themselves after that.
     */
    private suspend fun SentPartMark?.followedBy(
        mine: ReadingOrderPartMarkEntity,
        mutation: ReadingOrderPartMarkMutation,
    ): SentPartMark {
        if (this == null || mine.updatedAt > saidAt) {
            return SentPartMark(mutation, saidAt = mutation.saidAt(mine))
        }
        val isUndone = mine.updatedAt < saidAt
        val back = replaced?.takeIf { isUndone && it.isMadeAfter(mine) }
        return SentPartMark(mutation = back?.toMutation() ?: mutation, saidAt = saidAt, replaced = replaced)
    }

    private suspend fun tell(mutation: ReadingOrderPartMarkMutation): AppResult<Unit> =
        readingOrders.call { service ->
            service.markReadingOrderPart(
                entryId = ReadingOrderEntryId(mutation.entryId),
                finishedAt = mutation.finishedAt,
                countsFrom = mutation.countsFrom,
            )
        }

    /** Notes the server's copy of [sent], which it has taken: the time it gives a mark can be its own. */
    private suspend fun noteStored(
        mine: ReadingOrderPartMarkEntity,
        sent: SentPartMark,
    ): AppResult<Unit> =
        when (val found = changedSince(mine)) {
            // Asked again with the mark, which the server can take twice.
            is AppResult.Failure -> {
                found
            }

            is AppResult.Success -> {
                val stored = found.data
                // The server takes the start of counting away by itself once the whole book is finished.
                val asSent = stored?.run { copy(countsFrom = countsFrom ?: sent.mutation.countsFrom) }
                if (asSent != null && asSent.isCopyOf(sent.mutation)) {
                    sentMarks.note(mine.id, sent.copy(stored = stored))
                }
                DONE
            }
        }

    /** The server's live mark, if it has changed since this device last heard of [mine]. */
    private suspend fun changedSince(mine: ReadingOrderPartMarkEntity): AppResult<ReadingOrderPartMarkSyncPayload?> {
        var since = mine.revision
        while (true) {
            val page =
                when (
                    val pulled =
                        syncStream.call(idempotent = true) {
                            it.pullDomain(SyncDomains.READING_ORDER_PART_MARKS.name, since, PAGE_LIMIT)
                        }
                ) {
                    is AppResult.Failure -> return pulled
                    is AppResult.Success -> pulled.data.toDecodedPage(ReadingOrderPartMarkSyncPayload.serializer())
                }
            val found = page.decoded.firstOrNull { it.id == mine.id }
            if (found != null) return AppResult.Success(found.takeIf { it.deletedAt == null })
            since = page.nextCursor?.takeIf { page.hasMore && it > since } ?: return AppResult.Success(null)
        }
    }

    /**
     * Whether this mark of another device's stays. When both only say that the part is finished, it has been since the
     * first of the two. Else the one made last stays.
     */
    private suspend fun ReadingOrderPartMarkSyncPayload.standsAgainst(
        mine: ReadingOrderPartMarkEntity,
        mutation: ReadingOrderPartMarkMutation,
    ): Boolean {
        val theirFinish = finishedAt
        val myFinish = mutation.finishedAt
        val areBothFinishes = theirFinish != null && myFinish != null && countsFrom == mutation.countsFrom
        return if (areBothFinishes) theirFinish <= myFinish else isMadeAfter(mine)
    }

    /**
     * Whether the reader made this mark after [mine]. Its own times say so, and else when the server stored it, except
     * that the server also changes a mark by itself: once the whole book is finished, it takes the start of counting away.
     */
    private suspend fun ReadingOrderPartMarkSyncPayload.isMadeAfter(mine: ReadingOrderPartMarkEntity): Boolean {
        val saidAt = maxOf(finishedAt ?: 0, countsFrom ?: 0)
        if (saidAt > mine.updatedAt) return true
        return updatedAt > mine.updatedAt && (countsFrom != null || !isBookFinished())
    }

    private suspend fun ReadingOrderPartMarkSyncPayload.isBookFinished(): Boolean {
        val bookId = partDao.findById(entryId)?.bookId ?: return false
        return positionDao.get(BookId(bookId))?.isFinished == true
    }

    private fun ReadingOrderPartMarkSyncPayload.toMutation() =
        ReadingOrderPartMarkMutation(entryId = entryId, finishedAt = finishedAt, countsFrom = countsFrom)

    /** When the reader said this. The row [mine] can be older already: they may have undone it while it was being sent. */
    private fun ReadingOrderPartMarkMutation.saidAt(mine: ReadingOrderPartMarkEntity): Long =
        maxOf(mine.updatedAt, finishedAt ?: 0, countsFrom ?: 0)

    private companion object {
        val DONE: AppResult<Unit> = AppResult.Success(Unit)
    }
}
