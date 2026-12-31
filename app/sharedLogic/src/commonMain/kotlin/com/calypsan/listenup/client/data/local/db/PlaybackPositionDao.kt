package com.calypsan.listenup.client.data.local.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.Flow

/**
 * How far the reader is through one book: a row of [PlaybackPositionDao.observeReadingProgress].
 *
 * @property readingOrderEntryId the part the place was reached in, while that is in a reading order; null when the place
 *   is the book's own.
 */
internal data class ReadingProgressRow(
    val bookId: BookId,
    val positionMs: Long,
    val durationMs: Long,
    val isFinished: Boolean,
    val finishedAt: Long?,
    val lastPlayedAt: Long,
    val readingOrderEntryId: String? = null,
    val listeningCountsFrom: Long? = null,
)

/** Finds each position, its book and its part by key, so its cost follows the books asked for and not the library. */
internal const val READING_PROGRESS_SQL = """
    SELECT p.bookId AS bookId, p.positionMs AS positionMs, b.totalDuration AS durationMs, p.isFinished AS isFinished,
           p.finishedAt AS finishedAt, COALESCE(p.lastPlayedAt, p.updatedAt) AS lastPlayedAt,
           r.id AS readingOrderEntryId, p.listeningCountsFrom AS listeningCountsFrom
      FROM playback_positions p
      INNER JOIN books b ON b.id = p.bookId AND b.deletedAt IS NULL
      LEFT JOIN reading_order_parts r ON r.id = p.readingOrderEntryId AND r.deletedAt IS NULL
     WHERE p.bookId IN (:bookIds) AND p.deletedAt IS NULL
"""

/**
 * Room DAO for [PlaybackPositionEntity] operations.
 *
 * Provides local-first position persistence for instant resume.
 * Position is sacred: saves immediately, syncs eventually.
 */
@Dao
internal interface PlaybackPositionDao {
    /**
     * Get the saved position for a book, INCLUDING soft-deleted (tombstoned) rows.
     *
     * Deliberately unfiltered — two callers need the raw row regardless of tombstone status:
     * every write handler in
     * [com.calypsan.listenup.client.data.repository.PlaybackPositionRepositoryImpl] reads the
     * current row before merging so per-field writers (speed, boost, gain, …) don't clobber
     * each other, and [com.calypsan.listenup.client.data.sync.domains.PlaybackPositionsDomain]'s
     * `NewerWins` conflict check compares against this row's real `lastPlayedAt` to reject a
     * stale inbound snapshot even when the row is currently tombstoned. Filtering this query
     * would make a tombstoned-but-present row look absent to both: a merge would fall to the
     * "never played" fallback and silently wipe every other field to blank defaults, and the
     * conflict check would treat a stale inbound payload as unconditionally newer (no local
     * stamp to compare against) and resurrect it. Resume/Continue-Listening reads that must
     * exclude tombstones use [getLive] instead (C-C04).
     *
     * @param bookId The book to get position for
     * @return The position entity or null if never played (tombstoned rows ARE returned)
     */
    @Query("SELECT * FROM playback_positions WHERE bookId = :bookId")
    suspend fun get(bookId: BookId): PlaybackPositionEntity?

    /**
     * Get the saved position for a book, EXCLUDING soft-deleted (tombstoned) rows.
     *
     * Resume/Continue-Listening reads must never resurface a position the server tombstoned
     * (C-C04). See [get] for why the write-handler and sync-conflict callers deliberately use
     * the unfiltered query instead of this one.
     *
     * @param bookId The book to get position for
     * @return The position entity or null if never played or tombstoned
     */
    @Query("SELECT * FROM playback_positions WHERE bookId = :bookId AND deletedAt IS NULL")
    suspend fun getLive(bookId: BookId): PlaybackPositionEntity?

    /**
     * Observe the saved position for a book, EXCLUDING soft-deleted (tombstoned) rows (C-C04).
     *
     * @param bookId The book to observe
     * @return Flow emitting position updates
     */
    @Query("SELECT * FROM playback_positions WHERE bookId = :bookId AND deletedAt IS NULL")
    fun observe(bookId: BookId): Flow<PlaybackPositionEntity?>

    /**
     * Save or update position. Instant, local operation.
     *
     * @param position The position to save
     */
    @Upsert
    suspend fun save(position: PlaybackPositionEntity)

    /**
     * Save or update multiple positions in a single transaction.
     *
     * @param positions The positions to save
     */
    @Upsert
    suspend fun saveAll(positions: List<PlaybackPositionEntity>)

    /**
     * Get positions for multiple books.
     * Used for batch operations during sync.
     *
     * @param bookIds The book IDs to get positions for
     * @return List of positions (may be fewer than requested if some don't exist or are tombstoned)
     */
    @Query("SELECT * FROM playback_positions WHERE bookId IN (:bookIds) AND deletedAt IS NULL")
    suspend fun getByBookIds(bookIds: List<BookId>): List<PlaybackPositionEntity>

