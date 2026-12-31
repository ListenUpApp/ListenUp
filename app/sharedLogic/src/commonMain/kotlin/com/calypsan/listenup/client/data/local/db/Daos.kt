package com.calypsan.listenup.client.data.local.db

import com.calypsan.listenup.api.dto.image.ImageFraming
import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.RewriteQueriesToDropUnusedColumns
import androidx.room3.Transaction
import androidx.room3.Upsert
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.SeriesId
import kotlinx.coroutines.flow.Flow

/** [ContributorDao.observePreviewBookIdsByRole]'s SQL, named so a test can read its query plan. */
internal const val CONTRIBUTOR_PREVIEWS_BY_ROLE_SQL = """
    SELECT contributorId, bookId FROM (
        SELECT bc.contributorId AS contributorId, bc.bookId AS bookId,
               ROW_NUMBER() OVER (PARTITION BY bc.contributorId ORDER BY b.createdAt DESC, b.id ASC) AS rn
          FROM book_contributors bc
          INNER JOIN books b ON b.id = bc.bookId AND b.deletedAt IS NULL AND b.id NOT IN ($HELD_BOOK_IDS_SQL)
         WHERE bc.role = :role
    )
     WHERE rn <= 2
     ORDER BY contributorId ASC, rn ASC
"""

@Dao
internal interface SeriesDao {
    @Query("SELECT * FROM series WHERE deletedAt IS NULL ORDER BY name ASC")
    fun observeAll(): Flow<List<SeriesEntity>>

    /**
     * Get all series synchronously.
     * Used by FtsPopulator to populate FTS tables during sync.
     */
    @Query("SELECT * FROM series")
    suspend fun getAll(): List<SeriesEntity>

    @Query("SELECT * FROM series WHERE id = :id")
    suspend fun getById(id: String): SeriesEntity?

    /**
     * Observe a single series by ID.
     *
     * @param id The series ID
     * @return Flow emitting the series or null if not found
     */
    @Query("SELECT * FROM series WHERE id = :id AND deletedAt IS NULL")
    fun observeById(id: String): Flow<SeriesEntity?>

    /**
     * Observe the first series for a specific book.
     *
     * A book can belong to multiple series, but this returns only the first one.
     * Uses book_series junction table to find the relationship.
     *
     * @param bookId The book ID
     * @return Flow emitting the series or null if book has no series
     */
    @RewriteQueriesToDropUnusedColumns
    @Query(
        """
        SELECT s.* FROM series s
        INNER JOIN book_series bs ON s.id = bs.seriesId
        WHERE bs.bookId = :bookId AND s.deletedAt IS NULL
        LIMIT 1
    """,
    )
    fun observeByBookId(bookId: String): Flow<SeriesEntity?>

    /**
     * Get all book IDs that belong to a specific series, deleted books left out.
     *
     * @param seriesId The series ID
     * @return List of book IDs in this series
     */
    @Query(
        "SELECT bookId FROM book_series WHERE seriesId = :seriesId " +
            "AND bookId NOT IN (SELECT id FROM books WHERE deletedAt IS NOT NULL)",
    )
    suspend fun getBookIdsForSeries(seriesId: String): List<String>

    /**
     * Observe all book IDs that belong to a specific series reactively, deleted books left out.
     *
     * @param seriesId The series ID
     * @return Flow emitting list of book IDs in this series
     */
    @Query(
        "SELECT bookId FROM book_series WHERE seriesId = :seriesId " +
            "AND bookId NOT IN (SELECT id FROM books WHERE deletedAt IS NOT NULL)",
    )
    fun observeBookIdsForSeries(seriesId: String): Flow<List<String>>

    /**
     * Every book the library shows in each series, as `(seriesId, bookId)` pairs — what the series
     * hierarchy counts. Deleted and held books are left out, as everywhere a member can look.
     */
    @Query(
        """
        SELECT bs.seriesId AS seriesId, bs.bookId AS bookId FROM book_series bs
        INNER JOIN books b ON b.id = bs.bookId
        WHERE b.deletedAt IS NULL AND b.id NOT IN ($HELD_BOOK_IDS_SQL)
        ORDER BY bs.seriesId, bs.bookId
    """,
    )
    fun observeVisibleMemberships(): Flow<List<SeriesMembershipRow>>

