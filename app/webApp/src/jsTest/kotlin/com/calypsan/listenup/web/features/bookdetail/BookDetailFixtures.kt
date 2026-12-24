package com.calypsan.listenup.web.features.bookdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.domain.model.AudioFile
import com.calypsan.listenup.client.domain.model.BookContributor
import com.calypsan.listenup.client.domain.model.BookDetail
import com.calypsan.listenup.client.domain.model.BookDocument
import com.calypsan.listenup.client.domain.model.BookOrderLine
import com.calypsan.listenup.client.domain.model.BookOrderRow
import com.calypsan.listenup.client.domain.model.BookSeries
import com.calypsan.listenup.client.domain.model.Collection
import com.calypsan.listenup.client.domain.model.Genre
import com.calypsan.listenup.client.domain.model.Mood
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.model.Tag
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailSection
import com.calypsan.listenup.client.presentation.bookdetail.BookDetailUiState
import com.calypsan.listenup.client.presentation.bookdetail.BookRatingsUiState
import com.calypsan.listenup.client.presentation.bookdetail.BookReadersUiState
import com.calypsan.listenup.client.presentation.hardcover.BookHardcoverUiState
import com.calypsan.listenup.client.presentation.bookdetail.ReadingStage
import com.calypsan.listenup.client.presentation.bookdetail.BookSeriesPath
import com.calypsan.listenup.client.presentation.bookdetail.ChapterUiModel
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import kotlin.time.Duration.Companion.seconds
import com.calypsan.listenup.client.domain.history.ListeningTotals

/**
 * A loaded book, for specs about layout, URL contracts and selection.
 *
 * The sample lives here rather than in the page it drives: the page renders whatever the shared
 * ViewModel gives it, and a fixture in the source set would be a fixture users could reach. That
 * the real ViewModel produces this shape is proven separately by `ClientGraphProbeTest`.
 */
internal fun readyBook(
    chapters: List<ChapterUiModel> = sampleChapters(),
    audioFiles: List<AudioFile> = sampleAudioFiles(),
    authors: List<BookContributor> = [BookContributor(id = "c1", name = "Stephen King")],
    narrators: List<BookContributor> = [BookContributor(id = "c2", name = "Santino Fontana")],
    allContributors: List<BookContributor> = [],
    series: List<BookSeries> = [],
    seriesPaths: List<BookSeriesPath> =
        series.map { BookSeriesPath(it.seriesId, it.seriesName, it.sequenceLabel, ancestors = []) },
    orderLines: List<BookOrderLine> = [],
    otherOrders: List<BookOrderRow> = [],
    tags: List<Tag> = [],
    moods: List<Mood> = [],
    showServerWarning: Boolean = false,
    canEditMetadata: Boolean = true,
    readingStage: ReadingStage = ReadingStage.NotStarted,
    // The visit's order the ViewModel decides (spec §2.4).
    sectionOrder: List<BookDetailSection> = defaultOrder(readingStage),
): BookDetailUiState.Ready =
    BookDetailUiState.Ready(
        book =
            BookDetail(
                id = BookId("42"),
                libraryId = LibraryId("library-1"),
                folderId = FolderId("folder-1"),
                title = "The Institute",
                authors = authors,
                narrators = narrators,
                allContributors = allContributors,
                duration = TOTAL_SECONDS * MILLIS_PER_SECOND,
                coverPath = null,
                addedAt = Timestamp(0L),
                updatedAt = Timestamp(0L),
                description = "He wakes up at The Institute, in a room that looks just like his own.",
                publishYear = 2019,
                publisher = "Scribner",
                genres = [Genre(id = "g1", name = "Horror", slug = "horror", path = "/horror")],
                audioFiles = audioFiles,
                series = series,
            ),
        descriptionText = "He wakes up at The Institute, in a room that looks just like his own.",
        narrators = narrators.joinToString(", ") { it.name },
        year = 2019,
        chapters = chapters,
        genres = [Genre(id = "g1", name = "Horror", slug = "horror", path = "/horror")],
        tags = tags,
        moods = moods,
        showServerWarning = showServerWarning,
        seriesPaths = seriesPaths,
        orderLines = orderLines,
        otherOrders = otherOrders,
        canEditMetadata = canEditMetadata,
        readingStage = readingStage,
        sectionOrder = sectionOrder,
        chapterPreview = chapters.take(PREVIEW_ROWS),
    )

