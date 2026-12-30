@file:MustUseReturnValues

package com.calypsan.listenup.client.domain.repository

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.valueOrNull
import com.calypsan.listenup.client.core.resubscribeOnFailure
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.LibraryShowcase
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map

private val homeRepositoryLogger = KotlinLogging.logger {}

/**
 * Repository contract for home screen data operations.
 *
 * Handles fetching continue listening books and user data for the greeting.
 * Uses local-first approach for instant updates.
 *
 * Part of the domain layer - implementations live in the data layer.
 */
interface HomeRepository {
    /**
     * Fetch books the user is currently listening to: the same list, in the same order, as
     * [observeContinueListening], keeping only books already in Room, with [limit] taken last.
     *
     * Leaves out books held for review, and any book finished (flagged, or stopped in its end
     * credits) or not started, all before [limit], so the first entry is the most recent PLAYABLE
     * book in progress; a held book's progress row is kept and returns with its release.
     *
     * @param limit Maximum number of books to return
     * @return Result containing list of ContinueListeningBook on success
     */
    suspend fun getContinueListening(limit: Int = 10): AppResult<List<ContinueListeningBook>>

    /**
     * iOS-safe accessor: up to [limit] "continue listening" books, most recent first, or an empty
     * list when the read fails (logged). Use from Swift — never `await` the `AppResult`-returning
     * [getContinueListening] (Swift Export bridge trap). Swift Export does not bridge default
     * parameter values, so [limit] is required.
     */
    suspend fun getRecentBooksOrEmpty(limit: Int): List<ContinueListeningBook> =
        getContinueListening(limit = limit)
            .valueOrNull { homeRepositoryLogger.warn { "getRecentBooksOrEmpty: ${it.debugInfo ?: it.message}" } }
            .orEmpty()

    /**
     * Up to [limit] "continue listening" books for a list outside the app (the launcher's shortcuts, iOS's quick
     * actions): now, and again whenever it would list or name them differently, never for time passing alone.
     */
    fun observeRecentBooks(limit: Int): Flow<List<ContinueListeningBook>> =
        observeContinueListening(limit)
            .map { items -> items.filterIsInstance<ContinueListeningItem.Ready>().map { it.book } }
            .distinctUntilChangedBy { books -> books.map { it.bookId to it.shownTitle } }
            .resubscribeOnFailure("recentBooks")

    /**
     * Observe continue listening books from local database.
     *
     * Provides real-time updates when playback positions change locally.
     * This is local-first: changes appear immediately without waiting for sync.
     *
     * Items are [ContinueListeningItem.Ready] when the book is hydrated, or
     * [ContinueListeningItem.Loading] when the position row arrived before the
     * corresponding book has synced into Room (brief sync-window placeholder).
     *
     * Leaves out books held for review, finished or not started (before [limit]), exactly as
     * [getContinueListening] does; re-emits when a book is held or released.
     *
     * @param limit Maximum number of books to return
     * @return Flow emitting list of [ContinueListeningItem] whenever positions change
     */
    fun observeContinueListening(limit: Int = 10): Flow<List<ContinueListeningItem>>

    /**
     * The library as a new listener's Home shows it: the newest [coverLimit] books that have a cover, newest first.
     * Held books are left out. Room only.
     */
    fun observeLibraryShowcase(coverLimit: Int): Flow<LibraryShowcase>
}