    /** One-shot [observeVisibleMemberships]. */
    @Query(
        """
        SELECT bs.seriesId AS seriesId, bs.bookId AS bookId FROM book_series bs
        INNER JOIN books b ON b.id = bs.bookId
        WHERE b.deletedAt IS NULL AND b.id NOT IN ($HELD_BOOK_IDS_SQL)
        ORDER BY bs.seriesId, bs.bookId
    """,
    )
    suspend fun getVisibleMemberships(): List<SeriesMembershipRow>

    @Upsert
    suspend fun upsert(series: SeriesEntity)

    @Upsert
    suspend fun upsertAll(series: List<SeriesEntity>)

    @Query("DELETE FROM series WHERE id = :id")
    suspend fun deleteById(id: String)

    /**
     * Observe all series with their books.
     * Uses Room Relations to batch-load all books for each series.
     * Books are ordered by series sequence then title within each series.
     */
    @Transaction
    @Query("SELECT * FROM series WHERE deletedAt IS NULL ORDER BY name ASC")
    fun observeAllWithBooks(): Flow<List<SeriesWithBooks>>

    /**
     * Get a single series by ID with all its books.
     */
    @Transaction
    @Query("SELECT * FROM series WHERE id = :id")
    suspend fun getByIdWithBooks(id: String): SeriesWithBooks?

    /**
     * Observe a single series by ID with all its books.
     */
    @Transaction
    @Query("SELECT * FROM series WHERE id = :id AND deletedAt IS NULL")
    fun observeByIdWithBooks(id: String): Flow<SeriesWithBooks?>

    @Query("SELECT COUNT(*) FROM series")
    suspend fun count(): Int

    @Query("DELETE FROM series")
    suspend fun deleteAll()

    /** Apply a server tombstone: set the soft-delete timestamp and revision. */
    @Query("UPDATE series SET deletedAt = :deletedAt, revision = :revision, updatedAt = :deletedAt WHERE id = :id")
    suspend fun softDelete(
        id: SeriesId,
        deletedAt: Long,
        revision: Long,
    )

    /**
     * Cascade-remove every `book_series` membership for [seriesId] — the client mirror of the
     * server's `deleteSeries` cascade (which hard-deletes the membership rows, then strips the series
     * from each affected book). This junction carries no soft-delete columns, so a hard delete is the
     * faithful mirror; the authoritative membership state re-arrives on each affected book's echo.
     */
    @Query("DELETE FROM book_series WHERE seriesId = :seriesId")
    suspend fun deleteAllBookSeriesForSeries(seriesId: String)

    /** All rows (including tombstones) with [revision][SeriesEntity.revision] <= [max], for digest computation. */
    @Query("SELECT id AS id, revision FROM series WHERE deletedAt IS NULL AND revision <= :max")
    suspend fun digestRows(max: Long): List<IdRevision>

    /** The stored revision of the row with [id], tombstones included; null when the row has never been seen. */
    @Query("SELECT revision FROM series WHERE id = :id LIMIT 1")
    suspend fun revisionOf(id: String): Long?
}

@Dao
internal interface ContributorDao {
    @Query("SELECT * FROM contributors WHERE deletedAt IS NULL")
    fun observeAll(): Flow<List<ContributorEntity>>

    @Transaction
    @Query("SELECT * FROM contributors WHERE deletedAt IS NULL")
    fun observeAllWithAliases(): Flow<List<ContributorWithAliases>>

    @Transaction
    @Query("SELECT * FROM contributors WHERE id = :id AND deletedAt IS NULL")
    fun observeByIdWithAliases(id: String): Flow<ContributorWithAliases?>

    @Transaction
    @Query("SELECT * FROM contributors WHERE id = :id")
    suspend fun getByIdWithAliases(id: String): ContributorWithAliases?

    /**
     * Get all contributors synchronously.
     * Used by FtsPopulator to populate FTS tables during sync.
     */
    @Query("SELECT * FROM contributors")
    suspend fun getAll(): List<ContributorEntity>

    /**
     * Get all live contributors with their aliases — used by FtsPopulator to index
     * name + sortName + aliases so local search matches pen names and sort forms.
     */
    @Transaction
    @Query("SELECT * FROM contributors WHERE deletedAt IS NULL")
    suspend fun getAllWithAliases(): List<ContributorWithAliases>

    @Query("SELECT * FROM contributors WHERE id = :id")
    suspend fun getById(id: String): ContributorEntity?