    /**
     * How far the reader is through each of [bookIds], leaving out those with no live position. Re-emits on every
     * position or book write, so map it to something a position tick doesn't change.
     */
    @Query(READING_PROGRESS_SQL)
    fun observeReadingProgress(bookIds: List<BookId>): Flow<List<ReadingProgressRow>>

    /** [observeReadingProgress], once. */
    @Query(READING_PROGRESS_SQL)
    suspend fun readingProgress(bookIds: List<BookId>): List<ReadingProgressRow>

    /**
     * Update only the playback position and timestamps for an existing record.
     *
     * IMPORTANT: This intentionally does NOT touch [PlaybackPositionEntity.hasCustomSpeed],
     * [PlaybackPositionEntity.playbackSpeed], [PlaybackPositionEntity.volumeBoostDb],
     * [PlaybackPositionEntity.hasCustomBoost], or [PlaybackPositionEntity.measuredGainDb].
     * This prevents a read-modify-write race between periodic saves (savePosition) and
     * explicit speed/boost changes (onSpeedChanged, boost writes, gain measurements).
     * Both run on Dispatchers.IO concurrently and would otherwise clobber each other.
     *
     * Also clears [PlaybackPositionEntity.deletedAt] — an active local write (real listening)
     * heals a position-only server tombstone rather than leaving it permanently excluded from
     * resume/Continue-Listening reads and the streak (C-C04). The `WHERE bookId = :bookId`
     * clause has no `deletedAt` predicate, so this matches and heals a tombstoned row too, not
     * just a live one.
     *
     * The place belongs to what was played: the part [readingOrderEntryId] of a reading order, or the book itself.
     *
     * @return The number of rows updated (0 if no record exists for this book)
     */
    @Query(
        "UPDATE playback_positions SET positionMs = :positionMs, updatedAt = :updatedAt, " +
            "syncedAt = NULL, lastPlayedAt = :lastPlayedAt, deletedAt = NULL, " +
            "readingOrderEntryId = :readingOrderEntryId WHERE bookId = :bookId",
    )
    suspend fun updatePositionOnly(
        bookId: BookId,
        positionMs: Long,
        updatedAt: Long,
        lastPlayedAt: Long,
        readingOrderEntryId: String? = null,
    ): Int

    /**
     * Save the place a book was left at, unless the row already records listening as new as [observedAt]: then
     * another device, or a later save here, knows better. A row that has never recorded listening gives way.
     *
     * Leaves speed and boost alone, heals a tombstone and names what was played, as [updatePositionOnly] does. [finished] finishes the book
     * under the same condition, keeping the date of an earlier finish.
     *
     * @return The number of rows updated (0 if the row is as new, or there is none)
     */
    @Query(
        "UPDATE playback_positions SET positionMs = :positionMs, updatedAt = :updatedAt, " +
            "syncedAt = NULL, lastPlayedAt = :observedAt, deletedAt = NULL, " +
            "readingOrderEntryId = :readingOrderEntryId, " +
            "isFinished = (isFinished OR :finished), " +
            "finishedAt = CASE WHEN :finished THEN COALESCE(finishedAt, :observedAt) ELSE finishedAt END " +
            "WHERE bookId = :bookId AND (lastPlayedAt IS NULL OR lastPlayedAt < :observedAt)",
    )
    suspend fun updateRestingPlace(
        bookId: BookId,
        positionMs: Long,
        updatedAt: Long,
        observedAt: Long,
        finished: Boolean,
        readingOrderEntryId: String?,
    ): Int

    /**
     * Delete position for a book.
     * Used when resetting progress.
     *
     * @param bookId The book to clear position for
     */
    @Query("DELETE FROM playback_positions WHERE bookId = :bookId")
    suspend fun delete(bookId: BookId)

    /**
     * Delete all positions.
     * Used for testing and account logout.
     */
    @Query("DELETE FROM playback_positions")
    suspend fun deleteAll()

    /** Apply a server tombstone: set the soft-delete timestamp and revision. */
    @Query(
        "UPDATE playback_positions SET deletedAt = :deletedAt, revision = :revision WHERE bookId = :id",
    )
    suspend fun softDelete(
        id: BookId,
        deletedAt: Long,
        revision: Long,
    )

    /**
     * How many of the server's places this device holds, tombstones left out: what the server's count is compared with.
     * A row without a revision was never seen on the server: a place that is still to be sent, or a speed or volume
     * chosen for a book that was never played.
     */
    @Query("SELECT COUNT(*) FROM playback_positions WHERE deletedAt IS NULL AND revision > 0")
    suspend fun countLive(): Int

