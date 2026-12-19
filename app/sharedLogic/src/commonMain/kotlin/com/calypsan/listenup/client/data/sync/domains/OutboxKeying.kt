package com.calypsan.listenup.client.data.sync.domains

import com.calypsan.listenup.client.data.sync.TargetedFetch

/**
 * How a domain's outbox keys relate to its rows, for a domain whose repository keys queued ops by
 * something other than the row's wire id.
 *
 * Since SERVER-SYNC-04 an inbound frame names a row by its opaque wire id, but a repository keys
 * its ops by the identity it writes under: a rating by its book (so a book's edits coalesce and stay
 * FIFO even when the server re-ids the row), a junction by its `"parent:child"` pair. Both halves of
 * the framework that look an op up need a translation, one in each direction:
 *  - [keysOf]: the anti-flicker shield asks "is a local edit queued for the entity this inbound
 *    payload describes?" under every key such an edit could be filed under.
 *  - [refetchFor]: reconcile-on-drain and the DRIFT-1 heal re-read the entity behind an op, so they
 *    need a fetch the domain's server side can actually serve for that key.
 *
 * A domain whose ops are keyed by the wire id declares none; the framework then uses the id as-is.
 */
internal data class OutboxKeying<in T>(
    /** Every outbox key a queued local edit to the entity [T] describes could be filed under. */
    val keysOf: suspend (payload: T) -> Set<String>,
    /** The targeted fetch that re-reads the entity behind an op keyed `outboxKey`; null when none can. */
    val refetchFor: suspend (outboxKey: String) -> TargetedFetch?,
    /**
     * Undoes the optimistic local write for `outboxKey` when its op is dead-lettered or dismissed and
     * no targeted fetch can re-read the entity — [refetchFor] is null, or its re-read by id came back
     * without the key. Null for a domain whose heal is a re-fetch alone.
     */
    val discardUnacknowledged: (suspend (outboxKey: String) -> Unit)? = null,
    /**
     * Opts the domain into holding back the server's tombstone for a row while an op is queued for it, as a live
     * row always is. For a domain where the op after a delete can bring the same row back: the delete's own frame
     * would otherwise undo it. Runs instead of the tombstone, in its transaction, and must leave the row live but
     * raise its revision to the tombstone's. The sync cursor moves past the held-back frame, so that raised
     * revision is the only record of it: the digest then disagrees with the server's until the delete lands, even
     * if the re-read after the drain never happens. Needs ops keyed by the wire id, since a tombstone names
     * nothing else, and a [refetchFor] that returns tombstones. Null applies every tombstone at once.
     */
    val holdBackTombstone: (suspend (id: String, revision: Long) -> Unit)? = null,
)

/** The outbox key of a junction row: its `"parent:child"` pair, e.g. `"$bookId:$moodId"`. */
internal fun junctionOutboxKey(
    parentId: String,
    childId: String,
): String = "$parentId:$childId"

/** The parent half of a [junctionOutboxKey]. */
internal fun junctionOutboxParent(outboxKey: String): String = outboxKey.substringBefore(':')

/** The child half of a [junctionOutboxKey]. */
internal fun junctionOutboxChild(outboxKey: String): String = outboxKey.substringAfter(':')
