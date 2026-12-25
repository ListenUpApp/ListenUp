package com.calypsan.listenup.client.data.sync

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.flatten
import com.calypsan.listenup.api.result.map
import com.calypsan.listenup.client.core.error.ErrorMapper
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.client.data.local.db.TransactionRunner
import com.calypsan.listenup.client.data.sync.domains.OpKind
import com.calypsan.listenup.client.data.sync.domains.OutboxChannel
import com.calypsan.listenup.client.domain.repository.AuthSession

/**
 * The one repo-side helper for offline-first entity edits, replacing the copy-pasted auth-guard +
 * transaction + enqueue tail in every edit repository.
 *
 * [edit] writes the domain's optimistic Room merge ([applyLocally]) and enqueues a durable pending
 * op keyed by the domain's identity **in one transaction** — all-or-nothing, so a crash can never
 * leave a committed local edit without its outbox row (a silently lost sync). The edit therefore
 * persists and replays on reconnect rather than failing offline; the authoritative state still
 * arrives via the sync engine. Callers pass only the two irreducible facts: which entity, and
 * how to merge the patch into Room. A failing local write rolls the transaction back and surfaces
 * as a typed [AppResult.Failure] — [edit] never throws (cancellation excepted).
 */
internal class OfflineEditor(
    private val pendingQueue: PendingOperationQueue,
    private val transactionRunner: TransactionRunner,
    private val authSession: AuthSession,
) {
    /**
     * Applies [applyLocally] and enqueues the encoded [patch] for [channel] in ONE
     * transaction: a crash between the two leaves no half-synced state. [op] must be
     * declared by the channel (`check`ed at the queue — a programming error, not a
     * runtime mystery).
     *
     * The outbox row write stays INSIDE the transaction (atomic with the optimistic Room
     * merge), but the enqueue SIGNAL is ticked only AFTER the transaction commits. Ticking it
     * inside the transaction (as a bare [PendingOperationQueue.enqueue] does) races the drain
     * collector: it could wake, read pre-commit state that can't yet see the new row, find
     * nothing, and strand the op until the next unrelated trigger. Passing `signal = false`
     * and calling [PendingOperationQueue.signalEnqueued] post-commit closes that window.
     *
     * [coalesce] drops any op already queued for the same channel, entity and kind before enqueuing
     * this one. Off by default: for most edits every queued op is a step someone took, and dropping
     * the earlier ones would lose intent. It is right only where the payload carries the whole
     * terminal state, so an earlier one has nothing left to say — a shelf permutation, for
     * instance, of which ten dragged offline are nine round-trips nobody needs.
     */
    suspend fun <T : Any> edit(
        channel: OutboxChannel<T>,
        entityId: String,
        patch: T,
        op: OpKind = OpKind.Update,
        coalesce: Boolean = false,
        applyLocally: suspend () -> Unit,
    ): AppResult<Unit> {
        val ownerUserId = authSession.getUserId() ?: return noSignedInUser()
        return suspendRunCatching {
            transactionRunner.atomically {
                applyLocally()
                pendingQueue.enqueue(
                    channel = channel,
                    entityId = entityId,
                    op = op,
                    payload = contractJson.encodeToString(channel.serializer, patch),
                    ownerUserId = ownerUserId,
                    coalesce = coalesce,
                    signal = false,
                )
            }
        }.map { pendingQueue.signalEnqueued() }
    }

    /**
     * Runs [block] in ONE transaction, with every op it queues: for an edit that reads before it writes, or that
     * queues more than one op. The ops go out in the order queued. As in [edit], the enqueue signal waits for the
     * commit.
     *
     * A failure [block] returns passes through, and does not roll back: decide before writing. One it throws does
     * roll back, and surfaces as a typed [AppResult.Failure].
     */
    suspend fun <R> editTogether(block: suspend OutboxBatch.() -> AppResult<R>): AppResult<R> {
        val ownerUserId = authSession.getUserId() ?: return noSignedInUser()
        val batch = OutboxBatch(pendingQueue, ownerUserId)
        val result = suspendRunCatching { transactionRunner.atomically { batch.block() } }.flatten()
        if (batch.hasQueued) pendingQueue.signalEnqueued()
        return result
    }

    /**
     * Deletes [entityId] on this device through [applyLocally] and queues its delete in place of everything still
     * queued about it, in one transaction: see [PendingOperationQueue.enqueueDelete], which says what is withdrawn
     * and when the server is not told at all.
     *
     * Waits for a drain in progress, and the user may sign out meanwhile. The delete then changes nothing, queues
     * nothing and succeeds: their library has left the device, and whoever is there now asked for none of this. A
     * sign-out wipes the library before it clears the user, so [applyLocally] answers whether the entity was still
     * there to delete.
     */
    suspend fun <T : Any> delete(
        channel: OutboxChannel<T>,
        entityId: String,
        patch: T,
        applyLocally: suspend OutboxBatch.() -> Boolean,
    ): AppResult<Unit> {
        val ownerUserId = authSession.getUserId() ?: return noSignedInUser()
        return suspendRunCatching {
            pendingQueue.enqueueDelete(
                channel = channel,
                entityId = entityId,
                payload = contractJson.encodeToString(channel.serializer, patch),
                ownerUserId = ownerUserId,
            ) {
                authSession.getUserId() == ownerUserId && OutboxBatch(pendingQueue, ownerUserId).applyLocally()
            }
        }
    }

    private fun noSignedInUser() = AppResult.Failure(ErrorMapper.map(IllegalStateException("No signed-in user")))

    /**
     * Withdraws [channel]'s queued [op] for [entityId] if it was never sent, applying [restoreLocally] in
     * the same transaction — an offline-first undo of a just-queued write. See
     * [PendingOperationQueue.cancelUnsent] for the three outcomes. A failing local write rolls the
     * withdrawal back and surfaces as a typed [AppResult.Failure]; this never throws (cancellation excepted).
     */
    suspend fun cancelUnsent(
        channel: OutboxChannel<*>,
        entityId: String,
        op: OpKind,
        restoreLocally: suspend () -> Unit,
    ): AppResult<UnsentCancel> =
        suspendRunCatching {
            pendingQueue.cancelUnsent(channel, entityId, op) {
                transactionRunner.atomically { restoreLocally() }
            }
        }
}