    /**
     * Every position that could be on Continue Listening, most recently played first, re-emitting on any row change:
     * started (`positionMs > 0`), not flagged finished unless a part of the book was played since, not tombstoned (see [getLive]) and not a book held for
     * review ([HELD_BOOK_IDS_SQL]) — a held book is triage-only, so it is not offered to resume; its row is untouched
     * and reappears with the book. So does the place of a deleted or unreachable book. One whose book was never here
     * is among them: the book may be on its way. `COALESCE(lastPlayedAt, updatedAt)` orders legacy rows that have no
     * last play.
     *
     * The only Continue Listening query. It has no limit on purpose: the end-credits half of the finished rule needs the
     * book's duration, so it runs in [com.calypsan.listenup.client.data.repository.HomeRepositoryImpl] after this, and
     * a limit taken before it would undercount. One listener's positions are a bounded set.
     *
     * @return Flow emitting the candidate positions in Continue Listening order
     */
    @Query(
        "SELECT * FROM playback_positions " +
            "WHERE positionMs > 0 AND (isFinished = 0 OR readingOrderEntryId IS NOT NULL) AND deletedAt IS NULL " +
            "AND bookId NOT IN ($HELD_BOOK_IDS_SQL) " +
            "AND bookId NOT IN (SELECT id FROM books WHERE deletedAt IS NOT NULL) " +
            "ORDER BY COALESCE(lastPlayedAt, updatedAt) DESC",
    )
    fun observeContinueListeningCandidates(): Flow<List<PlaybackPositionEntity>>

    /** The books that have a place, here or not. */
    @Query("SELECT bookId FROM playback_positions WHERE deletedAt IS NULL")
    suspend fun booksWithAPlace(): List<BookId>

    /**
     * Observe all playback positions, EXCLUDING soft-deleted (tombstoned) rows (C-C04) and those of a book that is
     * not here: deleted, out of the listener's reach, or still to come. Such a row is kept, as the server keeps it, so
     * that the place is there when the book is. Used for displaying progress indicators throughout the app.
     *
     * @return Flow emitting list of all positions whenever any position changes
     */
    @Query(
        "SELECT * FROM playback_positions WHERE deletedAt IS NULL " +
            "AND bookId IN (SELECT id FROM books WHERE deletedAt IS NULL)",
    )
    fun observeAll(): Flow<List<PlaybackPositionEntity>>

    /**
     * Every listening-day timestamp derivable from local positions: each live position's last-played
     * time (falling back to [PlaybackPositionEntity.updatedAt] for legacy rows with no
     * [PlaybackPositionEntity.lastPlayedAt]) unioned with its finish time. Feeds the client streak so
     * imported mediaProgress — which advances a position without ever producing a listening_events
     * session — still counts as a listening day, approximating the server's streak day-set
     * (Finding #20) — the server additionally counts historical re-read finish days from its
     * append-only book_reads log, which this last-write-wins position view cannot reconstruct.
     */
    @Query(
        "SELECT COALESCE(lastPlayedAt, updatedAt) FROM playback_positions WHERE deletedAt IS NULL " +
            "UNION SELECT finishedAt FROM playback_positions WHERE deletedAt IS NULL AND finishedAt IS NOT NULL",
    )
    fun observeListenedDayTimestamps(): Flow<List<Long>>

    /**
     * Records what a row says apart from its place: each time only ever rises, and null says nothing. Used when an
     * inbound row is otherwise stale, because none of these is listening, so they travel without a newer lastPlayedAt.
     * So does [revision], which says that the server has a place for this book ([countLive]).
     */
    @Query(
        "UPDATE playback_positions SET " +
            "finishedCardDismissedAt = MAX(COALESCE(finishedCardDismissedAt, :finishedCardDismissedAt), " +
            "COALESCE(:finishedCardDismissedAt, finishedCardDismissedAt)), " +
            "listeningCountsFrom = MAX(COALESCE(listeningCountsFrom, :listeningCountsFrom), " +
            "COALESCE(:listeningCountsFrom, listeningCountsFrom)), " +
            "partsQuestionAt = MAX(COALESCE(partsQuestionAt, :partsQuestionAt), " +
            "COALESCE(:partsQuestionAt, partsQuestionAt)), " +
            "revision = MAX(revision, :revision) " +
            "WHERE bookId = :bookId",
    )
    suspend fun raiseTimes(
        bookId: BookId,
        finishedCardDismissedAt: Long?,
        listeningCountsFrom: Long?,
        partsQuestionAt: Long?,
        revision: Long,
    )

    /** Dates a finish by when it was [marked], where the row still shows the [picked] day its server can't keep. */
    @Query("UPDATE playback_positions SET finishedAt = :marked WHERE bookId = :bookId AND finishedAt = :picked")
    suspend fun replaceFinishedAt(
        bookId: BookId,
        picked: Long,
        marked: Long,
    )

    /** Forgets the start of a read, where the row still shows the [picked] day its server can't keep. */
    @Query("UPDATE playback_positions SET startedAt = NULL WHERE bookId = :bookId AND startedAt = :picked")
    suspend fun clearStartedAt(
        bookId: BookId,
        picked: Long,
    )
}
