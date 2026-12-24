package com.calypsan.listenup.server.sync

import app.cash.sqldelight.db.SqlDriver
import com.calypsan.listenup.api.sync.ReadingOrderBookSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.Reading_order_books
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import kotlin.time.Clock

/**
 * SQLDelight syncable repository for the whole books in reading orders (#962): each row is keyed by its own opaque
 * entry id, the wire id the client minted. Per-row access-gated on `book_id` through the injected [driver], with
 * tombstones minimized so a member never learns which order held a book they can't see.
 *
 * Parts of books live in [ReadingOrderPartRepository]. Everything that changes an order's entries goes through
 * [ReadingOrderEntries], which keeps the two in one sequence.
 */
class ReadingOrderBookRepository(
    db: ListenUpDatabase,
    bus: ChangeBus,
    registry: SyncRegistry,
    /** Required for the access-filtered read path: rows are visible iff their book is. */
    override val driver: SqlDriver,
    clock: Clock = Clock.System,
) : SqlSyncableRepository<ReadingOrderBookSyncPayload, ReadingOrderEntryId>(
        db = db,
        bus = bus,
        registry = registry,
        key = SyncDomains.READING_ORDER_BOOKS,
        clock = clock,
    ) {
    override val ReadingOrderBookSyncPayload.id: ReadingOrderEntryId get() = ReadingOrderEntryId(this.id)

    override fun idAsString(id: ReadingOrderEntryId): String = id.value

    override val substrate: SyncableSubstrateQueries =
        object : SyncableSubstrateQueries {
            override fun existsById(id: String): Boolean = db.readingOrderBooksQueries.existsById(id).executeAsOne()

            override fun softDeleteById(
                id: String,
                revision: Long,
                updatedAt: Long,
                deletedAt: Long,
                clientOpId: String?,
            ): Long =
                db.readingOrderBooksQueries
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
                db.readingOrderBooksQueries
                    .selectIdsAboveRevision(cursor, limit) { id, revision -> IdRev(id, revision) }
                    .executeAsList()

            override fun selectIdRevAtMost(cursor: Long): List<IdRev> =
                db.readingOrderBooksQueries
                    .selectIdRevAtMost(cursor) { id, revision -> IdRev(id, revision) }
                    .executeAsList()
        }

    override fun readPayload(idStr: String): ReadingOrderBookSyncPayload? =
        db.readingOrderBooksQueries
            .selectById(idStr)
            .executeAsOneOrNull()
            ?.toPayload()

    override fun readPayloads(idStrs: List<String>): List<ReadingOrderBookSyncPayload> {
        if (idStrs.isEmpty()) return []
        val byId =
            idStrs
                .chunked(SQLITE_IN_CHUNK)
                .flatMap { chunk -> db.readingOrderBooksQueries.selectByIds(chunk).executeAsList() }
                .associateBy { it.id }
        return idStrs.mapNotNull { byId[it]?.toPayload() }
    }

    /** Tombstones cross the wire ungated, so the pair is blanked (SERVER-SYNC-04). */
    override fun minimizeTombstone(payload: ReadingOrderBookSyncPayload): ReadingOrderBookSyncPayload =
        payload.copy(readingOrderId = "", bookId = "")

    override fun writePayload(
        value: ReadingOrderBookSyncPayload,
        rev: Long,
        now: Long,
        clientOpId: String?,
        userId: String?,
        existed: Boolean,
    ) {
        if (existed) {
            val _ =
                db.readingOrderBooksQueries.update(
                    position = value.position.toLong(),
                    revision = rev,
                    updated_at = now,
                    deleted_at = null,
                    client_op_id = clientOpId,
                    id = value.id,
                )
        } else {
            val _ =
                db.readingOrderBooksQueries.insert(
                    id = value.id,
                    reading_order_id = value.readingOrderId,
                    book_id = value.bookId,
                    position = value.position.toLong(),
                    created_at = now,
                    updated_at = now,
                    revision = rev,
                    deleted_at = null,
                    client_op_id = clientOpId,
                )
        }
    }

    /** Live members of [orderId], first to last. */
    suspend fun liveMembers(orderId: String): List<ReadingOrderBookSyncPayload> =
        suspendTransaction(db) {
            db.readingOrderBooksQueries
                .selectLiveForOrder(orderId)
                .executeAsList()
                .map { it.toPayload() }
        }

    /** The entry [id] in any state, removed included, or null when there is none. */
    suspend fun findAny(id: ReadingOrderEntryId): ReadingOrderBookSyncPayload? =
        suspendTransaction(db) { readPayload(id.value) }

    /**
     * Takes a revision in the caller's open transaction only to hold the write lock from here on, so that what it
     * reads next is still true when it writes. [ReadingOrderEntries] begins every edit with it.
     */
    internal fun lockForWriting() {
        val _ = nextRevision()
    }

    /** Writes [entry] as part of [edit]. */
    internal fun store(
        entry: ReadingOrderBookSyncPayload,
        edit: EntryEdit,
    ) {
        with(edit.transaction) {
            val [_, event] = upsertEventInOpenTransaction(entry, edit.isSuppressed)
            if (!edit.isSuppressed) captureAfterCommit(edit.capture, event)
        }
    }

    /** Moves the live entry [id] to [position] as part of [edit]. */
    internal fun move(
        id: String,
        position: Int,
        edit: EntryEdit,
    ) {
        readPayload(id)?.let { store(it.copy(position = position), edit) }
    }

    /** Removes the entry [id] as part of [edit]. */
    internal fun remove(
        id: String,
        edit: EntryEdit,
    ) {
        with(edit.transaction) {
            val event = softDeleteInOpenTransaction(ReadingOrderEntryId(id), edit.isSuppressed)
            if (event != null && !edit.isSuppressed) captureAfterCommit(edit.capture, event)
        }
    }

    private fun Reading_order_books.toPayload(): ReadingOrderBookSyncPayload =
        ReadingOrderBookSyncPayload(
            id = id,
            readingOrderId = reading_order_id,
            bookId = book_id,
            // `position` is INTEGER in SQLite → Long in SQLDelight; the wire field is Int.
            position = position.toInt(),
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
