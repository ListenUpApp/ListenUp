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
) {
    /** The last mark sent for each part since the app started: the server's copy of it is not another device's. */
    private val lastSent = mutableMapOf<String, ReadingOrderPartMarkMutation>()

    /** Sends [mutation], the mark with [id]. Success when the server has it, or something newer. */
    suspend fun send(
        id: String,
        mutation: ReadingOrderPartMarkMutation,
    ): AppResult<Unit> {
        val mine = markDao.findById(id) ?: return tell(id, mutation)
        return when (val theirs = changedSince(mine)) {
            is AppResult.Failure -> theirs
            is AppResult.Success -> if (theirs.data?.standsAgainst(mine, mutation) == true) DONE else tell(id, mutation)
        }
    }

    private suspend fun tell(
        id: String,
        mutation: ReadingOrderPartMarkMutation,
    ): AppResult<Unit> {
        lastSent[id] = mutation
        return readingOrders.call { service ->
            service.markReadingOrderPart(
                entryId = ReadingOrderEntryId(mutation.entryId),
                finishedAt = mutation.finishedAt,
                countsFrom = mutation.countsFrom,
            )
        }
    }

    /** The server's live mark, if another device has changed it since this one last heard of [mine]. */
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
            val theirs = page.decoded.firstOrNull { it.id == mine.id }
            if (theirs != null) return AppResult.Success(theirs.takeIf { it.deletedAt == null && !it.isFromHere() })
            since = page.nextCursor?.takeIf { page.hasMore && it > since } ?: return AppResult.Success(null)
        }
    }

    private fun ReadingOrderPartMarkSyncPayload.isFromHere(): Boolean =
        lastSent[id]?.let { it.finishedAt == finishedAt && it.countsFrom == countsFrom } == true

    /**
     * Whether this mark of another device's stays: it was made after [mine], or both only say that the part is finished,
     * which it has been since the first of the two.
     */
    private suspend fun ReadingOrderPartMarkSyncPayload.standsAgainst(
        mine: ReadingOrderPartMarkEntity,
        mutation: ReadingOrderPartMarkMutation,
    ): Boolean {
        val theirFinish = finishedAt
        val myFinish = mutation.finishedAt
        val isFirstFinish =
            theirFinish != null && myFinish != null && theirFinish <= myFinish && countsFrom == mutation.countsFrom
        return isFirstFinish || isMadeAfter(mine)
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

    private companion object {
        val DONE: AppResult<Unit> = AppResult.Success(Unit)
    }
}
