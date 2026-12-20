package com.calypsan.listenup.server.sync

import app.cash.sqldelight.TransactionWithReturn
import com.calypsan.listenup.api.sync.ReadingOrderSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.core.ReadingOrderId
import com.calypsan.listenup.domain.readingorder.ReadingOrderName
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.Reading_orders
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext

/** What [ReadingOrderRepository.create] did. */
internal sealed interface OrderCreate {
    /** The order is new. */
    data object Created : OrderCreate

    /** The id already belongs to [existing], live or deleted, whoever made it; nothing changed. */
    data class IdTaken(
        val existing: ReadingOrderSyncPayload,
    ) : OrderCreate

    /** Another live order on the series has the name; nothing changed. */
    data object NameTaken : OrderCreate
}

/**
 * SQLDelight syncable repository for reading orders (#962) — a GLOBAL, ungated domain like series:
 * every authenticated user receives every row. The owner column is `created_by`, not `user_id`, because
 * orders are library-wide rather than user-scoped.
 *
 * Each write stores the [ReadingOrderName.normalize]d name beside the display name, so the per-series
 * uniqueness index and [liveIdForName] agree with the client's own "already exists" check. The maker
 * ([ReadingOrderSyncPayload.createdBy]) is written on insert and never rewritten.
 */