/** "Book 4 of 12 in Ultimate Read Order", which opens Cosmere. */
internal fun orderLine(
    orderId: String = "ultimate",
    orderName: String = "Ultimate Read Order",
    number: Int = 4,
    total: Int = 12,
    seriesId: String = "cosmere",
) = BookOrderLine(orderId, orderName, number, total, seriesId)

/** An order the reader doesn't follow for this book. */
internal fun otherOrder(
    orderId: String,
    orderName: String = "In-world chronology",
    makerName: String? = "Jess",
    number: Int = 9,
    total: Int = 18,
    seriesId: String = "cosmere",
    seriesName: String = "Cosmere",
    followingOn: String? = null,
) = BookOrderRow(orderId, orderName, makerName, number, total, seriesId, seriesName, followingOn)

/** The order the ViewModel emits for [stage] (spec §2.4). */
internal fun defaultOrder(stage: ReadingStage): List<BookDetailSection> =
    when (stage) {
        ReadingStage.NotStarted -> {
            [
                BookDetailSection.About,
                BookDetailSection.Ratings,
                BookDetailSection.Hardcover,
                BookDetailSection.Readers,
                BookDetailSection.Chapters,
                BookDetailSection.Details,
            ]
        }

        ReadingStage.InProgress -> {
            [
                BookDetailSection.Chapters,
                BookDetailSection.About,
                BookDetailSection.Readers,
                BookDetailSection.Ratings,
                BookDetailSection.Hardcover,
                BookDetailSection.Details,
            ]
        }

        ReadingStage.Finished -> {
            [
                BookDetailSection.Ratings,
                BookDetailSection.Hardcover,
                BookDetailSection.Readers,
                BookDetailSection.Chapters,
                BookDetailSection.About,
                BookDetailSection.Details,
            ]
        }
    }

private const val PREVIEW_ROWS = 5

/**
 * Two supplementary documents: one the browser renders, one it can only hand over.
 *
 * The PDF sits in a subdirectory on purpose — [BookDocument.filename] is book-root-relative, and
 * every client displays the basename. A fixture with flat names could not catch a row that printed
 * the path.
 */
internal fun sampleDocuments(): List<BookDocument> =
    [
        BookDocument(
            id = "doc-1",
            index = 0,
            filename = "extras/institute-map.pdf",
            format = "pdf",
            size = 2L * 1024 * 1024,
            hash = "a".repeat(HASH_LENGTH),
        ),
        BookDocument(
            id = "doc-2",
            index = 1,
            filename = "bonus-chapter.epub",
            format = "epub",
            size = 512L * 1024,
            hash = "b".repeat(HASH_LENGTH),
        ),
    ]

private const val HASH_LENGTH = 64

/**
 * 33 chapters whose durations vary but always sum to the book's runtime — the two panes
 * describing one book must not disagree, even in a fixture.
 */
internal fun sampleChapters(): List<ChapterUiModel> {
    val durations = IntArray(CHAPTER_COUNT) { index -> BASE_SECONDS + index * VARIATION_STEP % VARIATION_RANGE }
    durations[CHAPTER_COUNT - 1] += TOTAL_SECONDS.toInt() - durations.sum()
    var start = 0L
    return durations.mapIndexed { index, duration ->
        val chapter =
            ChapterUiModel(
                id = "ch-${index + 1}",
                title = "Chapter ${index + 1}",
                duration = DurationFormatter.playbackClock(duration.seconds),
                imageUrl = null,
                startMs = start * MILLIS_PER_SECOND,
                durationMs = duration * MILLIS_PER_SECOND,
            )
        start += duration
        chapter
    }
}

/**
 * Three parts, the shape a real M4B rip has. Sizes and bitrates differ per file so a spec can
 * tell one row from another rather than passing on a table of identical values.
 */