    /**
     * Sets the photo's frame on this device only: a new photo's frame before its upload, or a frame-only edit's
     * optimistic write. Both are owned by [com.calypsan.listenup.client.data.repository.ContributorEditRepositoryImpl].
     */
    @Query("UPDATE contributors SET imageFrame = :frame WHERE id = :id")
    suspend fun updateImageFrame(
        id: String,
        frame: ImageFraming?,
    )

    @Upsert
    suspend fun upsert(contributor: ContributorEntity)

    @Upsert
    suspend fun upsertAll(contributors: List<ContributorEntity>)

    @Query("DELETE FROM contributors WHERE id = :id")
    suspend fun deleteById(id: String)

    /**
     * Observe contributors filtered by role with their book counts.
     * Returns contributors who have the specified role on at least one book,
     * ordered by name with the count of books they're associated with.
     *
     * Held books ([HELD_BOOK_IDS_SQL]) are not counted, so an author whose only books are held for
     * review drops out of the list.
     *
     * @param role The role to filter by (e.g., "author", "narrator")
     */
    @Query(
        """
        SELECT c.*, COUNT(bc.bookId) as bookCount
        FROM contributors c
        INNER JOIN book_contributors bc ON c.id = bc.contributorId
        INNER JOIN books b ON b.id = bc.bookId AND b.deletedAt IS NULL AND b.id NOT IN ($HELD_BOOK_IDS_SQL)
        WHERE bc.role = :role AND c.deletedAt IS NULL
        GROUP BY c.id
        ORDER BY c.name ASC
    """,
    )
    fun observeByRoleWithCount(role: String): Flow<List<ContributorWithBookCount>>

    /**
     * Each contributor's two most recently added books in [role], newest first, for the wide Library's people rows
     * (spec §3.1.8 c7). Held ([HELD_BOOK_IDS_SQL]) and deleted books never front a row. One query for the whole list,
     * a window per contributor; `book_contributors(bookId, contributorId, role)` is the primary key, so a (book,
     * contributor) pair appears once per role.
     */
    @Query(CONTRIBUTOR_PREVIEWS_BY_ROLE_SQL)
    fun observePreviewBookIdsByRole(role: String): Flow<List<ContributorPreviewRow>>

    /**
     * Observe a single contributor by ID.
     *
     * @param id The contributor's unique ID
     * @return Flow emitting the contributor or null if not found
     */
    @Query("SELECT * FROM contributors WHERE id = :id AND deletedAt IS NULL")
    fun observeById(id: String): Flow<ContributorEntity?>

    /**
     * Observe all roles a contributor has with book counts per role.
     *
     * Held books ([HELD_BOOK_IDS_SQL]) are not counted, so a role whose only books are held for
     * review drops out of the list.
     *
     * @param contributorId The contributor's unique ID
     * @return Flow of role to book count pairs
     */
    @Query(
        """
        SELECT bc.role, COUNT(bc.bookId) as bookCount
        FROM book_contributors bc
        INNER JOIN books b ON b.id = bc.bookId AND b.deletedAt IS NULL AND b.id NOT IN ($HELD_BOOK_IDS_SQL)
        WHERE bc.contributorId = :contributorId
        GROUP BY bc.role
        ORDER BY bc.role ASC
    """,
    )
    fun observeRolesWithCountForContributor(contributorId: String): Flow<List<RoleWithBookCount>>

    @Query("SELECT COUNT(*) FROM contributors")
    suspend fun count(): Int

    @Query("DELETE FROM contributors")
    suspend fun deleteAll()

    /** Apply a server tombstone: set the soft-delete timestamp and revision. */
    @Query(
        "UPDATE contributors SET deletedAt = :deletedAt, revision = :revision, updatedAt = :deletedAt WHERE id = :id",
    )
    suspend fun softDelete(
        id: ContributorId,
        deletedAt: Long,
        revision: Long,
    )

    /**
     * Cascade-remove every `book_contributors` credit for [contributorId] — the client mirror of the
     * server's `deleteContributor` cascade (which hard-deletes the credit rows, then strips the
     * contributor from each affected book). This junction carries no soft-delete columns, so a hard
     * delete is the faithful mirror; the authoritative credit state re-arrives on each affected book's echo.
     */
    @Query("DELETE FROM book_contributors WHERE contributorId = :contributorId")
    suspend fun deleteAllBookContributorsForContributor(contributorId: String)

