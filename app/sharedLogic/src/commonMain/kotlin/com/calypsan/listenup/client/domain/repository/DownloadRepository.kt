@file:MustUseReturnValues

package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.api.error.DownloadError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.model.Download
import com.calypsan.listenup.client.domain.model.DownloadOutcome
import com.calypsan.listenup.client.domain.model.DownloadPauseReason
import com.calypsan.listenup.client.domain.model.DownloadStatus
import com.calypsan.listenup.client.domain.model.DownloadedBookSummary
import com.calypsan.listenup.client.domain.model.InProgressBookSummary
import kotlinx.coroutines.flow.Flow

/**
 * Single seam for download state and orchestration. All writes to the download DAO route through
 * this repository (Sync Engine Rule 5 compliance). Aggregation lives here so all platforms share
 * the same state-machine reducer.
 */
interface DownloadRepository {
    // --- Reads ---

    /** Observe download domain objects for a book (most callers should prefer [observeBookStatus]). */
    fun observeForBook(bookId: BookId): Flow<List<Download>>

    /** Observe all downloads across all books. */
    fun observeAll(): Flow<List<Download>>

    /** Observe the aggregated [BookDownloadStatus] for a single book. */
    fun observeBookStatus(bookId: BookId): Flow<BookDownloadStatus>

    /** Observe aggregated statuses keyed by bookId for cross-book UIs (e.g., library list). */
    fun observeAllStatuses(): Flow<Map<String, BookDownloadStatus>>

    /**
     * Observe completed-and-known-to-the-book-repository downloads as domain summaries. A deleted book's is among
     * them until it is removed from the device.
     */
    fun observeDownloadedBooks(): Flow<List<DownloadedBookSummary>>

    /**
     * Observe the books whose download has started and not finished, with where each stands. A book
     * with no title in the library (removed from it) is left out.
     */
    fun observeInProgressBooks(): Flow<List<InProgressBookSummary>>

    /** Get local file path for an audio file if downloaded; null otherwise. */
    suspend fun getLocalPath(audioFileId: String): String?

    /**
     * Batched [getLocalPath]: local paths for every id in [audioFileIds] with a COMPLETED
     * download, in one round trip instead of N. An id absent from the result has no COMPLETED
     * download — the same completeness predicate [getLocalPath]'s null return signals.
     *
     * When any id has no finished download, the books owning the missing ids are healed first
     * ([relinkOrphanedDownloads]), so a download the server re-keyed still plays from disk.
     */
    suspend fun getLocalPaths(audioFileIds: List<String>): Map<String, String>

    /**
     * Move this book's finished downloads onto the ids its audio files carry now. A server rescan
     * can give unchanged files new ids, which strands a download under the old one: the book then
     * streams while it reads as downloaded.
     *
     * A COMPLETED row whose id is no longer one of the book's audio files is re-keyed to the current
     * file with the same filename and size, unless that file already has a download row of its own.
     * A file whose size changed is a different file and is left for the re-download path. All of a
     * book's moves commit together. Returns how many downloads were moved.
     */
    suspend fun relinkOrphanedDownloads(bookId: BookId): AppResult<Int>

    /** Get the current [DownloadStatus] for an audio file, or null if no row exists. */
    suspend fun getStateForAudioFile(audioFileId: String): DownloadStatus?

    // --- State-transition writes (Sync Engine Rule 5 enforcement point) ---

    suspend fun markDownloading(
        audioFileId: String,
        startedAt: Long,
    ): AppResult<Unit>

    suspend fun updateProgress(
        audioFileId: String,
        downloadedBytes: Long,
        totalBytes: Long,
    ): AppResult<Unit>

    /**
     * Record that the file landed on disk, [sizeBytes] long: the size it is checked against from now on.
     * Returns `true` when the row was completed, `false` when the user had already cancelled or deleted it
     * and the row was left alone (the caller owns the orphaned file).
     */
    suspend fun markCompleted(
        audioFileId: String,
        localPath: String,
        sizeBytes: Long,
        completedAt: Long,
    ): AppResult<Boolean>

    /**
     * Pause the file for [reason], keeping its progress and its retry budget. A no-op on a row the
     * user already cancelled or deleted, or one that completed.
     */
    suspend fun markPaused(
        audioFileId: String,
        reason: DownloadPauseReason,
    ): AppResult<Unit>

    /**
     * Put the file back in the queue, waiting for [reason] (null for an ordinary wait), keeping its
     * progress and its retry budget. A no-op on a row that is cancelled, deleted or complete.
     */
    suspend fun markQueued(
        audioFileId: String,
        reason: DownloadPauseReason?,
    ): AppResult<Unit>

    /**
     * Bytes are moving for the file: QUEUED becomes DOWNLOADING and its wait reason is cleared. A
     * no-op on any row that is not queued or downloading.
     */
    suspend fun markTransferring(
        audioFileId: String,
        startedAt: Long,
    ): AppResult<Unit>

    /** Mark the file as cancelled by user action. Distinct from [markPaused] (system-pause). */
    suspend fun markCancelled(audioFileId: String): AppResult<Unit>

    /**
     * Record a genuine failure of the file: FAILED with [error]'s message, spending one retry, and the error code that
     * says why ([causeCode] when the failure had a more specific cause than [error], otherwise [error]'s own code).
     * Returns how many failures the row has now recorded, which a caller compares with the retry budget to decide
     * whether to try again. A row already cancelled, deleted or complete is left as it is: a transfer dying after
     * that choice reports an error that must not undo it.
     */
    suspend fun markFailed(
        audioFileId: String,
        error: DownloadError,
        causeCode: String? = null,
    ): AppResult<Int>

    // --- Orchestration ---

    /**
     * Pre-flight check + DB insert + worker enqueue for a book's audio files.
     *
     * **(Phase C/D scope)** — Phase B keeps orchestration on the `DownloadService` impls
     * (`DownloadManager` for Android, `AppleDownloadService` for iOS). This method throws
     * `NotImplementedError` until Phase C/D moves the platform code onto the repository.
     */
    suspend fun enqueueForBook(bookId: BookId): AppResult<DownloadOutcome>

    /**
     * Cancel all in-flight downloads for a book. All non-terminal rows transition to
     * [DownloadStatus.CANCELLED].
     */
    suspend fun cancelForBook(bookId: BookId): AppResult<Unit>

    /** Delete all download records for a book. */
    suspend fun deleteForBook(bookId: String)

    /**
     * Delete only the [DownloadStatus.DELETED]-tombstone rows for a book (used post-playback
     * completion). COMPLETED rows and their local files are preserved so a finished book's offline
     * copy stays playable — clearing the tombstones only re-enables auto-download on a future listen.
     */
    suspend fun deleteDeletedRecordsForBook(bookId: String)

    /**
     * App-startup recovery: re-enqueue any incomplete downloads via the platform
     * [com.calypsan.listenup.client.download.DownloadEnqueuer].
     * Existing `DownloadManager.resumeIncompleteDownloads` (Android) remains the primary app-startup
     * hook; this method is for parity. Phase E may consolidate.
     */
    suspend fun resumeIncompleteDownloads(): AppResult<Unit>
}
