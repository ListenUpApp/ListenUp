package com.calypsan.listenup.client.data.local.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.Flow

/** A book this reader can open: a row of [ReadingOrderDao.observeReadableBooks]. */
internal data class ReadableBookRow(
    val bookId: BookId,
    val durationMs: Long,
)

/** Room DAO for the [ReadingOrderEntity] mirror (#962). */
@Dao
internal interface ReadingOrderDao {
    /** Insert or replace an order. */
    @Upsert
    suspend fun upsert(order: ReadingOrderEntity)

    /** Every live order in the library. By id, so an unchanged set reads back equal. */
    @Query("SELECT * FROM reading_orders WHERE deletedAt IS NULL ORDER BY id")
    fun observeLive(): Flow<List<ReadingOrderEntity>>

    /** The live orders made for [seriesId] — what a new name is checked against. */
    @Query("SELECT * FROM reading_orders WHERE seriesId = :seriesId AND deletedAt IS NULL")
    suspend fun liveForSeries(seriesId: String): List<ReadingOrderEntity>

    /** Apply a tombstone: set [ReadingOrderEntity.deletedAt] and advance its revision. */
    @Query(
        "UPDATE reading_orders SET deletedAt = :deletedAt, revision = :revision, updatedAt = :deletedAt WHERE id = :id",
    )
    suspend fun softDelete(
        id: String,
        deletedAt: Long,
        revision: Long,
    )

    /** The order with [id] in any state, or null. */
    @Query("SELECT * FROM reading_orders WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): ReadingOrderEntity?

    /**
     * Live rows with revision <= [max], for digest computation. An order the server has not acknowledged
     * (revision 0) is left out: its digest can't cover it.
     */
    @Query(
        "SELECT id AS id, revision FROM reading_orders WHERE deletedAt IS NULL AND revision > 0 AND revision <= :max",
    )
    suspend fun digestRows(max: Long): List<IdRevision>

    /** Removes the order [id] if the server never acknowledged it (revision 0). Returns how many rows went: 0 or 1. */
    @Query("DELETE FROM reading_orders WHERE id = :id AND revision = 0")
    suspend fun deleteUnacknowledged(id: String): Int

    /** The stored revision of [id], tombstones included; null when never seen. */
    @Query("SELECT revision FROM reading_orders WHERE id = :id LIMIT 1")
    suspend fun revisionOf(id: String): Long?

    /**
     * The books some order names, whole or in part, that are on this device and not held for review. A write to the
     * books table runs it again, whether or not one of these changed.
     */
    @Query(
        "SELECT id AS bookId, totalDuration AS durationMs FROM books WHERE deletedAt IS NULL " +
            "AND id IN (SELECT bookId FROM reading_order_books WHERE deletedAt IS NULL " +
            "UNION SELECT bookId FROM reading_order_parts WHERE deletedAt IS NULL) " +
            "AND id NOT IN ($HELD_BOOK_IDS_SQL)",
    )
    fun observeReadableBooks(): Flow<List<ReadableBookRow>>

    /** Those of [bookIds] in [seriesId] or a series anywhere below it. */
    @Query(
        "WITH RECURSIVE subtree(id) AS (SELECT :seriesId UNION " +
            "SELECT s.id FROM series s JOIN subtree t ON s.parentId = t.id WHERE s.deletedAt IS NULL) " +
            "SELECT DISTINCT bs.bookId FROM book_series bs JOIN subtree t ON t.id = bs.seriesId " +
            "WHERE bs.bookId IN (:bookIds)",
    )
    suspend fun booksOfSeries(
        seriesId: String,
        bookIds: List<String>,
    ): List<String>

    /** Delete every order (library reset). */
    @Query("DELETE FROM reading_orders")
    suspend fun deleteAll()
}

/** Room DAO for the [ReadingOrderBookEntity] mirror (#962). */
@Dao
internal interface ReadingOrderBookDao {
    /** Insert or replace an entry, keyed by its entry id. */
    @Upsert
    suspend fun upsert(member: ReadingOrderBookEntity)

    /** Every live entry of every order, each order's entries first to last. */
    @Query(
        "SELECT * FROM reading_order_books WHERE deletedAt IS NULL " +
            "ORDER BY readingOrderId, position, syncId",
    )
    fun observeLive(): Flow<List<ReadingOrderBookEntity>>

