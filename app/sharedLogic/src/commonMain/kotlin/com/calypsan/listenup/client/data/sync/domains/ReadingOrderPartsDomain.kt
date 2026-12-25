package com.calypsan.listenup.client.data.sync.domains

import com.calypsan.listenup.api.sync.ReadingOrderPartSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ReadingOrderPartEntity
import com.calypsan.listenup.client.data.sync.TargetedFetch

/**
 * The `reading_order_parts` domain (#1728): the parts of books in reading orders, each mirrored under its own entry id.
 * It works as [readingOrderBooksDomain] does, which says why: server-wins apply, soft tombstones by id, full digest,
 * outbox-backed writes, and an access gate on the book.
 *
 * **Outbox keying.** Everything done to one part is keyed by its entry id. Rearranging an order goes through
 * [OutboxChannels.ReadingOrderBooks], keyed by the order, and moves parts too: when it is refused, this domain is owed
 * a heal under the order's id ([OutboxChannel.alsoChanges]), as it is after a refused delete of the order. That key
 * re-reads every part of the order's books. An order without parts here has nothing to put back, so nothing is asked:
 * the server may be too old to know this domain.
 *
 * **Tombstones.** Putting a part back brings the same row back, so what is queued for a part holds the tombstone of an
 * earlier removal back, as [readingOrderFollowsDomain] does for a choice.
 */
internal fun readingOrderPartsDomain(database: ListenUpDatabase): MirroredDomain<ReadingOrderPartSyncPayload> {
    val dao = database.readingOrderPartDao()
    val apply = ReadingOrderPartMirrorApply(database)
    return MirroredDomain(
        key = SyncDomains.READING_ORDER_PARTS,
        apply = apply,
        conflict = ConflictPolicy.ServerWins(RevisionGuard { id -> dao.revisionOf(id) }),
        deletes = DeleteSemantics.SoftDelete(dao::softDelete),
        digest = fullDigest(dao::digestRows),
        writes = WriteTier.Outbox(OutboxChannels.ReadingOrderParts),
        accessGate =
            AccessGate(
                liveIds = dao::liveIds,
                tombstoneByIds = dao::tombstoneByIds,
                unacknowledgedIds = dao::unacknowledgedIds,
                delta =
                    AccessDeltaPolicy.Targeted(
                        // After the books gate, and after world events (9) so that the delta order stays total.
                        order = 10,
                        axis = ScopeAxis.Books,
                        fetchFor = { TargetedFetch.ByBookIds(it) },
                        candidatesFor = { bookIds ->
                            bookIds
                                .chunked(SQLITE_IN_CHUNK)
                                .flatMapTo(mutableSetOf()) { dao.liveIdsForBooks(it) }
                        },
                    ),
            ),
        outboxKeying =
            OutboxKeying(
                keysOf = { setOf(it.id) },
                refetchFor = { key ->
                    dao
                        .everyPartOf(key)
                        .map { it.bookId }
                        .distinct()
                        .takeIf { it.isNotEmpty() }
                        ?.let { TargetedFetch.ByBookIds(it) }
                        ?: dao.findById(key)?.let { TargetedFetch.ByIds([key]) }
                },
                discardUnacknowledged = dao::deleteUnacknowledged,
                holdBackTombstone = dao::raiseRevision,
            ),
    )
}

/** Room mapping for [ReadingOrderPartSyncPayload]. */
internal class ReadingOrderPartMirrorApply(
    private val database: ListenUpDatabase,
) : MirrorApply<ReadingOrderPartSyncPayload> {
    override suspend fun upsert(payload: ReadingOrderPartSyncPayload) {
        database.readingOrderPartDao().upsert(
            ReadingOrderPartEntity(
                id = payload.id,
                readingOrderId = payload.readingOrderId,
                bookId = payload.bookId,
                position = payload.position,
                name = payload.name,
                firstNumber = payload.first.number,
                firstTitle = payload.first.title,
                firstStartMs = payload.first.startMs,
                lastNumber = payload.last.number,
                lastTitle = payload.last.title,
                lastStartMs = payload.last.startMs,
                endMs = payload.endMs,
                chaptersLost = payload.chaptersLost,
                revision = payload.revision,
                createdAt = payload.createdAt,
                deletedAt = payload.deletedAt,
            ),
        )
    }

    /** Tombstones ship with everything but the identity blanked, so they apply by id only. */
    override suspend fun tombstoneFromItem(item: ReadingOrderPartSyncPayload) {
        database.readingOrderPartDao().softDelete(
            id = item.id,
            deletedAt = item.deletedAt ?: item.updatedAt,
            revision = item.revision,
        )
    }
}
