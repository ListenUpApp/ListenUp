@file:MustUseReturnValues

package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.BookDetail
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.TierLabels
import com.calypsan.listenup.client.domain.model.BookMatchRecord
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.flow.Flow

/**
 * Repository contract for book data operations.
 *
 * Defines the public API for observing and refreshing books.
 * Used by ViewModels and enables testing via fake implementations.
 *
 * Part of the domain layer - implementations live in the data layer.
 */
interface BookRepository {
    /**
     * No-op affordance for pull-to-refresh gestures.
     *
     * Book refresh is now driven entirely by the sync event stream — there is no
     * client-initiated pull path. This method exists so that pull-to-refresh UI
     * surfaces have a call target; the implementation deliberately does nothing.
     * Removal of the pull-to-refresh affordance from the UI is deferred to Books-C.
     */
    suspend fun refreshBooks(): AppResult<Unit>

    /**
     * Get chapters for a book.
     */
    suspend fun getChapters(bookId: String): List<Chapter>

    /** Observe a book's chapters, ordered by start time. Emits on every local or synced change. */
    fun observeChapters(bookId: String): Flow<List<Chapter>>

    /**
     * Observe the book's own names for its two chapter-grouping tiers.
     *
     * Emits [TierLabels.None] when the book names neither tier, and when the book is absent — an
     * unknown book has no vocabulary, which is the same thing to every reader and saves each one a
     * null branch it would answer identically.
     */
    fun observeBookTierLabels(bookId: String): Flow<TierLabels>

    /**
     * Observe the book's revision beside the match its sync payload last carried, for Book Detail's "Undo last
     * match" — from Room, so it works offline. Emits null when the book is absent or tombstoned.
     */
    fun observeMatchRecord(bookId: String): Flow<BookMatchRecord?>

    /**
     * Observe whether [id] is currently live (present, not tombstoned) in the local mirror.
     * Emits `false` once the book is removed/revoked. Drives the now-playing teardown.
     */
    fun observeIsBookLive(id: String): Flow<Boolean>

    /**
     * Observe random unstarted books for discovery.
     *
     * Used for "Discover Something New" section.
     * Returns books with no playback position, randomly ordered.
     *
     * @param limit Maximum number of books to return
     * @return Flow emitting the picks, each labelled with the series it starts
     */
    fun observeRandomUnstartedBooks(limit: Int = 10): Flow<List<DiscoveryPick>>

    /**
     * Observe recently added books for discovery.
     *
     * Used for "Recently Added" section.
     * Returns books ordered by creation date descending.
     *
     * @param limit Maximum number of books to return
     * @return Flow emitting list of discovery book summaries
     */
    fun observeRecentlyAddedBooks(limit: Int = 10): Flow<List<DiscoveryBook>>

    /**
     * Observe all books as a reactive Flow of [BookListItem] projections.
     *
     * The list surface does not carry [BookDetail.genres]/[BookDetail.tags]/
     * [BookDetail.allContributors] — those are detail-only. Use this for home,
     * shelf, library, and any other list/grid consumer.
     *
     * Unlike [observeBookDetail], genre-only or tag-only edits to a book do
     * NOT cause this flow to re-emit — the list projection does not depend on
     * those edges.
     *
     * @return Flow emitting the current list-shaped book projection
     */
    fun observeBookListItems(): Flow<List<BookListItem>>

    /**
     * Get a single [BookListItem] by ID.
     *
     * @param id The book ID
     * @return List-shaped projection, or null if the book doesn't exist.
     */
    suspend fun getBookListItem(id: String): BookListItem?

    /**
     * Get multiple [BookListItem]s by IDs in a single batched query.
     *
     * Uses a SQL IN clause to batch-load. Results are unordered — callers that
     * need a specific order should re-sort on the returned list.
     *
     * Deliberately does NOT leave out books held for review or deleted: Downloads lists what is on the device,
     * whatever became of the book. Its reactive counterpart [observeBookListItems] does leave them out.
     *
     * @param ids Book IDs to fetch. Empty input returns an empty list.
     * @return List-shaped projections for the books that exist. May be smaller
     *   than the requested input if some IDs aren't in the local DB.
     */
    suspend fun getBookListItems(ids: List<String>): List<BookListItem>

    /**
     * Reactive counterpart to [getBookListItems] — emits whenever any of the
     * requested book rows change in Room.
     *
     * Used by [HomeRepository.observeContinueListening] to join position IDs to
     * book projections reactively: positions emit first, then this Flow keeps the
     * book side live so the Continue Listening shelf updates as books sync into
     * Room without an explicit re-subscription.
     *
     * Leaves out books held for review (triage-only, admin devices): every consumer is a surface a
     * held book leaves. It re-emits when a book is held or released. Leaves out deleted books and those the
     * listener may no longer see just the same, and takes them back when they return. Unlike [getBookListItems],
     * which keeps them all.
     *
     * @param ids Book IDs to observe. Empty input emits an empty list immediately.
     * @return Flow emitting the current set of matching, unheld [BookListItem]s; re-emits on any row
     *   change or hold/release.
     */
    fun observeBookListItems(ids: List<String>): Flow<List<BookListItem>>