internal fun sampleAudioFiles(): List<AudioFile> =
    PART_MEGABYTES.mapIndexed { index, megabytes ->
        AudioFile(
            id = "af-${index + 1}",
            index = index,
            filename = "the-institute-part-${index + 1}.m4b",
            format = "m4b",
            codec = "aac",
            duration = TOTAL_SECONDS * MILLIS_PER_SECOND / PART_MEGABYTES.size,
            size = megabytes * BYTES_PER_MEGABYTE,
            bitrate = SAMPLE_BITRATE_KBPS * BITS_PER_KILOBIT,
            sampleRate = SAMPLE_RATE_HZ,
            channels = SAMPLE_CHANNELS,
        )
    }

/** 9:14:06 — the runtime the Details panel reports. */
private const val TOTAL_SECONDS = 9L * 3600 + 14 * 60 + 6

private const val MILLIS_PER_SECOND = 1000L

private const val CHAPTER_COUNT = 33

private const val BASE_SECONDS = 700

private const val VARIATION_STEP = 137

private const val VARIATION_RANGE = 600

private const val BYTES_PER_MEGABYTE = 1024L * 1024

private const val BITS_PER_KILOBIT = 1000

/** Three parts summing to 512 MB — the size the Files panel reports as the book's total. */
private val PART_MEGABYTES = [178L, 182L, 152L]

private const val SAMPLE_BITRATE_KBPS = 64

private const val SAMPLE_RATE_HZ = 44_100

private const val SAMPLE_CHANNELS = 2

/** Disposes every composition a spec mounted, then forgets them. */
internal fun disposeAll(compositions: MutableList<Composition>) {
    compositions.forEach { it.dispose() }
    compositions.clear()
}

/** Builds [BookPickers] with no-op callback defaults for specs. */
@Suppress("LongParameterList")
internal fun bookPickers(
    myShelves: List<Shelf> = [],
    shelvesContainingBook: List<Shelf> = [],
    collections: List<Collection> = [],
    onShowShelfPicker: () -> Unit = {},
    onHideShelfPicker: () -> Unit = {},
    onAddToShelf: (String) -> Unit = {},
    onCreateShelfAndAdd: (String) -> Unit = {},
    onClearShelfError: () -> Unit = {},
    onShowCollectionPicker: () -> Unit = {},
    onHideCollectionPicker: () -> Unit = {},
    onAddToCollection: (String) -> Unit = {},
    onCreateCollectionAndAdd: (String) -> Unit = {},
    onClearCollectionError: () -> Unit = {},
): BookPickers =
    BookPickers(
        myShelves = myShelves,
        shelvesContainingBook = shelvesContainingBook,
        collections = collections,
        onShowShelfPicker = onShowShelfPicker,
        onHideShelfPicker = onHideShelfPicker,
        onAddToShelf = onAddToShelf,
        onCreateShelfAndAdd = onCreateShelfAndAdd,
        onClearShelfError = onClearShelfError,
        onShowCollectionPicker = onShowCollectionPicker,
        onHideCollectionPicker = onHideCollectionPicker,
        onAddToCollection = onAddToCollection,
        onCreateCollectionAndAdd = onCreateCollectionAndAdd,
        onClearCollectionError = onClearCollectionError,
    )