    /** All rows (including tombstones) with [revision][ContributorEntity.revision] <= [max], for digest computation. */
    @Query("SELECT id AS id, revision FROM contributors WHERE deletedAt IS NULL AND revision <= :max")
    suspend fun digestRows(max: Long): List<IdRevision>

    /** The stored revision of the row with [id], tombstones included; null when the row has never been seen. */
    @Query("SELECT revision FROM contributors WHERE id = :id LIMIT 1")
    suspend fun revisionOf(id: String): Long?

    // =========================================================================
    // Book-Contributor Relationship Queries
    // =========================================================================

    /**
     * Observe all contributors for a specific book.
     *
     * Returns contributors for all roles (author, narrator, etc.).
     *
     * @param bookId The book ID
     * @return Flow emitting list of contributors for the book
     */
    @RewriteQueriesToDropUnusedColumns
    @Transaction
    @Query(
        """
        SELECT * FROM contributors
        INNER JOIN book_contributors ON contributors.id = book_contributors.contributorId
        WHERE book_contributors.bookId = :bookId AND contributors.deletedAt IS NULL
        ORDER BY contributors.name ASC
    """,
    )
    fun observeByBookId(bookId: String): Flow<List<ContributorEntity>>

    /**
     * Get all contributors for a specific book synchronously.
     *
     * Returns contributors for all roles (author, narrator, etc.).
     *
     * @param bookId The book ID
     * @return List of contributors for the book
     */
    @RewriteQueriesToDropUnusedColumns
    @Transaction
    @Query(
        """
        SELECT * FROM contributors
        INNER JOIN book_contributors ON contributors.id = book_contributors.contributorId
        WHERE book_contributors.bookId = :bookId
        ORDER BY contributors.name ASC
    """,
    )
    suspend fun getByBookId(bookId: String): List<ContributorEntity>

    /**
     * Get all book IDs for a specific contributor.
     *
     * Held and deleted books are excluded — its one caller is Android Auto's author shelf, a browse surface.
     *
     * @param contributorId The contributor ID
     * @return List of book IDs
     */
    @Query(
        """
        SELECT DISTINCT bookId FROM book_contributors
        WHERE contributorId = :contributorId AND bookId NOT IN ($HELD_BOOK_IDS_SQL)
            AND bookId NOT IN (SELECT id FROM books WHERE deletedAt IS NOT NULL)
    """,
    )
    suspend fun getBookIdsForContributor(contributorId: String): List<String>

    /**
     * Observe all book IDs for a specific contributor reactively, deleted books left out.
     *
     * @param contributorId The contributor ID
     * @return Flow emitting list of book IDs
     */
    @Query(
        "SELECT DISTINCT bookId FROM book_contributors WHERE contributorId = :contributorId " +
            "AND bookId NOT IN (SELECT id FROM books WHERE deletedAt IS NOT NULL)",
    )
    fun observeBookIdsForContributor(contributorId: String): Flow<List<String>>
}

/**
 * DAO for the [ContributorAliasCrossRef] junction.
 *
 * Reads are alphabetical and case-insensitive via `COLLATE NOCASE`. Writes
 * use `OnConflictStrategy.IGNORE` for exact-case duplicates; the repository
 * layer is responsible for case-insensitive dedup before calling `insertAll`.
 *
 * No `@Transaction`-annotated `replaceForContributor` — callers compose
 * `deleteForContributor` + `insertAll` inside their existing
 * `TransactionRunner.atomically { }` block to keep the transaction layer single.
 */
@Dao
internal interface ContributorAliasDao {
    @Query(
        "SELECT alias FROM contributor_aliases " +
            "WHERE contributorId = :id " +
            "ORDER BY alias COLLATE NOCASE ASC",
    )
    suspend fun getForContributor(id: String): List<String>

    @Query(
        "SELECT alias FROM contributor_aliases " +
            "WHERE contributorId = :id " +
            "ORDER BY alias COLLATE NOCASE ASC",
    )
    fun observeForContributor(id: String): Flow<List<String>>

    @Query("DELETE FROM contributor_aliases WHERE contributorId = :id")
    suspend fun deleteForContributor(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(aliases: List<ContributorAliasCrossRef>)

    /** Delete every alias row. Used by the sign-out / server-switch library reset. */
    @Query("DELETE FROM contributor_aliases")
    suspend fun deleteAll()
}
