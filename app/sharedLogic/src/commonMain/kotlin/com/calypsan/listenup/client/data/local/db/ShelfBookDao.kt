package com.calypsan.listenup.client.data.local.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Room DAO for [ShelfBookEntity] junction sync operations (Shelves — Room v26).
 *
 * Soft-deletes are tombstoned via [ShelfBookEntity.deletedAt]; observation queries
 * exclude tombstoned rows so the UI reactively reflects removals. The synthetic id
 * `"$shelfId:$bookId"` is the wire/sync-cursor identity. Mirrors [CollectionBookDao].
 */
@Dao
internal interface ShelfBookDao {
    /** Insert or update a junction row. Replaces on conflict using the primary key. */
    @Upsert
    suspend fun upsert(entity: ShelfBookEntity)

    /** Insert or update multiple junction rows in one operation. */
    @Upsert
    suspend fun upsertAll(entities: List<ShelfBookEntity>)

    /** Tombstone a junction row by its synthetic id: set [ShelfBookEntity.deletedAt] and advance the revision. */
    @Query(
        "UPDATE shelf_books SET deletedAt = :deletedAt, revision = :revision, updatedAt = :deletedAt WHERE id = :id",
    )
    suspend fun softDelete(
        id: String,
        deletedAt: Long,
        revision: Long,
    )

    /** Return the junction row for the given synthetic [id], or null if absent. */
    @Query("SELECT * FROM shelf_books WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): ShelfBookEntity?

    /**
     * Return the junction row for the natural `(shelfId, bookId)` pair, or null if absent. A live row
     * comes before a removed one, should the pair have both.
     *
     * Unlike `collection_books`/`book_tags`/`book_moods` (whose Room primary key IS the natural
     * pair), `shelf_books`' primary key is its opaque wire [ShelfBookEntity.id] (SERVER-SYNC-04).
     * A client-minted id and a later server-echoed id for the SAME pair are therefore different
     * primary keys — [com.calypsan.listenup.client.data.sync.domains.ShelfBookMirrorApply.upsert]
     * reconciles the two into one row through [deleteOthersOfPair] instead of leaving a duplicate.
     */
    @Query(
        "SELECT * FROM shelf_books WHERE shelfId = :shelfId AND bookId = :bookId " +
            "ORDER BY deletedAt IS NOT NULL LIMIT 1",
    )
    suspend fun findByShelfAndBook(
        shelfId: String,
        bookId: String,
    ): ShelfBookEntity?

    /** Hard-delete every row of the pair but the one with [id], so the pair has one row (see [findByShelfAndBook]). */
    @Query("DELETE FROM shelf_books WHERE shelfId = :shelfId AND bookId = :bookId AND id != :id")
    suspend fun deleteOthersOfPair(
        shelfId: String,
        bookId: String,
        id: String,
    )

    /**
     * The highest [sortOrder][ShelfBookEntity.sortOrder] among the shelf's live junction rows, or
     * null when the shelf has no live members. Used by the offline-first `addBookToShelf` optimistic
     * write to append the new book at the end of the current sort order (mirroring the server).
     */
    @Query("SELECT MAX(sortOrder) FROM shelf_books WHERE shelfId = :shelfId AND deletedAt IS NULL")
    suspend fun maxSortOrderForShelf(shelfId: String): Int?

    /**
     * Cascade-tombstone every live junction row for [shelfId] — the client mirror of the server's
     * `deleteShelf` cascade (soft-delete all `shelf_books` for the shelf). Advances each row's
     * revision so the server's own cascade echo (at least one higher) still applies through the
     * revision guard. Mirrors [BookTagDao.tombstoneAllForTag].
     */
    @Query(
        "UPDATE shelf_books SET deletedAt = :deletedAt, revision = revision + 1, updatedAt = :deletedAt " +
            "WHERE shelfId = :shelfId AND deletedAt IS NULL",
    )
    suspend fun tombstoneAllForShelf(
        shelfId: String,
        deletedAt: Long,
    )

    /**
     * The live (non-tombstoned) junction rows for a shelf, in sort order.
     *
     * Whole rows rather than ids because the one caller — an optimistic reorder — rewrites each
     * row's `sortOrder` and must carry its existing `revision` through untouched, so the server's
     * echo still reconciles against it.
     */
    @Query(
        "SELECT * FROM shelf_books WHERE shelfId = :shelfId AND deletedAt IS NULL ORDER BY sortOrder ASC",
    )
    suspend fun liveForShelf(shelfId: String): List<ShelfBookEntity>

    /** Observe the live (non-tombstoned) book ids for a shelf, in sort order. */
    @Query(
        "SELECT bookId FROM shelf_books WHERE shelfId = :shelfId AND deletedAt IS NULL ORDER BY sortOrder ASC",
    )
    fun observeShelfBooks(shelfId: String): Flow<List<String>>

    /** Delete all junction rows (used in tests and full re-sync scenarios). */
    @Query("DELETE FROM shelf_books")
    suspend fun deleteAll()

    /**
     * All live rows the server has acknowledged (revision above 0) up to [max], for digest computation.
     *
     * A revision-0 row is an optimistic add the server has not acknowledged; the server cannot
     * have it, so counting it would make the domain read as drifted until the add drains.
     */
    @Query("SELECT id AS id, revision FROM shelf_books WHERE deletedAt IS NULL AND revision > 0 AND revision <= :max")
    suspend fun digestRows(max: Long): List<IdRevision>

    /** Removes the optimistic row of a pair whose add the server never acknowledged (revision 0). */
    @Query("DELETE FROM shelf_books WHERE shelfId = :shelfId AND bookId = :bookId AND revision = 0")
    suspend fun deleteUnacknowledged(
        shelfId: String,
        bookId: String,
    )

    /** The stored revision of the row with synthetic [id], tombstones included; null when never seen. */
    @Query("SELECT revision FROM shelf_books WHERE id = :id LIMIT 1")
    suspend fun revisionOf(id: String): Long?
}
