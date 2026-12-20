package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.ReadingOrderFollowMutation
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoice
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderChoiceKind
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.error.ErrorMapper
import com.calypsan.listenup.client.data.local.db.PublicProfileDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderFollowDao
import com.calypsan.listenup.client.data.local.db.ReadingOrderFollowEntity
import com.calypsan.listenup.client.data.sync.OfflineEditor
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannels
import com.calypsan.listenup.client.domain.model.ReadingOrder
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ReadingOrders
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.ReadingOrderRepository
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.IODispatcher
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.core.SeriesId
import com.calypsan.listenup.core.currentEpochMilliseconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Reading orders over the Room mirrors, with the reader's choice written through [OfflineEditor] on a
 * coalescing channel: each op carries the series' whole terminal state, so only the last one is worth sending.
 *
 * A choice's row id is "<userId>:<seriesId>", which the server computes the same way, so its echo lands on the
 * row written here. The row keeps the revision the server last gave it through every local write, a clear
 * included, so that echo is never mistaken for a stale one.
 */
internal class ReadingOrderRepositoryImpl(
    private val orderDao: ReadingOrderDao,
    private val entryDao: ReadingOrderBookDao,
    private val followDao: ReadingOrderFollowDao,
    private val publicProfileDao: PublicProfileDao,
    private val offlineEditor: OfflineEditor,
    private val authSession: AuthSession,
) : ReadingOrderRepository {
    override fun observeReadingOrders(): Flow<ReadingOrders> =
        combine(
            flow = orderDao.observeLive(),
            flow2 = entryDao.observeLive(),
            flow3 = followDao.observeLive(),
            flow4 = observeDisplayNames(),
        ) { orders, entries, follows, displayNames ->
            val entriesByOrder =
                entries.groupBy(
                    keySelector = { it.readingOrderId },
                    valueTransform = { ReadingOrderEntry(ReadingOrderEntryId(it.syncId), BookId(it.bookId)) },
                )
            ReadingOrders(
                orders =
                    orders.map { order ->
                        ReadingOrder(
                            id = ReadingOrderId(order.id),
                            seriesId = SeriesId(order.seriesId),
                            name = order.name,
                            makerName = displayNames[order.createdBy],
                            entries = entriesByOrder[order.id].orEmpty(),
                        )
                    },
                choices = follows.associate { SeriesId(it.seriesId) to it.toChoice() },
            )
        }.flowOn(IODispatcher) // groups the whole library's entries: keep it off the collector (Main).
            // Room re-runs a query on any write to its table, whether or not a row it returns changed.
            .distinctUntilChanged()

    /** Display names by user id. A profile row also changes with every listening total, which no order shows. */
    private fun observeDisplayNames(): Flow<Map<String, String>> =
        publicProfileDao
            .observeAll()
            .map { profiles -> profiles.associate { it.id to it.displayName } }
            .distinctUntilChanged()

    override suspend fun choose(
        seriesId: SeriesId,
        choice: ReadingOrderChoice?,
    ): AppResult<Unit> {
        val userId =
            authSession.getUserId()
                ?: return AppResult.Failure(ErrorMapper.map(IllegalStateException("No signed-in user")))
        val followId = "$userId:${seriesId.value}"
        return offlineEditor.edit(
            channel = OutboxChannels.ReadingOrderFollows,
            entityId = followId,
            patch = choice.toMutation(seriesId),
            op = OpKind.Upsert,
            coalesce = true,
        ) {
            val now = currentEpochMilliseconds()
            if (choice == null) {
                followDao.clear(id = followId, now = now)
            } else {
                val existing = followDao.findById(followId)
                followDao.upsert(
                    ReadingOrderFollowEntity(
                        id = followId,
                        seriesId = seriesId.value,
                        choice = choice.kind.name,
                        readingOrderId = choice.readingOrderIdOrNull()?.value,
                        revision = existing?.revision ?: 0,
                        createdAt = existing?.createdAt ?: now,
                        updatedAt = now,
                        deletedAt = null,
                    ),
                )
            }
        }
    }
}

private fun ReadingOrderChoice?.toMutation(seriesId: SeriesId): ReadingOrderFollowMutation =
    if (this == null) {
        ReadingOrderFollowMutation.Clear(seriesId.value)
    } else {
        ReadingOrderFollowMutation.Choose(seriesId.value, kind, readingOrderIdOrNull()?.value)
    }

/** A kind this build doesn't know can only come from a newer server; it reads as Series order. */
private fun ReadingOrderFollowEntity.toChoice(): ReadingOrderChoice =
    ReadingOrderChoice.from(
        kind = ReadingOrderChoiceKind.entries.firstOrNull { it.name == choice } ?: ReadingOrderChoiceKind.SERIES,
        readingOrderId = readingOrderId?.let(::ReadingOrderId),
    )
