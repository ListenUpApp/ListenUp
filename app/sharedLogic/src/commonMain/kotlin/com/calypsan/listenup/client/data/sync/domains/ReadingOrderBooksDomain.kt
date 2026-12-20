package com.calypsan.listenup.client.data.sync.domains

import com.calypsan.listenup.api.sync.ReadingOrderBookSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.ReadingOrderBookEntity
import com.calypsan.listenup.client.data.sync.TargetedFetch

/**
 * The `reading_order_books` domain (#962): a reading order's entries, each mirrored under its own entry id
 * ([ReadingOrderBookEntity.syncId], the wire id, matched by identity and never parsed). The client mints that
 * id for an optimistic add and the server stores the entry under it, so the echo replaces the row in place.
 * Server-wins apply, soft tombstones (applied by entry id, because the server blanks the pair on tombstones),
 * full digest, outbox-backed writes.
 *
 * **Access gate.** An entry names a book, so it is visible only while its book is: the server filters the
 * pull and firehose per row, and this gate prunes rows locally when a book leaves the viewer's scope —
 * ordered after the books gate, which decides the book first.
 *
 * **Outbox keying.** Add and remove are keyed by the entry id, so the in-flight shield holds back just that
 * entry's echoes. A reorder is keyed by the bare order id and is deliberately NOT shielded — the
 * `shelf_books` reasoning: shielding every frame for the order would also hold back another device's add.
 * A stale echo may briefly flicker a queued reorder; the reorder's own echo restores it when it drains.
 *
 * **Re-reads.** Reconcile-on-drain and the dead-letter heal re-read an entry op by its entry id, through the
 * server's access-filtered pull by id, so a held-back echo lands as soon as the op drains and a refused remove
 * gets its entry back. A refused add's entry was never stored, so that re-read returns nothing and the heal
 * deletes the entry instead ([OutboxKeying.discardUnacknowledged]) — only while its revision is 0, so an entry
 * the server acknowledged is never removed by it — and a revision-0 row stays out of the digest. A reorder's
 * re-read takes every entry of the order's books, so a refused one puts the server's positions back; the
 * digest can't see a position-only change. The heal of a refused order delete is keyed by the order too, and gets
 * back the entries the delete took.
 */
internal fun readingOrderBooksDomain(database: ListenUpDatabase): MirroredDomain<ReadingOrderBookSyncPayload> {
    val apply = ReadingOrderBookMirrorApply(database)
    return MirroredDomain(
        key = SyncDomains.READING_ORDER_BOOKS,
        apply = apply,
        conflict =
            ConflictPolicy.ServerWins(
                RevisionGuard { syncId -> database.readingOrderBookDao().revisionOfSyncId(syncId) },
            ),
        deletes =
            DeleteSemantics.SoftDelete {
                id,
                deletedAt,
                revision,
                ->
                apply.tombstoneById(id, deletedAt, revision)
            },
        digest = fullDigest(database.readingOrderBookDao()::digestRows),
        writes = WriteTier.Outbox(OutboxChannels.ReadingOrderBooks),
        accessGate =
            AccessGate(
                liveIds = database.readingOrderBookDao()::liveIds,
                tombstoneByIds = database.readingOrderBookDao()::tombstoneByIds,
                unacknowledgedIds = database.readingOrderBookDao()::unacknowledgedIds,
                delta =
                    AccessDeltaPolicy.Targeted(
                        // After the books gate: a membership is decidable once its book is. After entities (7)
                        // too, so the delta order stays total.
                        order = 8,
                        axis = ScopeAxis.Books,
                        fetchFor = { TargetedFetch.ByBookIds(it) },
                        candidatesFor = { bookIds ->
                            bookIds
                                .chunked(SQLITE_IN_CHUNK)
                                .flatMapTo(mutableSetOf()) { database.readingOrderBookDao().liveSyncIdsForBooks(it) }
                        },
                    ),
            ),
        outboxKeying =
            OutboxKeying(
                keysOf = { setOf(it.id) },
                refetchFor = { key ->
                    // A reorder, and the heal of an order's refused delete, are keyed by the order: re-read every
                    // entry of its books. Anything else is keyed by its entry id, which the access-filtered pull
                    // serves directly.
                    database
                        .readingOrderBookDao()
                        .bookIdsForOrder(key)
                        .takeIf { it.isNotEmpty() }
                        ?.let { TargetedFetch.ByBookIds(it) }
                        ?: TargetedFetch.ByIds([key])
                },
                discardUnacknowledged = { key -> database.readingOrderBookDao().deleteUnacknowledged(key) },
            ),
    )
}

/** Room mapping for [ReadingOrderBookSyncPayload] entry payloads. */
internal class ReadingOrderBookMirrorApply(
    private val database: ListenUpDatabase,
) : MirrorApply<ReadingOrderBookSyncPayload> {
    override suspend fun upsert(payload: ReadingOrderBookSyncPayload) {
        database.readingOrderBookDao().upsert(
            ReadingOrderBookEntity(
                readingOrderId = payload.readingOrderId,
                bookId = payload.bookId,
                syncId = payload.id,
                position = payload.position,
                revision = payload.revision,
                createdAt = payload.createdAt,
                deletedAt = payload.deletedAt,
            ),
        )
    }

    /** Tombstone from a `Deleted` frame by entry id; the event's own revision makes a replay a no-op. */
    suspend fun tombstoneById(
        id: String,
        deletedAt: Long,
        revision: Long,
    ) {
        database.readingOrderBookDao().tombstoneBySyncId(syncId = id, deletedAt = deletedAt, revision = revision)
    }

    /** Catch-up tombstones ship with the pair blanked, so they apply by entry id only. */
    override suspend fun tombstoneFromItem(item: ReadingOrderBookSyncPayload) {
        tombstoneById(id = item.id, deletedAt = item.deletedAt ?: item.updatedAt, revision = item.revision)
    }
}
