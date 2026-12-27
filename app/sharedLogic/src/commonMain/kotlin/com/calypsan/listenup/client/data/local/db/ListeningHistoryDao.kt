package com.calypsan.listenup.client.data.local.db

import com.calypsan.listenup.api.dto.PartOpening
import androidx.room3.Dao
import androidx.room3.Query
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.Timestamp
import kotlinx.coroutines.flow.Flow

/** The books a listener has a history with. A subquery rather than a list of ids: a history has no bind limit. */
private const val LISTENED_BOOK_IDS_SQL =
    "SELECT e.bookId FROM listening_events e WHERE e.userId = :userId AND e.deletedAt IS NULL"

private const val SPAN_COLUMNS_SQL =
    "id, bookId, startPositionMs, endPositionMs, startedAt, endedAt, playbackSpeed, deviceLabel"

private const val BOOK_COLUMNS_SQL =
    "b.id, b.title, b.coverHash, b.coverDownloadedAt, " +
        "$PRIMARY_AUTHOR_NAME_SQL AS authorName, b.id IN ($HELD_BOOK_IDS_SQL) AS isHeld"

/** Reads one listener's whole history, and the library facts that name it. */
@Dao
internal interface ListeningHistoryDao {
    /** [userId]'s live spans. */
    @Query("SELECT $SPAN_COLUMNS_SQL FROM listening_events WHERE userId = :userId AND deletedAt IS NULL")
    fun observeSpans(userId: String): Flow<List<ListeningSpanRow>>

    /** [userId]'s live spans with [bookId]. */
    @Query(
        """
        SELECT $SPAN_COLUMNS_SQL FROM listening_events
        WHERE bookId = :bookId AND userId = :userId AND deletedAt IS NULL
    """,
    )
    fun observeSpansWith(
        userId: String,
        bookId: String,
    ): Flow<List<ListeningSpanRow>>

    /**
     * The books in [userId]'s history that are still in the library. A book that was deleted, or that they can no
     * longer see, keeps its row under a tombstone; it is left out here, title and all.
     */
    @Query(
        """
        SELECT $BOOK_COLUMNS_SQL
        FROM books b
        WHERE b.deletedAt IS NULL AND b.id IN ($LISTENED_BOOK_IDS_SQL)
    """,
    )
    fun observeBooks(userId: String): Flow<List<ListenedBookRow>>

    /** [bookId] as [observeBooks] would have it: one row, or none once it is gone from the library. */
    @Query("SELECT $BOOK_COLUMNS_SQL FROM books b WHERE b.id = :bookId AND b.deletedAt IS NULL")
    fun observeBook(bookId: String): Flow<List<ListenedBookRow>>

    /** The chapters of [observeBooks]' books, each book's in order. */
    @Query(
        """
        SELECT c.bookId, c.title, c.startTime, c.partTitle, c.bookTitle, c.partOpening
        FROM chapters c
        INNER JOIN books b ON b.id = c.bookId AND b.deletedAt IS NULL
        WHERE c.bookId IN ($LISTENED_BOOK_IDS_SQL)
        ORDER BY c.bookId, c.startTime
    """,
    )
    fun observeChapters(userId: String): Flow<List<ListenedChapterRow>>

    /** The chapters of [observeBook]'s book, in order. */
    @Query(
        """
        SELECT c.bookId, c.title, c.startTime, c.partTitle, c.bookTitle, c.partOpening
        FROM chapters c
        INNER JOIN books b ON b.id = c.bookId AND b.deletedAt IS NULL
        WHERE c.bookId = :bookId
        ORDER BY c.startTime
    """,
    )
    fun observeChaptersOf(bookId: String): Flow<List<ListenedChapterRow>>
}

/** The columns of a listening event its history shows. */
internal data class ListeningSpanRow(
    val id: String,
    val bookId: String,
    val startPositionMs: Long,
    val endPositionMs: Long,
    val startedAt: Long,
    val endedAt: Long,
    val playbackSpeed: Float,
    val deviceLabel: String?,
)

/** A book in someone's history, as its rows show it. */
internal data class ListenedBookRow(
    val id: BookId,
    val title: String,
    val coverHash: String?,
    val coverDownloadedAt: Timestamp?,
    val authorName: String?,
    val isHeld: Boolean,
)

/** Where one chapter of a book in someone's history starts, and the part and book it opens. */
internal data class ListenedChapterRow(
    val bookId: BookId,
    val title: String,
    val startTime: Long,
    val partTitle: String?,
    val bookTitle: String?,
    val partOpening: PartOpening,
)
