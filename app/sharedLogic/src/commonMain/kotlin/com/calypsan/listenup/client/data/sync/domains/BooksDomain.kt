package com.calypsan.listenup.client.data.sync.domains

import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.client.data.local.db.BookEntityMapper
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.documents.DocumentStorage
import com.calypsan.listenup.client.data.sync.TargetedFetch
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.core.BookId

/**
 * The `books` domain: atomic aggregate apply (see [BookMirrorApply]), server-wins,
 * soft-delete tombstones, full digest, access-gated, outbox updates.
 *
 * **Echo no-flicker:** delivered structurally by the engine's entity-level in-flight shield
 * ([OutboxInFlightQuery]), not by a books-specific echo path. While a queued `books` edit for a
 * book is still in flight, the apply choke point skips any inbound snapshot for that book — so a
 * stale echo cannot revert the optimistic edit. Once the edit drains, its own echo (the freshest
 * full snapshot) applies and the row converges. A book with no in-flight edit applies normally.
 *
 * **Why server-wins is safe for offline edits:** a queued outbox edit carries
 * per-field `fieldProvenance` (USER tier), so the server folds the user's fields
 * before the resulting event ever echoes back — an inbound snapshot never reverts a
 * user edit that reached the server, and one that hasn't yet is replayed by the
 * outbox after this apply. `WriteTier.Outbox(OutboxChannels.Books)` declares that
 * posture (books edits queue as [OpKind.Update] ops on the `books` channel).
 *
 * **Access gate:** the server's `pullSince` for books is filtered to the caller's
 * accessible set, so an `AccessChanged` reconcile must prune local rows the user can
 * no longer see. The [AccessGate] tombstones (not hard-deletes) every live row outside
 * the accessible set — revoked books disappear from view but restore losslessly if
 * access is re-granted — then its `afterPrune` drops the pruned books' cached readers. Their
 * `playback_positions` stay for that re-grant; Continue Listening only shows books that are here.
 *
 * **Digest:** full participation — books are revision-fingerprintable, and
 * `digestRows` excludes soft-deleted rows, matching the server's (tombstone-excluding) digest
 * exactly, so a member who tombstoned a book locally converges instead of drifting forever (F1).
 */
internal fun booksDomain(
    database: ListenUpDatabase,
    mapper: BookEntityMapper,
    imageStorage: ImageStorage,
    documentStorage: DocumentStorage? = null,
): MirroredDomain<BookSyncPayload> {
    val apply =
        BookMirrorApply(
            database = database,
            mapper = mapper,
            imageStorage = imageStorage,
            documentStorage = documentStorage,
        )
    return MirroredDomain(
        key = SyncDomains.BOOKS,
        apply = apply,
        conflict =
            ConflictPolicy.ServerWins(
                revisionGuard = RevisionGuard { id -> database.bookDao().revisionOf(BookId(id)) },
            ),
        deletes = DeleteSemantics.SoftDelete(apply::tombstoneById),
        digest = fullDigest(database.bookDao()::digestRows),
        writes = WriteTier.Outbox(OutboxChannels.Books),
        accessGate =
            AccessGate(
                liveIds = database.bookDao()::liveIds,
                tombstoneByIds = database.bookDao()::tombstoneByIds,
                // A book is fetched by its own id; every requested id is a prune candidate.
                delta =
                    AccessDeltaPolicy.Targeted(
                        order = 2,
                        axis = ScopeAxis.Books,
                        fetchFor = { TargetedFetch.ByIds(it) },
                        candidatesFor = { it.toSet() },
                    ),
                // Who reads a revoked book is no longer this user's to know.
                afterPrune = database.bookReadershipDao()::deleteForBooks,
            ),
    )
}
