package com.calypsan.listenup.client.data.local.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.Flow

/** A chapter found by its title: a row of [ChapterDao.searchUnheldByTitle]. */
internal data class ChapterTitleMatch(
    val bookId: BookId,
    val title: String,
    val startTime: Long,
)

@Dao
internal interface ChapterDao {
    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY startTime ASC")
    suspend fun getChaptersForBook(bookId: BookId): List<ChapterEntity>

    @Query("SELECT * FROM chapters WHERE bookId = :bookId ORDER BY startTime ASC")
    fun observeChaptersForBook(bookId: BookId): Flow<List<ChapterEntity>>

    /** The books with more than one chapter: those a part can be taken of. */
    @Query("SELECT bookId FROM chapters GROUP BY bookId HAVING COUNT(*) > 1")
    fun observeBooksWithSeveralChapters(): Flow<List<BookId>>

    @Upsert
    suspend fun upsertAll(chapters: List<ChapterEntity>)

    @Query("DELETE FROM chapters WHERE bookId = :bookId")
    suspend fun deleteChaptersForBook(bookId: BookId)

    @Query("DELETE FROM chapters")
    suspend fun deleteAll()

    /**
     * The first chapter of each book whose title is LIKE [pattern], with `\` as the escape character, by book title.
     * Books held for review are left out before the limit. It reads every chapter: there is no index for "contains".
     */
    @Query(
        """
        SELECT c.bookId AS bookId, c.title AS title, MIN(c.startTime) AS startTime
        FROM chapters c
        INNER JOIN books b ON b.id = c.bookId
        WHERE c.title LIKE :pattern ESCAPE '\'
          AND b.deletedAt IS NULL
          AND b.id NOT IN ($HELD_BOOK_IDS_SQL)
        GROUP BY c.bookId
        ORDER BY b.title COLLATE NOCASE, b.id
        LIMIT :limit
    """,
    )
    suspend fun searchUnheldByTitle(
        pattern: String,
        limit: Int,
    ): List<ChapterTitleMatch>
}