    /**
     * [observeBookListItems], with deleted books and those the listener may no longer see kept in. For the storage
     * screen, because their downloads are still on the device to be removed, and for the book in the player, which may
     * play on after it was deleted.
     */
    fun observeBookListItemsWithDeleted(ids: List<String>): Flow<List<BookListItem>>

    /**
     * Observe a single book's [BookDetail] reactively.
     *
     * Emits null if the book is absent; emits a [BookDetail] when the row
     * exists. Composes the book Flow with the book's genres Flow and tags
     * Flow — so genre and tag edits flow through to detail-screen consumers
     * without any additional subscription bookkeeping.
     *
     * @param id The book ID
     * @return Flow emitting the current detail shape, or null if absent.
     */
    fun observeBookDetail(id: String): Flow<BookDetail?>

    /**
     * Whether a local row for [id] exists (a tombstone still counts). Room only — no network fallback; for
     * always-on probes that must never re-insert a book.
     */
    fun observeBookExists(id: String): Flow<Boolean>

    /**
     * The book's duration in ms, or null while its row is absent. Room only — no network fallback; for always-on
     * probes.
     */
    fun observeBookDurationMs(id: String): Flow<Long?>

    /**
     * The id of the book's first series, or null. Room only — no network fallback; for always-on probes.
     */
    fun observeFirstSeriesId(id: String): Flow<String?>

    /**
     * Get a single book's [BookDetail] as a one-shot read.
     *
     * Snapshots the current book row + its genres + its tags. For reactive
     * detail-screen consumption prefer [observeBookDetail].
     *
     * @param id The book ID
     * @return Detail shape, or null if the book doesn't exist.
     */
    suspend fun getBookDetail(id: String): BookDetail?

    /**
     * Search books by title, author or narrator against the local Room FTS5 index.
     *
     * Local-only, and deliberately so: the server's search index was removed once both ends
     * ran the same FTS5 algorithm over the same synced corpus, so a round trip could only
     * return what this already computes. Consumed by iOS App Intents (the spoken
     * "Play <book>" path), which is why it stays on [BookRepository] rather than folding into
     * [SearchRepository] — Siri resolves a book, not a multi-type search result.
     *
     * Emits exactly once: this is a query, not a live subscription.
     *
     * Leaves out books held for review, before the result limit: this surface only offers play, and
     * a held book cannot be played. [SearchRepository] is the search that keeps them, marked.
     *
     * @param query The raw search query. A blank query yields an empty list.
     */
    fun search(query: String): Flow<List<BookListItem>>

    /**
     * **Permanently deletes [id] from the server library and from the server's disk** — the book's
     * whole folder, including every non-audio file in it (bonus PDFs, artwork). Admin-only, and
     * there is no undo.
     *
     * Deliberately NOT offline-first, and the one book write that isn't. Every other edit queues in
     * the outbox because replaying it later is harmless; replaying a destroy is not — a delete
     * requested on a plane must not fire itself three days later against whatever now lives at that
     * path. So this goes straight to the server, and offline it fails immediately and visibly.
     *
     * Refusals arrive typed, with nothing removed on the server:
     * [com.calypsan.listenup.api.error.BookError.FolderNotExclusive] when another book shares the
     * folder, and [com.calypsan.listenup.api.error.LibraryWriteError.ProtectedPath] when the folder
     * is a library root. On success the server's tombstone reaches this device — and every other —
     * through the sync firehose, which is what removes the row from Room.
     */
    suspend fun deleteBook(id: BookId): AppResult<Unit>
}

/**
 * Lightweight book data for discovery sections.
 *
 * Contains only the fields needed for display in discovery carousels,
 * avoiding the overhead of loading full Book models with all contributors.
 */
data class DiscoveryBook(
    val id: String,
    val title: String,
    val authorName: String?,
    val coverPath: String?,
    val coverHash: String? = null,
    val createdAt: Long,
)

/**
 * A book Discover offers under "Something new": unstarted, and either standalone or the first book
 * of a series, so its story has not already begun.
 *
 * Its own type rather than more fields on [DiscoveryBook]: Recently added shares that type and has no
 * series to report, so the fields would be meaningless for half its uses.
 *
 * @property id The book.
 * @property title Its title.
 * @property authorName Its primary author, when known.
 * @property coverPath The local cover file, or null when not downloaded here.
 * @property coverHash The cover's content version, or null when the book has no cover.
 * @property seriesName The series this book starts, or null for a standalone book.
 * @property sequenceLabel Its place in that series as a person writes it ("1", "0.5"), or null when
 *   standalone or unnumbered.
 * @property durationMs Its total length.
 */
data class DiscoveryPick(
    val id: String,
    val title: String,
    val authorName: String?,
    val coverPath: String?,
    val coverHash: String?,
    val seriesName: String?,
    val sequenceLabel: String?,
    val durationMs: Long,
)
