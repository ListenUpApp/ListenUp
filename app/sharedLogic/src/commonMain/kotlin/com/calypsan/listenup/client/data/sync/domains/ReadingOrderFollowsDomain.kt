package com.calypsan.listenup.client.data.sync.domains

import com.calypsan.listenup.api.sync.ReadingOrderFollowSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ReadingOrderFollowEntity
import com.calypsan.listenup.client.data.sync.TargetedFetch

/**
 * The `reading_order_follows` domain (#962): the signed-in user's choice of order per series. User-scoped
 * own-data — the server sends only the caller's rows — so no [AccessGate]. Server-wins apply, soft
 * tombstones (a tombstone means "inherit"), full digest, outbox-backed writes keyed by the follow id
 * "<userId>:<seriesId>", under one op kind so a run of choices on one series coalesces to the last.
 *
 * **Re-reads.** The server never serves a user-scoped domain by id, so reconcile-on-drain and the dead-letter
 * heal read all of it: one row per series the user has chosen for. That puts back what a refused choice
 * replaced, the digest being blind to it at an unchanged revision. A refused first choice has no row on the
 * server to put back, so the heal deletes it, only while its revision is 0, which also keeps it out of the digest.
 *
 * **Tombstones.** Choosing again after a clear brings the same row back, so a queued choice holds back the
 * clear's tombstone; the re-read on drain delivers any that still stands, or failing that the next digest reconcile, which sees the
 * revision the held-back tombstone left on the row.
 */
internal fun readingOrderFollowsDomain(database: ListenUpDatabase): MirroredDomain<ReadingOrderFollowSyncPayload> {
    val apply = ReadingOrderFollowMirrorApply(database)
    return MirroredDomain(
        key = SyncDomains.READING_ORDER_FOLLOWS,
        apply = apply,
        conflict =
            ConflictPolicy.ServerWins(RevisionGuard { id -> database.readingOrderFollowDao().revisionOf(id) }),
        deletes = DeleteSemantics.SoftDelete(apply::tombstoneById),
        digest = fullDigest(database.readingOrderFollowDao()::digestRows),
        writes = WriteTier.Outbox(OutboxChannels.ReadingOrderFollows),
        outboxKeying =
            OutboxKeying(
                keysOf = { setOf(it.id) },
                refetchFor = { TargetedFetch.WholeDomain },
                discardUnacknowledged = database.readingOrderFollowDao()::deleteUnacknowledged,
                holdBackTombstone = database.readingOrderFollowDao()::raiseRevision,
            ),
    )
}

/** Room mapping for [ReadingOrderFollowSyncPayload]. */
internal class ReadingOrderFollowMirrorApply(
    private val database: ListenUpDatabase,
) : MirrorApply<ReadingOrderFollowSyncPayload> {
    override suspend fun upsert(payload: ReadingOrderFollowSyncPayload) {
        database.readingOrderFollowDao().upsert(
            ReadingOrderFollowEntity(
                id = payload.id,
                seriesId = payload.seriesId,
                choice = payload.choice.name,
                readingOrderId = payload.readingOrderId,
                revision = payload.revision,
                createdAt = payload.createdAt,
                updatedAt = payload.updatedAt,
                deletedAt = payload.deletedAt,
            ),
        )
    }

    /** Tombstone from a `Deleted` frame — the series inherits again. */
    suspend fun tombstoneById(
        id: String,
        deletedAt: Long,
        revision: Long,
    ) {
        database.readingOrderFollowDao().softDelete(id = id, deletedAt = deletedAt, revision = revision)
    }

    override suspend fun tombstoneFromItem(item: ReadingOrderFollowSyncPayload) {
        tombstoneById(id = item.id, deletedAt = item.deletedAt ?: item.updatedAt, revision = item.revision)
    }
}
