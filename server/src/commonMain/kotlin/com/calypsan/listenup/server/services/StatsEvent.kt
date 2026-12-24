package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.sync.ListeningEventSyncPayload
import kotlin.time.Instant

/**
 * A listener undid the jump that began a re-listen of a finished book.
 *
 * @property deviceLabel the name of the device they did it on, as its listening events have it.
 */
data class RelistenUndo(
    val deviceLabel: String?,
)

/**
 * Every server-side trigger that affects a user's stats. The sole input to [StatsRecorder.record] —
 * the single choke-point through which `user_stats`, the `public_profiles` projection, the per-
 * completion `book_reads` log, and stats-derived activity rows are written. Durable interface: this
 * taxonomy is designed to survive the future read-side ("one event log, four projections")
 * migration unchanged, even as the recorder's window-materialization steps shrink.
 */
sealed interface StatsEvent {
    /** The user this event's stats apply to. */
    val userId: String

    /**
     * A closed listening span committed (live listen tick / session-end push / seeded/imported
     * listen). [span] is the same payload [ListeningEventRepository.upsert] just persisted.
     */
    data class ListeningSessionClosed(
        override val userId: String,
        val span: ListeningEventSyncPayload,
    ) : StatsEvent

    /**
     * A book crossed unfinished → finished. [occurredAt] is the book's finished date (may be
     * backdated by an import or a manual edit) — it drives the `book_reads.finished_at` row, the
     * windowed recompute, and the `FINISHED_BOOK` activity's `occurred_at`, all from one timestamp.
     * [startedAt] is the day the reader said they started this read, when they picked one — it dates
     * the read's start (`book_reads.started_at`, and the Hardcover FINISH); null when they picked none.
     * [undo] is set when the finish is an old one put back, so the re-listen begun since never was.
     */
    data class BookCompleted(
        override val userId: String,
        val bookId: String,
        val occurredAt: Instant,
        val startedAt: Instant? = null,
        val undo: RelistenUndo? = null,
    ) : StatsEvent

    /**
     * A book was (re)started: either the user's first-ever position on it, or a finished book
     * reopened (a re-read). [isReread] distinguishes the two for the `STARTED_BOOK` activity row;
     * neither case touches `user_stats` or the `public_profiles` projection — starting a book moves
     * no windowed stat.
     */
    data class BookRestarted(
        override val userId: String,
        val bookId: String,
        val occurredAt: Instant,
        val isReread: Boolean,
    ) : StatsEvent

    /**
     * Bulk source rows already exist (ABS import / admin backfill) — recompute `user_stats` from
     * scratch and refresh the projection for [userId]. One [BulkRecompute] per affected user, never
     * one per imported row.
     */
    data class BulkRecompute(
        override val userId: String,
    ) : StatsEvent

    /**
     * The zone [userId]'s days are counted in changed (a manual stats zone set, changed or cleared).
     * Only the day-counted projections move: `user_stats` (streaks, the calendar windows, the last
     * event day) and the `public_profiles` projection. Book reads and sittings are not day math, and
     * no milestone is announced — the listening itself is unchanged, only the calendar it is read in.
     */
    data class HomeZoneChanged(
        override val userId: String,
    ) : StatsEvent
}
