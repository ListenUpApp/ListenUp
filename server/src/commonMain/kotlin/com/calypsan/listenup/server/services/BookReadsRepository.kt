package com.calypsan.listenup.server.services

import com.calypsan.listenup.server.db.sqldelight.Book_reads
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import kotlin.time.Clock
import kotlin.uuid.Uuid

/** A single completion event: who finished what, when, and how. */
data class BookReadRow(
    val userId: String,
    val bookId: String,
    val finishedAt: Long,
    val source: String,
)

/**
 * Server-only persistence for per-completion read history — the single finished-books primitive.
 *
 * A genuine re-read stacks as a distinct row; a below-threshold replay instead advances the existing
 * row's `finished_at` in place (see [recordCompletion]), so the log is append-mostly rather than
 * strictly append-only. Rows are never deleted. Used by the readership RPC surface to show persistent
 * readers on the Book Detail screen, and counted by [deriveUserStats] for `booksFinished`.
 *
 * This is a **plain** (non-syncable) log — there is no revision / soft-delete substrate, so it persists
 * directly over the generated [ListenUpDatabase.bookReadsQueries] rather than through
 * `SqlSyncableRepository`. [recordCompletion] is the completion write path fired by [StatsRecorder];
 * [recordRead] remains the low-level unconditional append used for test seeding.
 */
class BookReadsRepository(
    private val db: ListenUpDatabase,
    private val clock: Clock = Clock.System,
) {
    /**
     * Append a completion row unconditionally.
     *
     * Live finishes use a fresh UUID for [id], so multiple completions by the same
     * user stack as distinct rows.
     */
    suspend fun recordRead(
        id: String,
        userId: String,
        bookId: String,
        finishedAt: Long,
        source: String,
    ) = suspendTransaction(db) {
        db.bookReadsQueries.insert(
            id = id,
            user_id = userId,
            book_id = bookId,
            finished_at = finishedAt,
            source = source,
            created_at = clock.now().toEpochMilliseconds(),
        )
    }

    /**
     * Record a completion of [bookId] by [userId] at [finishedAtMs], applying the re-read coverage
     * rule: a new [book_reads] row is appended only when the user covered at least
     * [RE_READ_COVERAGE_THRESHOLD] of the book's duration since their previous finish — a genuine
     * re-read. A below-threshold replay (e.g. finishing, then rewinding just the last chapter and
     * "finishing" again) instead moves the existing row's `finished_at` to this finish, so it counts as the
     * same read. That move may go backward: a reader who re-dates a finish to the day they picked is
     * correcting the one read they made, and that day is the truth about it.
     *
     * A finish at the very moment of a read already here, the latest or an earlier one, is that read sent again, and
     * merges into it: a jump into a finished book was undone, or the reader marked it finished on that day once more.
     * (A finish that ends a re-listen never gets here with an old read's day: see [endsRelisten].)
     *
     * The first-ever finish always appends; when the book's duration is unknown or zero the coverage can't be
     * assessed, so it appends (matching the pre-rule always-append behavior).
     *
     * The whole decision runs in one transaction so a concurrent completion can't interleave between
     * the coverage read and the write. Returns true when it appended a new read, and false when it
     * merged into one that was there.
     *
     * [startedAtMs] is the day the reader said they started, when they picked one: the read — new or
     * merged into — keeps it as its start. Null leaves a merged read's start as it was.
     */
    suspend fun recordCompletion(
        userId: String,
        bookId: String,
        finishedAtMs: Long,
        startedAtMs: Long? = null,
    ): Boolean {
        val createdAt = clock.now().toEpochMilliseconds()
        return suspendTransaction(db) {
            // The id of the existing read to merge this finish into, or null to append a new read. The
            // first-ever finish (no previous row) always appends.
            val mergeIntoId: String? =
                db.bookReadsQueries.readFinishedAt(userId, bookId, finishedAtMs).executeAsOneOrNull()
                    ?: db.bookReadsQueries.latestFinishForUserBook(userId, bookId).executeAsOneOrNull()?.let { last ->
                        val isNewRead = db.isReReadSince(userId, bookId, sinceMs = last.finished_at)
                        if (isNewRead) null else last.id
                    }
            if (mergeIntoId == null) {
                val _ =
                    db.bookReadsQueries.insertWithStart(
                        id = Uuid.random().toString(),
                        user_id = userId,
                        book_id = bookId,
                        finished_at = finishedAtMs,
                        source = BookReadSource.PLAYBACK,
                        created_at = createdAt,
                        started_at = startedAtMs,
                    )
            } else {
                val _ = db.bookReadsQueries.updateFinishedAtById(finished_at = finishedAtMs, id = mergeIntoId)
                startedAtMs?.let { val _ = db.bookReadsQueries.updateStartedAtById(started_at = it, id = mergeIntoId) }
            }
            mergeIntoId == null
        }
    }

    /** All completions of [bookId] across all users, newest-first — pulled Hardcover reads included (see [BookReadRow.source]). */
    suspend fun finishesForBook(bookId: String): List<BookReadRow> =
        suspendTransaction(db) {
            db.bookReadsQueries
                .finishesForBook(bookId)
                .executeAsList()
                .map { it.toRow() }
        }

    /** ListenUp completion timestamps for a single user+book pair, newest-first; pulled Hardcover reads excluded. */
    suspend fun finishesForUserBook(
        userId: String,
        bookId: String,
    ): List<Long> =
        suspendTransaction(db) {
            db.bookReadsQueries
                .finishesForUserBook(userId, bookId)
                .executeAsList()
        }

    private fun Book_reads.toRow(): BookReadRow =
        BookReadRow(
            userId = user_id,
            bookId = book_id,
            finishedAt = finished_at,
            source = source,
        )
}