class ReadingOrderRepository(
    db: ListenUpDatabase,
    bus: ChangeBus,
    registry: SyncRegistry,
    clock: Clock = Clock.System,
) : SqlSyncableRepository<ReadingOrderSyncPayload, ReadingOrderId>(
        db = db,
        bus = bus,
        registry = registry,
        key = SyncDomains.READING_ORDERS,
        clock = clock,
    ) {
    override fun idAsString(id: ReadingOrderId): String = id.value

    override val ReadingOrderSyncPayload.id: ReadingOrderId get() = ReadingOrderId(this.id)

    override val substrate: SyncableSubstrateQueries =
        object : SyncableSubstrateQueries {
            override fun existsById(id: String): Boolean = db.readingOrdersQueries.existsById(id).executeAsOne()

            override fun softDeleteById(
                id: String,
                revision: Long,
                updatedAt: Long,
                deletedAt: Long,
                clientOpId: String?,
            ): Long =
                db.readingOrdersQueries
                    .softDeleteById(
                        revision = revision,
                        updated_at = updatedAt,
                        deleted_at = deletedAt,
                        client_op_id = clientOpId,
                        id = id,
                    ).value

            override fun selectIdsAboveRevision(
                cursor: Long,
                limit: Long,
            ): List<IdRev> =
                db.readingOrdersQueries
                    .selectIdsAboveRevision(cursor, limit) { id, revision -> IdRev(id, revision) }
                    .executeAsList()

            override fun selectIdRevAtMost(cursor: Long): List<IdRev> =
                db.readingOrdersQueries
                    .selectIdRevAtMost(cursor) { id, revision -> IdRev(id, revision) }
                    .executeAsList()
        }

    // Tombstone-inclusive read by id — pullSince/readPayloads must hydrate soft-deleted rows.
    override fun readPayload(idStr: String): ReadingOrderSyncPayload? =
        db.readingOrdersQueries
            .selectById(idStr)
            .executeAsOneOrNull()
            ?.toSyncPayload()

    override fun readPayloads(idStrs: List<String>): List<ReadingOrderSyncPayload> {
        if (idStrs.isEmpty()) return []
        val byId =
            idStrs
                .chunked(SQLITE_IN_CHUNK)
                .flatMap { chunk -> db.readingOrdersQueries.selectByIds(chunk).executeAsList() }
                .associateBy { it.id }
        return idStrs.mapNotNull { byId[it]?.toSyncPayload() }
    }

    override fun writePayload(
        value: ReadingOrderSyncPayload,
        rev: Long,
        now: Long,
        clientOpId: String?,
        userId: String?,
        existed: Boolean,
    ) {
        if (existed) {
            val _ =
                db.readingOrdersQueries.update(
                    series_id = value.seriesId,
                    name = value.name,
                    normalized_name = ReadingOrderName.normalize(value.name),
                    revision = rev,
                    updated_at = now,
                    deleted_at = null,
                    client_op_id = clientOpId,
                    id = value.id,
                )
        } else {
            val _ =
                db.readingOrdersQueries.insert(
                    id = value.id,
                    series_id = value.seriesId,
                    name = value.name,
                    normalized_name = ReadingOrderName.normalize(value.name),
                    created_by = value.createdBy,
                    created_at = now,
                    updated_at = now,
                    revision = rev,
                    deleted_at = null,
                    client_op_id = clientOpId,
                )
        }
    }

    /** The live order with [id], or null when absent or tombstoned. */
    suspend fun findLive(id: String): ReadingOrderSyncPayload? =
        suspendTransaction(db) { readPayload(id)?.takeIf { it.deletedAt == null } }

    /** The order with [id] in any state (tombstones included), or null — the idempotent-create check. */
    suspend fun findAny(id: String): ReadingOrderSyncPayload? = suspendTransaction(db) { readPayload(id) }

    /** The id of the live order on [seriesId] whose name normalizes like [name], or null. */
    suspend fun liveIdForName(
        seriesId: String,
        name: String,
    ): String? =
        suspendTransaction(db) {
            db.readingOrdersQueries
                .selectLiveIdByName(series_id = seriesId, normalized_name = ReadingOrderName.normalize(name))
                .executeAsOneOrNull()
        }

    /**
     * Stores [order], unless its id has ever been used or its series has a live order by that name. The checks and
     * the write share one transaction that takes its revision first, so it holds the write lock before it reads,
     * and a create that lands meanwhile is found rather than overwritten. The id is judged before the name, so
     * [OrderCreate.NameTaken] also says that no earlier attempt at this create was stored.
     */
    internal suspend fun create(order: ReadingOrderSyncPayload): OrderCreate {
        val suppressed = currentCoroutineContext()[FirehoseSuppressed.Key] != null
        val capture = currentCoroutineContext()[FrameCapture.Key]
        return suspendTransaction(db) {
            val revision = nextRevision()
            val existing = readPayload(order.id)
            val isNameTaken =
                db.readingOrdersQueries
                    .selectLiveIdByName(
                        series_id = order.seriesId,
                        normalized_name = ReadingOrderName.normalize(order.name),
                    ).executeAsOneOrNull() != null
            when {
                existing != null -> {
                    OrderCreate.IdTaken(existing)
                }

                isNameTaken -> {
                    OrderCreate.NameTaken
                }

                else -> {
                    val [_, event] = upsertEventInOpenTransaction(order, suppressed, revision = revision)
                    if (!suppressed) captureAfterCommit(capture, event)
                    OrderCreate.Created
                }
            }
        }
    }

    /** Tombstones order [id] inside the caller's open transaction; a no-op when no such order exists. */
    internal fun TransactionWithReturn<*>.tombstoneOrder(
        id: ReadingOrderId,
        suppressed: Boolean,
    ) {
        val _ = softDeleteInOpenTransaction(id, suppressed)
    }

    /**
     * Records that order [id] changed although none of its own columns did, inside the caller's open transaction: a
     * new revision and `updated_at`, and one event. A no-op when the order isn't live. It is read here rather than
     * passed in, so a rename that landed since the caller looked isn't undone.
     */
    internal fun TransactionWithReturn<*>.touchOrder(
        id: ReadingOrderId,
        suppressed: Boolean,
        capture: FrameCapture?,
    ) {
        val order = readPayload(id.value)?.takeIf { it.deletedAt == null } ?: return
        val [_, event] = upsertEventInOpenTransaction(order, suppressed)
        if (!suppressed) captureAfterCommit(capture, event)
    }

    private fun Reading_orders.toSyncPayload(): ReadingOrderSyncPayload =
        ReadingOrderSyncPayload(
            id = id,
            seriesId = series_id,
            name = name,
            createdBy = created_by,
            revision = revision,
            updatedAt = updated_at,
            createdAt = created_at,
            deletedAt = deleted_at,
        )

    private companion object {
        /** Chunk size for `IN (…)` reads, under SQLite's default 999-variable cap. */
        const val SQLITE_IN_CHUNK = 900
    }
}
