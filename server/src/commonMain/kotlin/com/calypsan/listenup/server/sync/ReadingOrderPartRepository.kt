package com.calypsan.listenup.server.sync

import app.cash.sqldelight.db.SqlDriver
import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.api.sync.ReadingOrderPartSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.Reading_order_parts
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import com.calypsan.listenup.server.services.PartEnds
import com.calypsan.listenup.server.services.PartMatching
import com.calypsan.listenup.server.services.StoredChapter
import com.calypsan.listenup.server.services.toDbLong
import kotlin.time.Clock

/**
 * SQLDelight syncable repository for the parts of books in reading orders (#1728), beside [ReadingOrderBookRepository]
 * and shaped like it: keyed by an opaque entry id, access-gated per row on `book_id`, tombstones minimized.
 *
 * It is a domain of its own so that an app that doesn't know parts never receives one. [ReadingOrderEntries] keeps the
 * two kinds of entries in one sequence.
 */
class ReadingOrderPartRepository(
    db: ListenUpDatabase,
    bus: ChangeBus,
    registry: SyncRegistry,
    /** Required for the access-filtered read path: rows are visible iff their book is. */
    override val driver: SqlDriver,
    clock: Clock = Clock.System,
) : SqlSyncableRepository<ReadingOrderPartSyncPayload, ReadingOrderEntryId>(
        db = db,
        bus = bus,
        registry = registry,
        key = SyncDomains.READING_ORDER_PARTS,
        clock = clock,
    ) {
    override val ReadingOrderPartSyncPayload.id: ReadingOrderEntryId get() = ReadingOrderEntryId(this.id)

    override fun idAsString(id: ReadingOrderEntryId): String = id.value

    override val substrate: SyncableSubstrateQueries =
        object : SyncableSubstrateQueries {
            override fun existsById(id: String): Boolean = db.readingOrderPartsQueries.existsById(id).executeAsOne()

            override fun softDeleteById(
                id: String,
                revision: Long,
                updatedAt: Long,
                deletedAt: Long,
                clientOpId: String?,
            ): Long =
                db.readingOrderPartsQueries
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
                db.readingOrderPartsQueries
                    .selectIdsAboveRevision(cursor, limit) { id, revision -> IdRev(id, revision) }
                    .executeAsList()

            override fun selectIdRevAtMost(cursor: Long): List<IdRev> =
                db.readingOrderPartsQueries
                    .selectIdRevAtMost(cursor) { id, revision -> IdRev(id, revision) }
                    .executeAsList()
        }

    override fun readPayload(idStr: String): ReadingOrderPartSyncPayload? =
        db.readingOrderPartsQueries
            .selectById(idStr)
            .executeAsOneOrNull()
            ?.toPayload()

    override fun readPayloads(idStrs: List<String>): List<ReadingOrderPartSyncPayload> {
        if (idStrs.isEmpty()) return []
        val byId =
            idStrs
                .chunked(SQLITE_IN_CHUNK)
                .flatMap { chunk -> db.readingOrderPartsQueries.selectByIds(chunk).executeAsList() }
                .associateBy { it.id }
        return idStrs.mapNotNull { byId[it]?.toPayload() }
    }

    /** Tombstones cross the wire ungated, and chapter names tell the book as well as its id does: all of it goes. */
    override fun minimizeTombstone(payload: ReadingOrderPartSyncPayload): ReadingOrderPartSyncPayload =
        payload.copy(
            readingOrderId = "",
            bookId = "",
            name = "",
            first = NO_CHAPTER,
            last = NO_CHAPTER,
            endMs = 0,
            chaptersLost = false,
        )

    override fun writePayload(
        value: ReadingOrderPartSyncPayload,
        rev: Long,
        now: Long,
        clientOpId: String?,
        userId: String?,
        existed: Boolean,
    ) {
        if (existed) {
            val _ =
                db.readingOrderPartsQueries.update(
                    position = value.position.toLong(),
                    name = value.name,
                    first_number = value.first.number.toLong(),
                    first_title = value.first.title,
                    first_start_ms = value.first.startMs,
                    last_number = value.last.number.toLong(),
                    last_title = value.last.title,
                    last_start_ms = value.last.startMs,
                    end_ms = value.endMs,
                    chapters_lost = value.chaptersLost.toDbLong(),
                    revision = rev,
                    updated_at = now,
                    deleted_at = null,
                    client_op_id = clientOpId,
                    id = value.id,
                )
        } else {
            val _ =
                db.readingOrderPartsQueries.insert(
                    id = value.id,
                    reading_order_id = value.readingOrderId,
                    book_id = value.bookId,
                    position = value.position.toLong(),
                    name = value.name,
                    first_number = value.first.number.toLong(),
                    first_title = value.first.title,
                    first_start_ms = value.first.startMs,
                    last_number = value.last.number.toLong(),
                    last_title = value.last.title,
                    last_start_ms = value.last.startMs,
                    end_ms = value.endMs,
                    chapters_lost = value.chaptersLost.toDbLong(),
                    created_at = now,
                    updated_at = now,
                    revision = rev,
                    deleted_at = null,
                    client_op_id = clientOpId,
                )
        }
    }

    /** Live parts of [orderId], first to last. */
    suspend fun liveParts(orderId: String): List<ReadingOrderPartSyncPayload> =
        suspendTransaction(db) {
            db.readingOrderPartsQueries
                .selectLiveForOrder(orderId)
                .executeAsList()
                .map { it.toPayload() }
        }

    /** The part [id] in any state, removed included, or null when there is none. */
    suspend fun findAny(id: ReadingOrderEntryId): ReadingOrderPartSyncPayload? =
        suspendTransaction(db) { readPayload(id.value) }

    /** [findAny] for a caller that already has a transaction open. */
    internal fun find(id: String): ReadingOrderPartSyncPayload? = readPayload(id)

    /** Writes [part] as part of [edit]. */
    internal fun store(
        part: ReadingOrderPartSyncPayload,
        edit: EntryEdit,
    ) {
        with(edit.transaction) {
            val [_, event] = upsertEventInOpenTransaction(part, edit.isSuppressed)
            if (!edit.isSuppressed) captureAfterCommit(edit.capture, event)
        }
    }

    /** Moves the live part [id] to [position] as part of [edit]. */
    internal fun move(
        id: String,
        position: Int,
        edit: EntryEdit,
    ) {
        readPayload(id)?.let { store(it.copy(position = position), edit) }
    }

    /** Removes the part [id] as part of [edit]. */
    internal fun remove(
        id: String,
        edit: EntryEdit,
    ) {
        with(edit.transaction) {
            val event = softDeleteInOpenTransaction(ReadingOrderEntryId(id), edit.isSuppressed)
            if (event != null && !edit.isSuppressed) captureAfterCommit(edit.capture, event)
        }
    }

    /**
     * Finds the live parts of [bookId] again among the chapters it has now, inside the transaction that replaced them,
     * and writes the ones that changed. A part whose chapters can't be found keeps its old ones, flagged. None of this
     * is an edit of the order, so the order itself doesn't change. [isSuppressed] when the book write tells no device.
     */
    internal fun matchAgain(
        bookId: String,
        isSuppressed: Boolean,
    ) {
        val parts =
            db.readingOrderPartsQueries
                .selectLiveForBook(bookId)
                .executeAsList()
                .map { it.toPayload() }
        if (parts.isEmpty()) return
        val chapters = db.chaptersOf(bookId)
        val changed = parts.mapNotNull { part -> part.matchedAgain(chapters).takeIf { it != part } }
        if (changed.isEmpty()) return
        db.transactionWithResult {
            changed.forEach { val _ = upsertInOpenTransaction(it, suppressed = isSuppressed) }
        }
    }

    private fun Reading_order_parts.toPayload(): ReadingOrderPartSyncPayload =
        ReadingOrderPartSyncPayload(
            id = id,
            readingOrderId = reading_order_id,
            bookId = book_id,
            // `position` is INTEGER in SQLite → Long in SQLDelight; the wire field is Int.
            position = position.toInt(),
            name = name,
            first = ReadingOrderPartChapter(first_number.toInt(), first_title, first_start_ms),
            last = ReadingOrderPartChapter(last_number.toInt(), last_title, last_start_ms),
            endMs = end_ms,
            chaptersLost = chapters_lost != 0L,
            revision = revision,
            updatedAt = updated_at,
            createdAt = created_at,
            deletedAt = deleted_at,
        )

    private companion object {
        /** Chunk size for `IN (…)` reads, under SQLite's default 999-variable cap. */
        const val SQLITE_IN_CHUNK = 900

        /** What a tombstone says about its chapters. */
        val NO_CHAPTER = ReadingOrderPartChapter(number = 0, title = "", startMs = 0)
    }
}

/** The chapters [bookId] has now, read in the open transaction, so that nothing can replace them meanwhile. */
internal fun ListenUpDatabase.chaptersOf(bookId: String): PartMatching =
    PartMatching.of(
        chapters =
            bookChaptersQueries
                .selectByBookIds([bookId])
                .executeAsList()
                .map { StoredChapter(it.title, it.start_time, it.duration) },
        bookDurationMs = booksQueries.durationForBook(bookId).executeAsOneOrNull() ?: 0,
    )

/** This part from and to [ends], which the book has. */
internal fun ReadingOrderPartSyncPayload.at(ends: PartEnds): ReadingOrderPartSyncPayload =
    copy(first = ends.first, last = ends.last, endMs = ends.endMs, chaptersLost = false)

/** This part where [chapters] has it now, or where it was, with the flag, when it can't be found. */
internal fun ReadingOrderPartSyncPayload.matchedAgain(chapters: PartMatching): ReadingOrderPartSyncPayload =
    chapters.again(first, last)?.let(::at) ?: copy(chaptersLost = true)