    /** Tombstone by wire id — tombstones arrive with the pair blanked. */
    @Query("UPDATE reading_order_books SET deletedAt = :deletedAt, revision = :revision WHERE syncId = :syncId")
    suspend fun tombstoneBySyncId(
        syncId: String,
        deletedAt: Long,
        revision: Long,
    )

    /** Live members of [readingOrderId], first to last. */
    @Query(
        "SELECT * FROM reading_order_books WHERE readingOrderId = :readingOrderId AND deletedAt IS NULL " +
            "ORDER BY position ASC, syncId ASC",
    )
    suspend fun liveForOrder(readingOrderId: String): List<ReadingOrderBookEntity>

    /**
     * The reader deletes [readingOrderId] on this device: its live entries go with it. They keep their revisions,
     * which only the server moves.
     */
    @Query(
        "UPDATE reading_order_books SET deletedAt = :now WHERE readingOrderId = :readingOrderId AND deletedAt IS NULL",
    )
    suspend fun tombstoneAllOfOrder(
        readingOrderId: String,
        now: Long,
    )

    /** The entry with wire id [syncId] in any state, or null. */
    @Query("SELECT * FROM reading_order_books WHERE syncId = :syncId")
    suspend fun findById(syncId: String): ReadingOrderBookEntity?

    /**
     * The books of [readingOrderId]'s entries — what a re-read of the whole order fetches by. Removed entries count:
     * after a delete the server refused, they are the ones to get back.
     */
    @Query("SELECT DISTINCT bookId FROM reading_order_books WHERE readingOrderId = :readingOrderId ORDER BY bookId")
    suspend fun bookIdsForOrder(readingOrderId: String): List<String>

    /** Wire ids of every live membership — the access gate's sweep set. */
    @Query("SELECT syncId FROM reading_order_books WHERE deletedAt IS NULL")
    suspend fun liveIds(): List<String>

    /** Wire ids of live entries the server has not acknowledged yet (revision 0): optimistic adds. */
    @Query("SELECT syncId FROM reading_order_books WHERE deletedAt IS NULL AND revision = 0")
    suspend fun unacknowledgedIds(): List<String>

    /** Puts the entry [syncId] at [position]. */
    @Query("UPDATE reading_order_books SET position = :position WHERE syncId = :syncId")
    suspend fun moveTo(
        syncId: String,
        position: Int,
    )

    /** The highest position [readingOrderId] has used, removed entries included; null when it never had one. */
    @Query("SELECT MAX(position) FROM reading_order_books WHERE readingOrderId = :readingOrderId")
    suspend fun maxPosition(readingOrderId: String): Int?

    /**
     * Wire ids of [readingOrderId]'s live entries whose book isn't on this device, so that no screen shows them: the
     * reader can't see the book, or it hasn't synced yet.
     */
    @Query(
        "SELECT syncId FROM reading_order_books WHERE readingOrderId = :readingOrderId AND deletedAt IS NULL " +
            "AND bookId NOT IN (SELECT id FROM books WHERE deletedAt IS NULL)",
    )
    suspend fun unseenInOrder(readingOrderId: String): List<String>

    /** Wire ids of live memberships of [bookIds] — the access gate's targeted candidates. */
    @Query("SELECT syncId FROM reading_order_books WHERE bookId IN (:bookIds) AND deletedAt IS NULL")
    suspend fun liveSyncIdsForBooks(bookIds: List<String>): List<String>

    /** Tombstones the live memberships whose wire id is in [ids] — the access gate's prune. */
    @Query("UPDATE reading_order_books SET deletedAt = :now WHERE deletedAt IS NULL AND syncId IN (:ids)")
    suspend fun tombstoneByIds(
        ids: List<String>,
        now: Long,
    )

    /**
     * Live rows with revision <= [max], by wire id, for digest computation.
     *
     * A revision-0 row is an optimistic add the server has not acknowledged; the server cannot
     * have it, so counting it would make the domain read as drifted until the add drains.
     */
    @Query(
        "SELECT syncId AS id, revision FROM reading_order_books WHERE deletedAt IS NULL AND revision > 0 " +
            "AND revision <= :max",
    )
    suspend fun digestRows(max: Long): List<IdRevision>

    /** Removes the optimistic entry [syncId] if the server never acknowledged its add (revision 0). */
    @Query("DELETE FROM reading_order_books WHERE syncId = :syncId AND revision = 0")
    suspend fun deleteUnacknowledged(syncId: String)

