package com.calypsan.listenup.client.data.local.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Update
import com.calypsan.listenup.client.data.sync.MAX_RETRYABLE_ATTEMPTS
import com.calypsan.listenup.client.data.sync.SET_ASIDE
import kotlinx.coroutines.flow.Flow

/**
 * DAO for the v2 pending-operation queue used by the client sync engine. See
 * [PendingOperationV2Entity] for the row schema and ordering contract.
 */
@Dao
internal interface PendingOperationV2Dao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(op: PendingOperationV2Entity)

    @Query("SELECT * FROM pending_operation WHERE clientOpId = :clientOpId")
    suspend fun get(clientOpId: String): PendingOperationV2Entity?

    @Query("DELETE FROM pending_operation WHERE clientOpId = :clientOpId")
    suspend fun delete(clientOpId: String)

    @Update
    suspend fun update(op: PendingOperationV2Entity)

    /**
     * Earliest-enqueued op per (domainName, entityId) group with retry budget remaining.
     * Per-entity FIFO: if an op for entity `E` is in flight, the next op for `E` waits;
     * ops on other entities can drain in parallel.
     *
     * Same-`enqueuedAt` ties (same-millisecond enqueue) are broken deterministically by
     * `clientOpId ASC` via the `ROW_NUMBER()` window function, rather than relying on
     * SQLite's undocumented bare-column `GROUP BY` tie-break. In practice ties are also
     * prevented at the source — [PendingOperationV2Dao] callers (see `PendingOperationQueue.enqueue`)
     * bump `enqueuedAt` so a second op for an entity that already has one queued is never
     * enqueued at the same instant — but this ordering holds even if that invariant is
     * ever violated.
     *
     * [ownerUserId], when non-null, is the structural guard against draining an orphaned op
     * under the wrong user's session: an op enqueued by a just-signed-out user's in-flight
     * write (a race the enqueue-time owner stamp alone can't close — see `OfflineEditor.edit`)
     * simply never matches a different active owner, no matter when it lands in the table.
     * `null` means unscoped (pre-existing behavior; every production caller passes the active
     * owner via [PendingOperationQueue]).
     */
    @Query(
        """
        SELECT clientOpId, domainName, entityId, opType, payload, enqueuedAt, lastAttemptAt, failureCount, lastError, ownerUserId,
               mayHaveLanded
          FROM (
              SELECT *, ROW_NUMBER() OVER (
                  PARTITION BY domainName, entityId
                  ORDER BY enqueuedAt ASC, clientOpId ASC
              ) AS rn
                FROM pending_operation
               WHERE failureCount <= :maxAttempts
                 AND (:ownerUserId IS NULL OR ownerUserId = :ownerUserId)
          )
         WHERE rn = 1
         ORDER BY enqueuedAt ASC, clientOpId ASC
        """,
    )
    suspend fun nextDispatchable(
        ownerUserId: String? = null,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    ): List<PendingOperationV2Entity>

    /**
     * Count of ops still within retry budget — i.e. rows a future drain wave could dispatch.
     * See [nextDispatchable] for the [ownerUserId] scoping contract.
     */
    @Query(
        """
        SELECT COUNT(*) FROM pending_operation
         WHERE failureCount <= :maxAttempts
           AND (:ownerUserId IS NULL OR ownerUserId = :ownerUserId)
        """,
    )
    suspend fun countDispatchable(
        ownerUserId: String? = null,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    ): Int

    /**
     * Latest `enqueuedAt` among all ops (dispatchable or dead-lettered) for (domainName, entityId),
     * or null if none are queued. Backs the enqueue-time monotonic bump in `PendingOperationQueue.enqueue`
     * that keeps same-entity ops from ever tying on `enqueuedAt`.
     */
    @Query("SELECT MAX(enqueuedAt) FROM pending_operation WHERE domainName = :domainName AND entityId = :entityId")
    suspend fun maxEnqueuedAtFor(
        domainName: String,
        entityId: String,
    ): Long?

    /** Latest `enqueuedAt` among all ops of [domainName], dead letters included, or null if there are none. */
    @Query("SELECT MAX(enqueuedAt) FROM pending_operation WHERE domainName = :domainName")
    suspend fun maxEnqueuedAtIn(domainName: String): Long?

    /**
     * True when a still-dispatchable (within retry budget) op exists for (domainName, entityId).
     * Backs the anti-flicker in-flight shield: an inbound echo/catch-up for an entity with a queued
     * local edit is skipped so the optimistic state survives until the edit's own echo lands.
     *
     * Dead letters (`failureCount > maxAttempts`) are EXCLUDED, so a terminally-failed op stops
     * counting as in-flight — the shield lifts and the entity converges to server truth. See
     * [nextDispatchable] for the [ownerUserId] scoping contract.
     */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM pending_operation
             WHERE domainName = :domainName
               AND entityId = :entityId
               AND failureCount <= :maxAttempts
               AND (:ownerUserId IS NULL OR ownerUserId = :ownerUserId)
        )
        """,
    )
    suspend fun hasQueuedOp(
        domainName: String,
        entityId: String,
        ownerUserId: String? = null,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    ): Boolean

    /**
     * Whether [domainName] still has any dispatchable op queued, for any entity — the domain-wide
     * form of [hasQueuedOp]. Dead letters are excluded for the same reason. See [nextDispatchable]
     * for the [ownerUserId] scoping contract.
     */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM pending_operation
             WHERE domainName = :domainName
               AND failureCount <= :maxAttempts
               AND (:ownerUserId IS NULL OR ownerUserId = :ownerUserId)
        )
        """,
    )
    suspend fun hasQueuedOpInDomain(
        domainName: String,
        ownerUserId: String? = null,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    ): Boolean

    /**
     * Live queue depth: ops still eligible for dispatch. Dead letters are counted separately.
     * See [nextDispatchable] for the [ownerUserId] scoping contract.
     */
    @Query(
        """
        SELECT COUNT(*) FROM pending_operation
         WHERE failureCount <= :maxAttempts
           AND (:ownerUserId IS NULL OR ownerUserId = :ownerUserId)
        """,
    )
    fun observeQueueDepth(
        ownerUserId: String? = null,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    ): Flow<Int>

    /**
     * Terminal ops that exhausted their retry budget — the dead-letter count. Ops [SET_ASIDE] with a refused
     * create are not failures of their own. See [nextDispatchable] for the [ownerUserId] scoping contract.
     */
    @Query(
        """
        SELECT COUNT(*) FROM pending_operation
         WHERE failureCount > :maxAttempts
           AND failureCount != $SET_ASIDE
           AND (:ownerUserId IS NULL OR ownerUserId = :ownerUserId)
        """,
    )
    fun observeDeadLetterCount(
        ownerUserId: String? = null,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    ): Flow<Int>

    /**
     * One-shot dead-letter count — the same predicate as [observeDeadLetterCount] read directly.
     * A plain suspend `SELECT` sees a committed write immediately, without waiting on Room's
     * [androidx.room3.InvalidationTracker] to notify the reactive Flow; tests use it to confirm a
     * write landed deterministically, decoupled from invalidation-propagation latency. Removing a profile asks it
     * whether the server lacks anything of theirs.
     */
    @Query(
        "SELECT COUNT(*) FROM pending_operation WHERE failureCount > :maxAttempts AND failureCount != $SET_ASIDE",
    )
    suspend fun countDeadLetters(maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS): Int

    /**
     * Live snapshots of ops still within retry budget, oldest first. Backs the
     * sync indicator's visible pending list. See [nextDispatchable] for the
     * [ownerUserId] scoping contract.
     */
    @Query(
        """
        SELECT * FROM pending_operation
         WHERE failureCount <= :maxAttempts
           AND (:ownerUserId IS NULL OR ownerUserId = :ownerUserId)
         ORDER BY enqueuedAt ASC
        """,
    )
    fun observePending(
        ownerUserId: String? = null,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    ): Flow<List<PendingOperationV2Entity>>

    /**
     * Live snapshots of terminally failed ops (past [maxAttempts]), oldest first, without those [SET_ASIDE].
     * Backs the sync indicator's failed-operations list. See [nextDispatchable] for
     * the [ownerUserId] scoping contract.
     */
    @Query(
        """
        SELECT * FROM pending_operation
         WHERE failureCount > :maxAttempts
           AND failureCount != $SET_ASIDE
           AND (:ownerUserId IS NULL OR ownerUserId = :ownerUserId)
         ORDER BY enqueuedAt ASC
        """,
    )
    fun observeFailed(
        ownerUserId: String? = null,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    ): Flow<List<PendingOperationV2Entity>>

    /** Re-arm an op for dispatch: zero its retry budget and clear the stored error. */
    @Query("UPDATE pending_operation SET failureCount = 0, lastError = NULL WHERE clientOpId = :clientOpId")
    suspend fun resetFailureCount(clientOpId: String)

    /** Re-arm every op [SET_ASIDE] with the refused create [createOpId]. Each keeps its place in the queue. */
    @Query(
        "UPDATE pending_operation SET failureCount = 0, lastError = NULL " +
            "WHERE failureCount = $SET_ASIDE AND lastError = :createOpId",
    )
    suspend fun rearmSetAsideWith(createOpId: String)

    /** Delete every op [SET_ASIDE] with the refused create [createOpId]. */
    @Query("DELETE FROM pending_operation WHERE failureCount = $SET_ASIDE AND lastError = :createOpId")
    suspend fun deleteSetAsideWith(createOpId: String)

    /**
     * Every op for one (domain, entity, opType) slot — dispatchable or dead-lettered, attempted or not.
     * Backs [com.calypsan.listenup.client.data.sync.PendingOperationQueue.cancelUnsent].
     */
    @Query(
        """
        SELECT * FROM pending_operation
         WHERE domainName = :domainName
           AND entityId = :entityId
           AND opType = :opType
        """,
    )
    suspend fun opsInSlot(
        domainName: String,
        entityId: String,
        opType: String,
    ): List<PendingOperationV2Entity>

    /**
     * Every still-queued (within retry budget) op of [domainName], not only each entity's earliest. Dead letters
     * are excluded. See [nextDispatchable] for the [ownerUserId] scoping contract.
     */
    @Query(
        """
        SELECT * FROM pending_operation
         WHERE domainName = :domainName
           AND failureCount <= :maxAttempts
           AND (:ownerUserId IS NULL OR ownerUserId = :ownerUserId)
         ORDER BY enqueuedAt ASC, clientOpId ASC
        """,
    )
    suspend fun queuedOpsIn(
        domainName: String,
        ownerUserId: String?,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    ): List<PendingOperationV2Entity>

    /**
     * The payloads of every still-queued (within retry budget) [opType] op of [domainName] enqueued earlier than
     * [before]. Dead letters are excluded. See [nextDispatchable] for the [ownerUserId] scoping contract.
     */
    @Query(
        """
        SELECT payload FROM pending_operation
         WHERE domainName = :domainName
           AND opType = :opType
           AND enqueuedAt < :before
           AND failureCount <= :maxAttempts
           AND (:ownerUserId IS NULL OR ownerUserId = :ownerUserId)
        """,
    )
    suspend fun queuedPayloadsBefore(
        domainName: String,
        opType: String,
        before: Long,
        ownerUserId: String?,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    ): List<String>

    /**
     * Delete still-queued (within retry budget) ops for one (domain, entity, opType) slot.
     * Backs replace-on-enqueue coalescing; terminally-failed rows (failureCount > [maxAttempts])
     * are preserved — diagnostic state for the failed-operation surface, not superseded work. Ops [SET_ASIDE] do
     * go: a retry would send them, and bring back what the replacing op replaced.
     */
    @Query(
        """
        DELETE FROM pending_operation
         WHERE domainName = :domainName
           AND entityId = :entityId
           AND opType = :opType
           AND (failureCount <= :maxAttempts OR failureCount = $SET_ASIDE)
        """,
    )
    suspend fun deleteQueuedOps(
        domainName: String,
        entityId: String,
        opType: String,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    )

    /**
     * The payload of the newest still-queued (within retry budget) op in one (domain, entity, opType)
     * slot — what a coalescing enqueue into that slot is about to replace — or null when none is queued.
     */
    @Query(
        """
        SELECT payload FROM pending_operation
         WHERE domainName = :domainName
           AND entityId = :entityId
           AND opType = :opType
           AND failureCount <= :maxAttempts
         ORDER BY enqueuedAt DESC
         LIMIT 1
        """,
    )
    suspend fun latestQueuedPayload(
        domainName: String,
        entityId: String,
        opType: String,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    ): String?

    /** Records that ([PendingHealEntity.domainName], [PendingHealEntity.entityId]) owes a heal, replacing any earlier request. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun requestHeal(heal: PendingHealEntity)

    /** Every heal still owed, from any process that requested one. */
    @Query("SELECT * FROM pending_heal")
    suspend fun pendingHeals(): List<PendingHealEntity>

    /** Whether ([domainName], [entityId]) still owes a heal. */
    @Query("SELECT EXISTS(SELECT 1 FROM pending_heal WHERE domainName = :domainName AND entityId = :entityId)")
    suspend fun owesHeal(
        domainName: String,
        entityId: String,
    ): Boolean

    /**
     * Settles one heal: deletes its row only while it still holds [requestId], so a request made after the
     * settling heal read the row survives to run again.
     */
    @Query(
        "DELETE FROM pending_heal WHERE domainName = :domainName AND entityId = :entityId AND requestId = :requestId",
    )
    suspend fun settleHeal(
        domainName: String,
        entityId: String,
        requestId: String,
    )

    @Query("DELETE FROM pending_heal")
    suspend fun deleteAllHeals()

    @Query("DELETE FROM pending_operation WHERE ownerUserId != :keepUserId")
    suspend fun deleteAllExcept(keepUserId: String)

    @Query("DELETE FROM pending_operation")
    suspend fun deleteAll()

    /** The dead letters [gcDeadLetters] would delete by their own age, whoever owns them. */
    @Query(
        """
        SELECT * FROM pending_operation
         WHERE failureCount > :maxAttempts
           AND failureCount != $SET_ASIDE
           AND COALESCE(lastAttemptAt, enqueuedAt) < :cutoffMillis
        """,
    )
    suspend fun expiredDeadLetters(
        cutoffMillis: Long,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    ): List<PendingOperationV2Entity>

    /**
     * Deletes dead letters whose last activity predates [cutoffMillis]. `lastAttemptAt`
     * is the terminal op's final attempt; ops that never dispatched fall back to
     * [PendingOperationV2Entity.enqueuedAt].
     *
     * An op [SET_ASIDE] goes with the create it was set aside with, and never by its own age: it was never sent, so
     * that age is how long ago it was queued, which can be longer than the create has been a dead letter. One whose
     * create is no longer there goes too, since nothing can bring it back.
     */
    @Query(
        """
        DELETE FROM pending_operation
         WHERE CASE WHEN failureCount = $SET_ASIDE THEN lastError ELSE clientOpId END IN (
               SELECT clientOpId FROM pending_operation
                WHERE failureCount > :maxAttempts
                  AND failureCount != $SET_ASIDE
                  AND COALESCE(lastAttemptAt, enqueuedAt) < :cutoffMillis
         )
            OR (failureCount = $SET_ASIDE AND lastError NOT IN (SELECT clientOpId FROM pending_operation))
        """,
    )
    suspend fun gcDeadLetters(
        cutoffMillis: Long,
        maxAttempts: Int = MAX_RETRYABLE_ATTEMPTS,
    )
}
