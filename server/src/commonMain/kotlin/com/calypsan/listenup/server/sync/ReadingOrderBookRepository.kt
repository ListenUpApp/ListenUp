package com.calypsan.listenup.server.sync

import app.cash.sqldelight.TransactionWithReturn
import app.cash.sqldelight.db.SqlDriver
import com.calypsan.listenup.api.sync.ReadingOrderBookSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.Reading_order_books
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext

/** What [ReadingOrderBookRepository.appendEntry] did. */
internal enum class EntryAppend {
    /** The entry is new and now sits at the end of the order. */
    APPENDED,

    /** The same entry already exists, live or removed: this add is a replay, and nothing changed. */
    REPLAYED,

    /** The entry id is already taken by an entry for another order or book; nothing changed. */
    ID_TAKEN,

    /** The book already has a live entry in the order under another id; nothing changed. */
    ALREADY_IN_ORDER,

    /** The order isn't there, or was deleted since the caller looked; nothing changed. */
    ORDER_GONE,
}

/**
 * What to write in the transaction that changed an order's entries, given its [FirehoseSuppressed] marker and
 * [FrameCapture]. It runs after the entries are written, and not at all when nothing changed.
 */
internal typealias AlongsideEntries = TransactionWithReturn<*>.(suppressed: Boolean, capture: FrameCapture?) -> Unit

/**
 * SQLDelight syncable repository for reading-order entries (#962): each row is keyed by its own opaque
 * entry id, the wire id the client minted, so one book may hold more than one entry in an order. Per-row
 * access-gated on `book_id` through the injected [driver], with tombstones minimized so a member never
 * learns which order held a book they can't see.
 *
 * Multi-row writes ([rewritePositions], [tombstoneAllForOrder]) run in ONE transaction, each row with
 * its own revision and after-commit event, and [appendEntry] checks and writes in one.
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
     * Appends [bookId] to [orderId] as the entry [entryId], at the end — unless that entry already exists,
     * live or removed (a replay: nothing changes, and a removed entry stays removed), its id is taken by an
     * entry for another order or book, or the book already has a live entry in the order (a second
     * whole-book entry is refused). Nor does it add to an order that isn't live. The checks and the
     * write share one transaction that takes its revision first, so it holds the write lock before it reads, and
     * two concurrent adds of one book can't both pass, nor an add and the order's delete.
     */
    internal suspend fun appendEntry(
        orderId: String,
        bookId: String,
        entryId: ReadingOrderEntryId,
        alongside: AlongsideEntries,
    ): EntryAppend {
        val suppressed = currentCoroutineContext()[FirehoseSuppressed.Key] != null
        val capture = currentCoroutineContext()[FrameCapture.Key]
        return suspendTransaction(db) {
            val revision = nextRevision()
            val queries = db.readingOrderBooksQueries
            val existing = queries.selectById(entryId.value).executeAsOneOrNull()
            when {
                !db.readingOrdersQueries.isLive(orderId).executeAsOne() -> {
                    EntryAppend.ORDER_GONE
                }

                existing != null -> {
                    if (existing.reading_order_id == orderId && existing.book_id == bookId) {
                        EntryAppend.REPLAYED
                    } else {
                        EntryAppend.ID_TAKEN
                    }
                }

                queries.existsLiveForOrderAndBook(orderId, bookId).executeAsOne() -> {
                    EntryAppend.ALREADY_IN_ORDER
                }

                else -> {
                    val entry =
                        ReadingOrderBookSyncPayload(
                            id = entryId.value,
                            readingOrderId = orderId,
                            bookId = bookId,
                            position = queries.nextPosition(orderId).executeAsOne().toInt(),
                            revision = revision,
                            updatedAt = 0,
                            createdAt = 0,
                            deletedAt = null,
                        )
                    val [_, event] = upsertEventInOpenTransaction(entry, suppressed, revision = revision)
                    if (!suppressed) captureAfterCommit(capture, event)
                    alongside(suppressed, capture)
                    EntryAppend.APPENDED
                }
            }
        }
    }

    /**
     * Removes the entry [entryId] from [orderId], when it is live there. Returns false, writing nothing, for
     * an entry that is unknown, already removed, or another order's. The check and the tombstone share one
     * transaction that takes its revision first, so concurrent removes tombstone the entry exactly once.
     */
    internal suspend fun removeEntry(
        orderId: String,
        entryId: ReadingOrderEntryId,
        alongside: AlongsideEntries,
    ): Boolean {
        val suppressed = currentCoroutineContext()[FirehoseSuppressed.Key] != null
        val capture = currentCoroutineContext()[FrameCapture.Key]
        return suspendTransaction(db) {
            val revision = nextRevision()
            val entry = db.readingOrderBooksQueries.selectById(entryId.value).executeAsOneOrNull()
            if (entry == null || entry.deleted_at != null || entry.reading_order_id != orderId) {
                false
            } else {
                val event = softDeleteInOpenTransaction(entryId, suppressed, revision = revision)
                if (event != null && !suppressed) captureAfterCommit(capture, event)
                if (event != null) alongside(suppressed, capture)
                event != null
            }
        }
    }

    /**
     * Rearranges [orderId]'s live entries into [arrangement] (a function of the current entry ids, first to
     * last, returning their new sequence), and rewrites — with a fresh revision and event
     * each — only the rows whose position changes. One transaction, so a concurrent add can't interleave.
     *
     * The same entries in the same order may still be renumbered over a gap. Nobody can see that, so it doesn't
     * count as a change and [alongside] doesn't run.
     */
    internal suspend fun rewritePositions(
        orderId: String,
        alongside: AlongsideEntries,
        arrangement: (List<String>) -> List<String>,
    ) {
        val suppressed = currentCoroutineContext()[FirehoseSuppressed.Key] != null
        val capture = currentCoroutineContext()[FrameCapture.Key]
        suspendTransaction(db) {
            val live =
                db.readingOrderBooksQueries
                    .selectLiveForOrder(orderId)
                    .executeAsList()
                    .map { it.toPayload() }
            val byId = live.associateBy { it.id }
            val current = live.map { it.id }
            val rearranged = arrangement(current)
            rearranged.forEachIndexed { position, entryId ->
                val member = byId[entryId] ?: return@forEachIndexed
                if (member.position == position) return@forEachIndexed
                val [_, event] = upsertEventInOpenTransaction(member.copy(position = position), suppressed)
                if (!suppressed) captureAfterCommit(capture, event)
            }
            if (rearranged != current) alongside(suppressed, capture)
        }
    }

    /**
     * Tombstones every live member of [orderId] inside the caller's open transaction — the membership half
     * of an order's delete, which must commit together with the order's own tombstone. Each row gets its
     * own revision and after-commit event.
     */
    internal fun TransactionWithReturn<*>.tombstoneAllForOrder(
        orderId: String,
        suppressed: Boolean,
    ) {
        val live = db.readingOrderBooksQueries.selectLiveForOrder(orderId).executeAsList()
        for (row in live) {
            val _ =
                softDeleteInOpenTransaction(ReadingOrderEntryId(row.id), suppressed)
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