    /** Removes every entry of [readingOrderId] the server never acknowledged (revision 0). */
    @Query("DELETE FROM reading_order_books WHERE readingOrderId = :readingOrderId AND revision = 0")
    suspend fun deleteUnacknowledgedOfOrder(readingOrderId: String)

    /** The stored revision of the row with wire id [syncId]; null when never seen. */
    @Query("SELECT revision FROM reading_order_books WHERE syncId = :syncId LIMIT 1")
    suspend fun revisionOfSyncId(syncId: String): Long?

    /** Delete every membership (library reset). */
    @Query("DELETE FROM reading_order_books")
    suspend fun deleteAll()
}

/** Room DAO for the [ReadingOrderFollowEntity] mirror (#962). */
@Dao
internal interface ReadingOrderFollowDao {
    /** Insert or replace a choice. */
    @Upsert
    suspend fun upsert(follow: ReadingOrderFollowEntity)

    /** Every live choice. A cleared one is left out: that series inherits. */
    @Query("SELECT * FROM reading_order_follows WHERE deletedAt IS NULL")
    fun observeLive(): Flow<List<ReadingOrderFollowEntity>>

    /**
     * The reader clears a choice on this device. Unlike [softDelete], the server's tombstone, it leaves the
     * revision alone: the row has not been given a new one yet.
     */
    @Query("UPDATE reading_order_follows SET deletedAt = :now, updatedAt = :now WHERE id = :id")
    suspend fun clear(
        id: String,
        now: Long,
    )

    /** The live choices of [readingOrderId], one per series it was chosen on. */
    @Query("SELECT * FROM reading_order_follows WHERE readingOrderId = :readingOrderId AND deletedAt IS NULL")
    suspend fun liveForOrder(readingOrderId: String): List<ReadingOrderFollowEntity>

    /** Apply a tombstone — the series inherits again. */
    @Query(
        "UPDATE reading_order_follows SET deletedAt = :deletedAt, revision = :revision, updatedAt = :deletedAt " +
            "WHERE id = :id",
    )
    suspend fun softDelete(
        id: String,
        deletedAt: Long,
        revision: Long,
    )

    /** Note that the server's row for [id] has reached [revision], leaving the choice as it is. Never lowers it. */
    @Query("UPDATE reading_order_follows SET revision = :revision WHERE id = :id AND revision < :revision")
    suspend fun raiseRevision(
        id: String,
        revision: Long,
    )

    /** The choice with [id] in any state, or null. */
    @Query("SELECT * FROM reading_order_follows WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): ReadingOrderFollowEntity?

    /**
     * Live rows with revision <= [max], for digest computation. A choice the server has not acknowledged
     * (revision 0) is left out: its digest can't cover it.
     */
    @Query(
        "SELECT id AS id, revision FROM reading_order_follows WHERE deletedAt IS NULL AND revision > 0 " +
            "AND revision <= :max",
    )
    suspend fun digestRows(max: Long): List<IdRevision>

    /** Removes the choice [id] if the server never acknowledged it (revision 0). */
    @Query("DELETE FROM reading_order_follows WHERE id = :id AND revision = 0")
    suspend fun deleteUnacknowledged(id: String)

    /** Removes every choice of [readingOrderId] the server never acknowledged (revision 0). */
    @Query("DELETE FROM reading_order_follows WHERE readingOrderId = :readingOrderId AND revision = 0")
    suspend fun deleteUnacknowledgedOfOrder(readingOrderId: String)

    /** The stored revision of [id], tombstones included; null when never seen. */
    @Query("SELECT revision FROM reading_order_follows WHERE id = :id LIMIT 1")
    suspend fun revisionOf(id: String): Long?

    /** Delete every choice (library reset). */
    @Query("DELETE FROM reading_order_follows")
    suspend fun deleteAll()
}

/** Room DAO for the [ReadingOrderPartEntity] mirror (#1728). */
@Dao
internal interface ReadingOrderPartDao {
    /** Insert or replace a part, keyed by its entry id. */
    @Upsert
    suspend fun upsert(part: ReadingOrderPartEntity)

    /** Every live part of every order, each order's parts first to last. */
    @Query("SELECT * FROM reading_order_parts WHERE deletedAt IS NULL ORDER BY readingOrderId, position, id")
    fun observeLive(): Flow<List<ReadingOrderPartEntity>>

