@file:OptIn(ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.domain.BookProgress
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.client.data.local.db.PlaybackPositionDao
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.BookPartInProgress
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.LibraryShowcase
import com.calypsan.listenup.client.domain.model.ReadingOrderEntry
import com.calypsan.listenup.client.domain.model.ShelfCover
import com.calypsan.listenup.client.domain.readingorder.PartProgress
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.ReadingOrderParts
import com.calypsan.listenup.core.ReadingOrderEntryId
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

// How many newest books to look through per cover wanted: art is common, not universal (plan call C15).
private const val SHOWCASE_OVERSCAN = 4

/**
 * Repository for Home screen data.
 *
 * Handles fetching continue listening books.
 *
 * Architecture: Local-first approach.
 * - Always use local data as primary source (most up-to-date for this device)
 * - Local positions are updated immediately during playback
 * - Server sync happens in background and updates local DB
 *
 * @property bookRepository Repository for fetching book details
 * @property playbackPositionDao DAO for playback positions
 * @property downloadRepository whether each card's book is on this device
 * @property firstCatchUpRunning whether the library is still arriving on this device for the first time
 * @property readingOrderParts the parts of books that places were saved in, and how far the reader is with them
 */
internal class HomeRepositoryImpl(
    private val bookRepository: BookRepository,
    private val playbackPositionDao: PlaybackPositionDao,
    private val downloadRepository: DownloadRepository,
    private val firstCatchUpRunning: Flow<Boolean>,
    private val readingOrderParts: ReadingOrderParts,
) : HomeRepository {
    private val logger = KotlinLogging.logger {}

    /**
     * The books to resume, most recent first: [continueListeningItems] — the shelf's own list — with only the hydrated
     * books kept, then [limit] taken. Android Auto, session and navigation resume, shortcuts, voice and Siri all read
     * this, so they offer exactly what Home shows, in the same order.
     *
     * @param limit Maximum number of books to return
     * @return Result containing list of ContinueListeningBook on success
     */
    override suspend fun getContinueListening(limit: Int): AppResult<List<ContinueListeningBook>> =
        suspendRunCatching {
            continueListeningItems()
                .first()
                .filterIsInstance<ContinueListeningItem.Ready>()
                .map { it.book }
                .take(limit)
        }

    /**
     * Observe continue listening items from local database: [continueListeningItems], then [limit] taken (a
     * [ContinueListeningItem.Loading] placeholder counts, so the shelf's size stays stable while a book syncs).
     *
     * @param limit Maximum number of items to return
     * @return Flow emitting list of [ContinueListeningItem] whenever positions or books change
     */
    override fun observeContinueListening(limit: Int): Flow<List<ContinueListeningItem>> =
        continueListeningItems().map { items ->
            items.take(limit).also { logger.info { "observeContinueListening: returning ${it.size} items" } }
        }

    override fun observeLibraryShowcase(coverLimit: Int): Flow<LibraryShowcase> =
        bookRepository.observeRecentlyAddedBooks(limit = coverLimit * SHOWCASE_OVERSCAN).map { newest ->
            LibraryShowcase(
                covers =
                    newest
                        .filter { it.coverHash != null }
                        .take(coverLimit)
                        .map { ShelfCover(bookId = it.id, coverPath = it.coverPath, coverHash = it.coverHash) },
            )
        }

    /**
     * The one Continue Listening list, unlimited, re-emitting whenever a position, a book or a download changes. The
     * candidates come from [PlaybackPositionDao.observeContinueListeningCandidates] in its order; the book side is a
     * live join ([BookRepository.observeBookListItems]), so a book that syncs in after its position re-emits rather
     * than being captured stale, and one that is deleted leaves.
     */
    private fun continueListeningItems(): Flow<List<ContinueListeningItem>> =
        playbackPositionDao
            .observeContinueListeningCandidates()
            // The query runs again at every change of a book.
            .distinctUntilChanged()
            .flatMapLatest { positions ->
                if (positions.isEmpty()) {
                    flowOf([])
                } else {
                    combine(
                        flow = bookRepository.observeBookListItems(positions.map { it.bookId.value }),
                        flow2 = downloadRepository.observeAllStatuses(),
                        flow3 =
                            observePartsWithProgress(
                                positions.mapNotNullTo(HashSet()) { position ->
                                    position.readingOrderEntryId?.let(::ReadingOrderEntryId)
                                },
                            ),
                        flow4 = firstCatchUpRunning,
                    ) { books, downloads, parts, areBooksArriving ->
                        continueListeningItemsOf(
                            positions = positions,
                            books = books,
                            downloads = downloads,
                            parts = parts,
                            areBooksArriving = areBooksArriving,
                        )
                    }
                }
            }

    /** Those of [entryIds] that are in an order. What was heard is read for their books only. */
    private fun observePartsWithProgress(entryIds: Set<ReadingOrderEntryId>): Flow<List<PartWithProgress>> =
        readingOrderParts.observeParts(entryIds).flatMapLatest { parts ->
            readingOrderParts.observePartProgress(parts).map { progress ->
                parts.map { PartWithProgress(it, progress[it.id]) }
            }
        }

    /**
     * Each candidate position, in order, as a shelf item: [ContinueListeningItem.Loading] while its book has not yet
     * synced into Room and the first catch-up is bringing it (dropping it made the shelf look half-empty). A place
     * outlives its book, so at any other time one without a book belongs to a book that was deleted or that the
     * listener can't reach, and is left out. Also left out when [BookProgress] says it is finished
     * (the flag or the end credits), [ContinueListeningItem.Ready] otherwise. Never-started books never get here: the
     * candidate query only returns positions past the start.
     *
     * A place reached in a part of a book is about that part, and the shelf has it only while it is in progress for the
     * first time: [PartProgress] stays finished when a part is played again, until it is marked as not finished or the
     * book's progress is discarded. The book doesn't take its place there. When the part is no longer in any order, the
     * place is the book's again.
     */
    private fun continueListeningItemsOf(
        positions: List<PlaybackPositionEntity>,
        books: List<BookListItem>,
        downloads: Map<String, BookDownloadStatus>,
        parts: List<PartWithProgress>,
        areBooksArriving: Boolean,
    ): List<ContinueListeningItem> {
        val bookMap = books.associateBy { it.id.value }
        val partsById = parts.associateBy { it.part.id.value }
        return positions.mapNotNull { position ->
            val book =
                bookMap[position.bookId.value]
                    ?: return@mapNotNull ContinueListeningItem.Loading(position.bookId.value).takeIf {
                        areBooksArriving
                    }
            val left = partsById[position.readingOrderEntryId]
            if (left != null) {
                val progress = left.progress as? PartProgress.InProgress ?: return@mapNotNull null
                return@mapNotNull ContinueListeningItem.Ready(
                    bookId = position.bookId.value,
                    book =
                        toContinueListeningBook(
                            position = position,
                            book = book,
                            downloads = downloads,
                            part =
                                BookPartInProgress(
                                    part = BookPart(entryId = left.part.id.value, name = left.part.name),
                                    percent = progress.percent,
                                    remainingMs = progress.remainingMs,
                                ),
                        ),
                )
            }
            // Only a finished book leaves. A started book whose length is not measured yet stays, at 0%: losing your
            // place on the shelf is worse than a bar that has nothing to show yet.
            if (BookProgress.of(position.positionMs, book.duration, position.isFinished) is BookProgress.Finished) {
                return@mapNotNull null
            }
            ContinueListeningItem.Ready(
                bookId = position.bookId.value,
                book = toContinueListeningBook(position, book, downloads),
            )
        }
    }

    private fun toContinueListeningBook(
        position: PlaybackPositionEntity,
        book: BookListItem,
        downloads: Map<String, BookDownloadStatus>,
        part: BookPartInProgress? = null,
    ): ContinueListeningBook =
        ContinueListeningBook(
            bookId = position.bookId.value,
            title = book.title,
            authorNames = book.authorNames,
            narratorNames = book.narrators.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.name },
            narratedByAi = book.narratedByAi,
            coverPath = book.coverPath,
            coverHash = book.coverHash,
            currentPositionMs = position.positionMs,
            totalDurationMs = book.duration,
            lastPlayedAtMs = position.lastPlayedAt ?: position.updatedAt,
            isDownloaded = downloads[position.bookId.value] is BookDownloadStatus.Completed,
            part = part,
        )
}

/** A [part] of a book in a reading order, and how far the reader is with it. */
private data class PartWithProgress(
    val part: ReadingOrderEntry.Part,
    val progress: PartProgress?,
)