/**
 * The ops one [OfflineEditor] transaction queues. They are stamped in sequence, so the server gets them in the
 * order they were queued, and none wakes the drain: the editor does that once the transaction commits.
 *
 * @property ownerUserId the signed-in user whose edit this is.
 */
internal class OutboxBatch(
    private val pendingQueue: PendingOperationQueue,
    val ownerUserId: String,
) {
    /** Whether anything was queued, so there is something to wake the drain for. */
    var hasQueued: Boolean = false
        private set

    /** Queues [patch] for [entityId]. [coalesce] as in [OfflineEditor.edit]. */
    suspend fun <T : Any> queue(
        channel: OutboxChannel<T>,
        entityId: String,
        patch: T,
        op: OpKind = OpKind.Update,
        coalesce: Boolean = false,
    ) {
        pendingQueue.enqueue(
            channel = channel,
            entityId = entityId,
            op = op,
            payload = contractJson.encodeToString(channel.serializer, patch),
            ownerUserId = ownerUserId,
            coalesce = coalesce,
            signal = false,
            inSequence = true,
        )
        hasQueued = true
    }

    /**
     * Drops what is queued as [op] for [entityId]: it is about something this edit deletes. Only inside
     * [OfflineEditor.delete].
     */
    suspend fun withdraw(
        channel: OutboxChannel<*>,
        entityId: String,
        op: OpKind,
    ) = pendingQueue.withdraw(channel, entityId, op)

    /** Puts [patch] in the place of the [op] still queued for [entityId]. Does nothing when none is. */
    suspend fun <T : Any> replaceQueued(
        channel: OutboxChannel<T>,
        entityId: String,
        patch: T,
        op: OpKind,
    ) {
        if (pendingQueue.queuedPayload(channel, entityId, op) == null) return
        queue(channel = channel, entityId = entityId, patch = patch, op = op, coalesce = true)
    }
}