    /** Tombstone by entry id, keeping what the part was, so that an undo can show it again at once. */
    @Query("UPDATE reading_order_parts SET deletedAt = :deletedAt, revision = :revision WHERE id = :id")
    suspend fun softDelete(
        id: String,
        deletedAt: Long,
        revision: Long,
    )

    /** Live parts of [readingOrderId], first to last. */
    @Query(
        "SELECT * FROM reading_order_parts WHERE readingOrderId = :readingOrderId AND deletedAt IS NULL " +
            "ORDER BY position, id",
    )
    suspend fun liveForOrder(readingOrderId: String): List<ReadingOrderPartEntity>

    /**
     * The reader deletes [readingOrderId] on this device: its live parts go with it. They keep their revisions, which
     * only the server moves.
     */
    @Query(
        "UPDATE reading_order_parts SET deletedAt = :now WHERE readingOrderId = :readingOrderId AND deletedAt IS NULL",
    )
    suspend fun tombstoneAllOfOrder(
        readingOrderId: String,
        now: Long,
    )

    /** Note that the server's row for [id] has reached [revision], leaving the part as it is. Never lowers it. */
    @Query("UPDATE reading_order_parts SET revision = :revision WHERE id = :id AND revision < :revision")
    suspend fun raiseRevision(
        id: String,
        revision: Long,
    )

    /** Removes the marks on the parts of [readingOrderId] that the server never acknowledged (revision 0). */
    @Query(
        "DELETE FROM reading_order_part_marks WHERE revision = 0 " +
            "AND entryId IN (SELECT id FROM reading_order_parts WHERE readingOrderId = :readingOrderId)",
    )
    suspend fun forgetUnsentMarksOf(readingOrderId: String)

    /** The part [id] in any state, or null. */
    @Query("SELECT * FROM reading_order_parts WHERE id = :id")
    suspend fun findById(id: String): ReadingOrderPartEntity?

    /** Every part of [readingOrderId] this device has ever had, removed ones included. */
    @Query("SELECT * FROM reading_order_parts WHERE readingOrderId = :readingOrderId ORDER BY id")
    suspend fun everyPartOf(readingOrderId: String): List<ReadingOrderPartEntity>

    /** Entry ids of every live part — the access gate's sweep set. */
    @Query("SELECT id FROM reading_order_parts WHERE deletedAt IS NULL")
    suspend fun liveIds(): List<String>

    /** Entry ids of live parts the server has not acknowledged yet (revision 0): optimistic adds. */
    @Query("SELECT id FROM reading_order_parts WHERE deletedAt IS NULL AND revision = 0")
    suspend fun unacknowledgedIds(): List<String>

    /** Puts the part [id] at [position]. */
    @Query("UPDATE reading_order_parts SET position = :position WHERE id = :id")
    suspend fun moveTo(
        id: String,
        position: Int,
    )

    /** The highest position a part of [readingOrderId] has used, removed ones included; null when it never had one. */
    @Query("SELECT MAX(position) FROM reading_order_parts WHERE readingOrderId = :readingOrderId")
    suspend fun maxPosition(readingOrderId: String): Int?

    /** Entry ids of [readingOrderId]'s live parts whose book isn't on this device, so that no screen shows them. */
    @Query(
        "SELECT id FROM reading_order_parts WHERE readingOrderId = :readingOrderId AND deletedAt IS NULL " +
            "AND bookId NOT IN (SELECT id FROM books WHERE deletedAt IS NULL)",
    )
    suspend fun unseenInOrder(readingOrderId: String): List<String>

    /** Entry ids of the live parts of [bookIds] — the access gate's targeted candidates. */
    @Query("SELECT id FROM reading_order_parts WHERE bookId IN (:bookIds) AND deletedAt IS NULL")
    suspend fun liveIdsForBooks(bookIds: List<String>): List<String>

    /** Tombstones the live parts whose entry id is in [ids] — the access gate's prune. */
    @Query("UPDATE reading_order_parts SET deletedAt = :now WHERE deletedAt IS NULL AND id IN (:ids)")
    suspend fun tombstoneByIds(
        ids: List<String>,
        now: Long,
    )

    /** Live rows with revision <= [max], for digest computation; an unacknowledged part (revision 0) is left out. */
    @Query(
        "SELECT id AS id, revision FROM reading_order_parts WHERE deletedAt IS NULL AND revision > 0 " +
            "AND revision <= :max",
    )
    suspend fun digestRows(max: Long): List<IdRevision>

