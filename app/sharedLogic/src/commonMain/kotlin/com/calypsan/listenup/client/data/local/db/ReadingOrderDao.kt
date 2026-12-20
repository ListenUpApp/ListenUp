package com.calypsan.listenup.client.data.local.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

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

    /** The highest position [readingOrderId] has used, removed entries included; null when it never had one. */
    @Query("SELECT MAX(position) FROM reading_order_books WHERE readingOrderId = :readingOrderId")
    suspend fun maxPosition(readingOrderId: String): Int?

    /** When each order last gained or lost an entry. */
    @Query(
        "SELECT readingOrderId, MAX(COALESCE(deletedAt, createdAt)) AS changedAt FROM reading_order_books " +
            "GROUP BY readingOrderId",
    )
    fun observeLastChanges(): Flow<List<ReadingOrderLastChange>>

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

/** When the order [readingOrderId] last gained or lost an entry, in epoch ms. */
internal data class ReadingOrderLastChange(
    val readingOrderId: String,
    val changedAt: Long,
)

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
