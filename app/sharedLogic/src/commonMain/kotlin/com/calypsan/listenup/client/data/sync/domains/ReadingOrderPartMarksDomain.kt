package com.calypsan.listenup.client.data.sync.domains

import com.calypsan.listenup.api.sync.ReadingOrderPartMarkSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartMarkEntity
import com.calypsan.listenup.client.data.sync.TargetedFetch

/**
 * The `reading_order_part_marks` domain (#1728): what the signed-in user said by hand about each part. User-scoped
 * own-data, so no [AccessGate]; everything else as in [readingOrderFollowsDomain], which says why: ops keyed by the
 * mark's id under one kind, so that a mark and its undo coalesce; the whole domain re-read after an op or for a heal;
 * a refused first mark deleted, only while its revision is 0.
 *
 * **Tombstones.** The server takes a mark away when its part is given other chapters. Marking again brings the same row
 * back, so a queued mark holds that tombstone back.
 *
 * **A refused delete of an order** owes this domain a heal under the order's id ([OutboxChannel.alsoChanges]). As in
 * [readingOrderPartsDomain], nothing is asked for an order without parts: the server may be too old for them.
 */
internal fun readingOrderPartMarksDomain(database: ListenUpDatabase): MirroredDomain<ReadingOrderPartMarkSyncPayload> {
    val dao = database.readingOrderPartMarkDao()
    val partDao = database.readingOrderPartDao()
    return MirroredDomain(
        key = SyncDomains.READING_ORDER_PART_MARKS,
        apply = ReadingOrderPartMarkMirrorApply(database),
        conflict = ConflictPolicy.ServerWins(RevisionGuard { id -> dao.revisionOf(id) }),
        deletes = DeleteSemantics.SoftDelete(dao::softDelete),
        digest = fullDigest(dao::digestRows),
        writes = WriteTier.Outbox(OutboxChannels.ReadingOrderPartMarks),
        outboxKeying =
            OutboxKeying(
                keysOf = { setOf(it.id) },
                refetchFor = { key ->
                    val isAsked = dao.findById(key) != null || partDao.everyPartOf(key).isNotEmpty()
                    if (isAsked) TargetedFetch.WholeDomain else null
                },
                discardUnacknowledged = dao::deleteUnacknowledged,
                holdBackTombstone = dao::raiseRevision,
            ),
    )
}

/** Room mapping for [ReadingOrderPartMarkSyncPayload]. */
internal class ReadingOrderPartMarkMirrorApply(
    private val database: ListenUpDatabase,
) : MirrorApply<ReadingOrderPartMarkSyncPayload> {
    override suspend fun upsert(payload: ReadingOrderPartMarkSyncPayload) {
        database.readingOrderPartMarkDao().upsert(
            ReadingOrderPartMarkEntity(
                id = payload.id,
                entryId = payload.entryId,
                finishedAt = payload.finishedAt,
                countsFrom = payload.countsFrom,
                revision = payload.revision,
                createdAt = payload.createdAt,
                updatedAt = payload.updatedAt,
                deletedAt = payload.deletedAt,
            ),
        )
    }

    override suspend fun tombstoneFromItem(item: ReadingOrderPartMarkSyncPayload) {
        database.readingOrderPartMarkDao().softDelete(
            id = item.id,
            deletedAt = item.deletedAt ?: item.updatedAt,
            revision = item.revision,
        )
    }
}
