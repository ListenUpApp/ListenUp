package com.calypsan.listenup.server.sync

import com.calypsan.listenup.api.sync.ReadingOrderPartMarkSyncPayload
import com.calypsan.listenup.api.sync.SyncDomains
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.Reading_order_part_marks
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext

/** A live mark, with the user who owns it: one person to tell when the part becomes another one. */
private data class OwnedMark(
    val id: String,
    val userId: String,
)

/**
 * SQLDelight syncable repository for what each user marked by hand on a part of a reading order (#1728) — user-scoped
 * like follows: the owning `user_id` is stamped on insert and every pull/digest filters to the caller. The row id is
 * the deterministic [markId], computable on both sides, so two devices write the same row and the last to arrive wins.
 */
class ReadingOrderPartMarkRepository(
    db: ListenUpDatabase,
    bus: ChangeBus,
    registry: SyncRegistry,
    clock: Clock = Clock.System,
) : SqlSyncableRepository<ReadingOrderPartMarkSyncPayload, String>(
        db = db,
        bus = bus,
        registry = registry,
        key = SyncDomains.READING_ORDER_PART_MARKS,
        clock = clock,
    ) {
    override val userScoped: Boolean = true

    override val ReadingOrderPartMarkSyncPayload.id: String get() = this.id

    override val substrate: SyncableSubstrateQueries =
        object : SyncableSubstrateQueries {
            override fun existsById(id: String): Boolean = db.readingOrderPartMarksQueries.existsById(id).executeAsOne()

            override fun softDeleteById(
                id: String,
                revision: Long,
                updatedAt: Long,
                deletedAt: Long,
                clientOpId: String?,
            ): Long =
                db.readingOrderPartMarksQueries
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
                db.readingOrderPartMarksQueries
                    .selectIdsAboveRevision(cursor, limit) { id, revision -> IdRev(id, revision) }
                    .executeAsList()

            override fun selectIdRevAtMost(cursor: Long): List<IdRev> =
                db.readingOrderPartMarksQueries
                    .selectIdRevAtMost(cursor) { id, revision -> IdRev(id, revision) }
                    .executeAsList()

            override fun selectIdsAboveRevisionForUser(
                userId: String,
                cursor: Long,
                limit: Long,
            ): List<IdRev> =
                db.readingOrderPartMarksQueries
                    .selectIdsAboveRevisionForUser(userId, cursor, limit) { id, revision -> IdRev(id, revision) }
                    .executeAsList()

            override fun selectIdRevAtMostForUser(
                userId: String,
                cursor: Long,
            ): List<IdRev> =
                db.readingOrderPartMarksQueries
                    .selectIdRevAtMostForUser(userId, cursor) { id, revision -> IdRev(id, revision) }
                    .executeAsList()
        }

    override fun readPayload(idStr: String): ReadingOrderPartMarkSyncPayload? =
        db.readingOrderPartMarksQueries
            .selectById(idStr)
            .executeAsOneOrNull()
            ?.toSyncPayload()

    override fun readPayloads(idStrs: List<String>): List<ReadingOrderPartMarkSyncPayload> {
        if (idStrs.isEmpty()) return []
        val byId =
            idStrs
                .chunked(SQLITE_IN_CHUNK)
                .flatMap { chunk -> db.readingOrderPartMarksQueries.selectByIds(chunk).executeAsList() }
                .associateBy { it.id }
        return idStrs.mapNotNull { byId[it]?.toSyncPayload() }
    }

    override fun writePayload(
        value: ReadingOrderPartMarkSyncPayload,
        rev: Long,
        now: Long,
        clientOpId: String?,
        userId: String?,
        existed: Boolean,
    ) {
        if (existed) {
            val _ =
                db.readingOrderPartMarksQueries.update(
                    finished_at = value.finishedAt,
                    counts_from = value.countsFrom,
                    revision = rev,
                    updated_at = now,
                    deleted_at = null,
                    client_op_id = clientOpId,
                    id = value.id,
                )
        } else {
            val _ =
                db.readingOrderPartMarksQueries.insert(
                    id = value.id,
                    user_id = requireNotNull(userId) { "ReadingOrderPartMarkRepository.writePayload requires a userId" },
                    entry_id = value.entryId,
                    finished_at = value.finishedAt,
                    counts_from = value.countsFrom,
                    created_at = now,
                    updated_at = now,
                    revision = rev,
                    deleted_at = null,
                    client_op_id = clientOpId,
                )
        }
    }

    /** The live mark with [id], or null. */
    suspend fun findLive(id: String): ReadingOrderPartMarkSyncPayload? =
        suspendTransaction(db) { readPayload(id)?.takeIf { it.deletedAt == null } }

    /**
     * Stores [finishedAt] and [countsFrom] as what [userId] says about the part [entryId], or returns false, writing
     * nothing, when the part or its order is gone. The check and the write share one transaction that holds the write
     * lock before it reads. Saying the same again writes nothing.
     *
     * A mark can arrive after a finish of the whole book that was made later, or at the same moment. [countsFrom], the
     * time the mark was made, is then not stored: [bookFinished] would have cleared it had it come first. The row is
     * written all the same, so that the device that sent it hears so.
     */
    internal suspend fun mark(
        entryId: String,
        userId: String,
        finishedAt: Long?,
        countsFrom: Long?,
    ): Boolean {
        val suppressed = isFirehoseSuppressed()
        val capture = currentCoroutineContext()[FrameCapture.Key]
        return suspendTransaction(db) {
            val revision = nextRevision()
            val part = db.readingOrderPartsQueries.selectById(entryId).executeAsOneOrNull()
            val isThere =
                part != null &&
                    part.deleted_at == null &&
                    db.readingOrdersQueries.isLive(part.reading_order_id).executeAsOne()
            val id = markId(userId, entryId)
            val stored = readPayload(id)?.takeIf { it.deletedAt == null }
            val finishMadeAt = if (isThere) finishRecordedAt(userId, part.book_id) else null
            val standing = countsFrom?.takeIf { finishMadeAt == null || it > finishMadeAt }
            val isNews = stored?.finishedAt != finishedAt || stored?.countsFrom != standing || standing != countsFrom
            if (isThere && isNews) {
                val mark =
                    ReadingOrderPartMarkSyncPayload(
                        id = id,
                        entryId = entryId,
                        finishedAt = finishedAt,
                        countsFrom = standing,
                        revision = revision,
                        updatedAt = 0,
                        createdAt = 0,
                    )
                val [_, event] =
                    upsertEventInOpenTransaction(
                        value = mark,
                        suppressed = suppressed,
                        userId = userId,
                        revision = revision,
                    )
                if (!suppressed) captureAfterCommit(capture, event)
            }
            isThere
        }
    }

    /** When [userId] finished [bookId], if it is finished and that is known. */
    private fun finishRecordedAt(
        userId: String,
        bookId: String,
    ): Long? =
        db.playbackPositionsQueries
            .finishRecordedAt(user_id = userId, book_id = bookId)
            .executeAsOneOrNull()
            ?.finish_recorded_at

    /**
     * Clears everyone's marks on the part [entryId] as part of [edit]: it was given other chapters, so what they said
     * was about another story. Each owner alone is told.
     */
    internal fun clearFor(
        entryId: String,
        edit: EntryEdit,
    ) {
        val marks =
            db.readingOrderPartMarksQueries
                .selectLiveForEntry(entryId) { id, userId -> OwnedMark(id, userId) }
                .executeAsList()
        with(edit.transaction) {
            for (mark in marks) {
                val _ = softDeleteInOpenTransaction(mark.id, edit.isSuppressed, userId = mark.userId)
            }
        }
    }

    /**
     * Lets all of [userId]'s listening count again for every part of [bookId], as part of [edit]: they finished the
     * whole book at [finishMadeAt]. Otherwise a finish dated before their mark would leave
     * the part unfinished inside a finished book. What they said after that moment stands, however late the finish
     * arrives, and so does any part they marked as finished.
     */
    internal fun bookFinished(
        userId: String,
        bookId: String,
        finishMadeAt: Long,
        edit: EntryEdit,
    ) {
        val marks =
            db.readingOrderPartMarksQueries
                .selectCountingForBook(user_id = userId, up_to = finishMadeAt, book_id = bookId)
                .executeAsList()
        with(edit.transaction) {
            for (mark in marks) {
                val [_, event] =
                    upsertEventInOpenTransaction(
                        value = mark.toSyncPayload().copy(countsFrom = null),
                        suppressed = edit.isSuppressed,
                        userId = userId,
                    )
                if (!edit.isSuppressed) captureAfterCommit(edit.capture, event)
            }
        }
    }

    /** "<userId>:<entryId>" — the deterministic mark id both sides compute. */
    fun markId(
        userId: String,
        entryId: String,
    ): String = "$userId:$entryId"

    private fun Reading_order_part_marks.toSyncPayload(): ReadingOrderPartMarkSyncPayload =
        ReadingOrderPartMarkSyncPayload(
            id = id,
            entryId = entry_id,
            finishedAt = finished_at,
            countsFrom = counts_from,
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