/** Whether [userId] has a read of [bookId] finished at exactly [finishedAtMs]. Runs inside the caller's transaction. */
internal fun ListenUpDatabase.hasReadFinishedAt(
    userId: String,
    bookId: String,
    finishedAtMs: Long?,
): Boolean =
    finishedAtMs != null && bookReadsQueries.readFinishedAt(userId, bookId, finishedAtMs).executeAsOneOrNull() != null

/**
 * Whether [userId], finishing [bookId] now, ends a re-listen, though the finish was sent with the day of a read already
 * here ([sentFinishedAtMs]). A client that learned of a re-listen begun on another device can still hold the old finish
 * day, and sends it with the new finish. A reader who marks the book finished on that same day once more, without
 * having listened to it again, means the day they say.
 *
 * Runs inside the caller's transaction.
 */
internal fun ListenUpDatabase.endsRelisten(
    userId: String,
    bookId: String,
    sentFinishedAtMs: Long,
): Boolean {
    if (!hasReadFinishedAt(userId, bookId, sentFinishedAtMs)) return false
    val begunAtMs =
        listenThroughsQueries.selectRelistenSince(userId, bookId, sentFinishedAtMs).executeAsOneOrNull() ?: return false
    return isReReadSince(userId, bookId, sinceMs = begunAtMs)
}

/** The re-read coverage rule: whether what [userId] heard of [bookId] since [sinceMs] makes a finish now a new read. */
private fun ListenUpDatabase.isReReadSince(
    userId: String,
    bookId: String,
    sinceMs: Long,
): Boolean {
    val duration = booksQueries.durationForBook(bookId).executeAsOneOrNull()
    if (duration == null || duration <= 0) return true
    val coverage =
        listeningEventsQueries
            .sumPositionDeltaForBookSince(userId = userId, bookId = bookId, sinceMs = sinceMs)
            .executeAsOne()
    return coverage >= (duration * RE_READ_COVERAGE_THRESHOLD).toLong()
}

/**
 * A completion counts as a genuine re-read only when the user covered at least this fraction of
 * the book's duration since their previous finish. Because coverage is derived from the
 * `listening_events` primitive, this threshold is retroactively tunable — change it and run
 * `BulkRecompute` to re-settle history.
 */
private const val RE_READ_COVERAGE_THRESHOLD = 0.5