/** Renders [BookDetailPage] with no-op callback defaults for specs. */
@Composable
@Suppress("LongParameterList")
internal fun testBookDetailPage(
    state: BookDetailUiState,
    onOpenLibrary: () -> Unit = {},
    onPlay: () -> Unit = {},
    onPlayFromChapter: (Long) -> Unit = {},
    onEdit: () -> Unit = {},
    onEditChapters: () -> Unit = {},
    onMatchMetadata: () -> Unit = {},
    onOpenGenre: (String) -> Unit = {},
    onOpenTag: (String) -> Unit = {},
    onOpenMood: (String) -> Unit = {},
    onOpenContributor: (String) -> Unit = {},
    onOpenSeries: (String) -> Unit = {},
    onLookAtOrder: (BookOrderRow) -> Unit = {},
    readers: BookReadersUiState = BookReadersUiState.Loading,
    ratings: BookRatingsUiState = BookRatingsUiState.Loading,
    onRate: (halfStars: Int, note: String?) -> Unit = { _, _ -> },
    onClearRating: () -> Unit = {},
    onRefreshExternalRating: () -> Unit = {},
    onSetStars: (halfStars: Int) -> Unit = {},
    ratingStarsFocusRequest: Int = 0,
    documents: List<BookDocument> = [],
    onRetryConnection: () -> Unit = {},
    isPreparing: Boolean = false,
    onMarkComplete: (startedAt: Long?, finishedAt: Long) -> Unit = { _, _ -> },
    onDiscardProgress: () -> Unit = {},
    onRestart: () -> Unit = {},
    onShare: () -> Unit = {},
    pickers: BookPickers = bookPickers(),
    nowMs: Long = 0L,
    onOpenProfile: (String) -> Unit = {},
    onSeeAllReaders: () -> Unit = {},
    hardcover: BookHardcoverUiState = BookHardcoverUiState.Hidden,
    onFindHardcoverMatch: () -> Unit = {},
    onRemoveHardcoverMatch: () -> Unit = {},
    onSetHardcoverSynced: (Boolean) -> Unit = {},
    onOpenChapterMap: () -> Unit = {},
    onOpenFiles: () -> Unit = {},
    listening: ListeningTotals? = null,
    onOpenListening: () -> Unit = {},
    bookId: String? = null,
    onDeleteBook: () -> Unit = {},
    onClearDeleteError: () -> Unit = {},
    onReleaseFromInbox: () -> Unit = {},
    onRestoreToAllBooks: () -> Unit = {},
    onOpenCollection: (String) -> Unit = {},
    lastMatchRow: @Composable () -> Unit = {},
    landOnReaders: Boolean = false,
    onLandedOnReaders: () -> Unit = {},
) {
    BookDetailPage(
        state = state,
        onOpenLibrary = onOpenLibrary,
        onPlay = onPlay,
        onPlayFromChapter = onPlayFromChapter,
        onEdit = onEdit,
        onEditChapters = onEditChapters,
        onMatchMetadata = onMatchMetadata,
        onOpenGenre = onOpenGenre,
        onOpenTag = onOpenTag,
        onOpenMood = onOpenMood,
        onOpenContributor = onOpenContributor,
        onOpenSeries = onOpenSeries,
        onLookAtOrder = onLookAtOrder,
        readers = readers,
        ratings = ratings,
        onRate = onRate,
        onClearRating = onClearRating,
        onRefreshExternalRating = onRefreshExternalRating,
        onSetStars = onSetStars,
        ratingStarsFocusRequest = ratingStarsFocusRequest,
        documents = documents,
        onRetryConnection = onRetryConnection,
        isPreparing = isPreparing,
        onMarkComplete = onMarkComplete,
        onDiscardProgress = onDiscardProgress,
        onRestart = onRestart,
        onShare = onShare,
        pickers = pickers,
        nowMs = nowMs,
        onOpenProfile = onOpenProfile,
        onSeeAllReaders = onSeeAllReaders,
        hardcover = hardcover,
        onFindHardcoverMatch = onFindHardcoverMatch,
        onRemoveHardcoverMatch = onRemoveHardcoverMatch,
        onSetHardcoverSynced = onSetHardcoverSynced,
        onOpenChapterMap = onOpenChapterMap,
        onOpenFiles = onOpenFiles,
        listening = listening,
        onOpenListening = onOpenListening,
        bookId = bookId,
        onDeleteBook = onDeleteBook,
        onClearDeleteError = onClearDeleteError,
        onReleaseFromInbox = onReleaseFromInbox,
        onRestoreToAllBooks = onRestoreToAllBooks,
        onOpenCollection = onOpenCollection,
        lastMatchRow = lastMatchRow,
        landOnReaders = landOnReaders,
        onLandedOnReaders = onLandedOnReaders,
    )
}