    /** Removes the optimistic part [id] if the server never acknowledged its add (revision 0). */
    @Query("DELETE FROM reading_order_parts WHERE id = :id AND revision = 0")
    suspend fun deleteUnacknowledged(id: String)

    /** Removes every part of [readingOrderId] the server never acknowledged (revision 0). */
    @Query("DELETE FROM reading_order_parts WHERE readingOrderId = :readingOrderId AND revision = 0")
    suspend fun deleteUnacknowledgedOfOrder(readingOrderId: String)

    /** The stored revision of [id], tombstones included; null when never seen. */
    @Query("SELECT revision FROM reading_order_parts WHERE id = :id")
    suspend fun revisionOf(id: String): Long?

    /** Delete every part (library reset). */
    @Query("DELETE FROM reading_order_parts")
    suspend fun deleteAll()
}

/** Room DAO for the [ReadingOrderPartMarkEntity] mirror (#1728). */
@Dao
internal interface ReadingOrderPartMarkDao {
    /** Insert or replace a mark. */
    @Upsert
    suspend fun upsert(mark: ReadingOrderPartMarkEntity)

    /** Every live mark, those on removed parts included. */
    @Query("SELECT * FROM reading_order_part_marks WHERE deletedAt IS NULL ORDER BY id")
    fun observeLive(): Flow<List<ReadingOrderPartMarkEntity>>

    /** The mark [id] in any state, or null. */
    @Query("SELECT * FROM reading_order_part_marks WHERE id = :id")
    suspend fun findById(id: String): ReadingOrderPartMarkEntity?

    /** What the signed-in user says about the part [entryId], or null. */
    @Query("SELECT * FROM reading_order_part_marks WHERE entryId = :entryId AND deletedAt IS NULL LIMIT 1")
    suspend fun liveForEntry(entryId: String): ReadingOrderPartMarkEntity?

    /**
     * Lets all listening count again for the parts of [bookId]: the whole book was finished at [finishMadeAt]. A mark
     * made after that moment stands, as on the server. The rows keep their revisions, which only the server moves.
     */
    @Query(
        "UPDATE reading_order_part_marks SET countsFrom = NULL WHERE countsFrom <= :finishMadeAt " +
            "AND entryId IN (SELECT id FROM reading_order_parts WHERE bookId = :bookId)",
    )
    suspend fun bookFinished(
        bookId: BookId,
        finishMadeAt: Long,
    )

    /**
     * The live marks for the parts of [bookId], removed ones included, that count only listening from [until] or earlier.
     */
    @Query(
        "SELECT m.* FROM reading_order_part_marks m JOIN reading_order_parts p ON p.id = m.entryId " +
            "WHERE p.bookId = :bookId AND m.deletedAt IS NULL AND m.countsFrom <= :until",
    )
    suspend fun countingFromUntil(
        bookId: BookId,
        until: Long,
    ): List<ReadingOrderPartMarkEntity>

    /** Apply a tombstone: nothing is said about the part any more. */
    @Query(
        "UPDATE reading_order_part_marks SET deletedAt = :deletedAt, revision = :revision, updatedAt = :deletedAt " +
            "WHERE id = :id",
    )
    suspend fun softDelete(
        id: String,
        deletedAt: Long,
        revision: Long,
    )

    /** Note that the server's row for [id] has reached [revision], leaving the mark as it is. Never lowers it. */
    @Query("UPDATE reading_order_part_marks SET revision = :revision WHERE id = :id AND revision < :revision")
    suspend fun raiseRevision(
        id: String,
        revision: Long,
    )

    /** Live rows with revision <= [max], for digest computation; an unacknowledged mark (revision 0) is left out. */
    @Query(
        "SELECT id AS id, revision FROM reading_order_part_marks WHERE deletedAt IS NULL AND revision > 0 " +
            "AND revision <= :max",
    )
    suspend fun digestRows(max: Long): List<IdRevision>

    /** Removes the mark [id] if the server never acknowledged it (revision 0). */
    @Query("DELETE FROM reading_order_part_marks WHERE id = :id AND revision = 0")
    suspend fun deleteUnacknowledged(id: String)

    /** The stored revision of [id], tombstones included; null when never seen. */
    @Query("SELECT revision FROM reading_order_part_marks WHERE id = :id")
    suspend fun revisionOf(id: String): Long?

    /** Delete every mark (library reset). */
    @Query("DELETE FROM reading_order_part_marks")
    suspend fun deleteAll()
}
