package com.calypsan.listenup.client.presentation.bookdetail

import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.client.domain.chapter.chapterCount
import com.calypsan.listenup.client.domain.model.BookDetail
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.model.BookOrderLine
import com.calypsan.listenup.client.domain.model.BookOrderRow
import com.calypsan.listenup.client.domain.model.BookVisibility
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.Genre
import com.calypsan.listenup.client.domain.model.Mood
import com.calypsan.listenup.client.domain.model.Tag
import com.calypsan.listenup.client.domain.repository.DocumentRepository
import com.calypsan.listenup.client.domain.repository.PermissionsRepository

/**
 * UI state for the Book Detail screen.
 *
 * Sealed hierarchy — [Ready] carries all book-dependent fields. Its transient fields (open pickers, writes in
 * flight, inline refusals) come from the ViewModel's private per-book overlay, laid over what Room says, so a Room
 * re-emission never closes a picker and a book switch never carries one over.
 */
sealed interface BookDetailUiState {
    /** Pre-load placeholder or in-flight transition between books. */
    data object Loading : BookDetailUiState

    /** Book loaded successfully. */
    data class Ready(
        val book: BookDetail,
        val isAdmin: Boolean = false,
        /**
         * The signed-in user may edit this book's metadata (Edit Book, Find Metadata, the chapter editor).
         * From [PermissionsRepository]; admins always may. `isAdmin` stays for the admin-only actions
         * (collections, delete).
         */
        val canEditMetadata: Boolean = false,
        val isComplete: Boolean = false,
        val startedAtMs: Long? = null,
        /** Whether the server can keep the start day picked in "Mark as finished". */
        val startDayAvailability: FeatureAvailability = FeatureAvailability.Available,
        /** Whether the server can keep the finish day picked in "Mark as finished"; without it, the finish is today. */
        val finishDayAvailability: FeatureAvailability = FeatureAvailability.Available,
        val isMarkingComplete: Boolean = false,
        val isDiscardingProgress: Boolean = false,
        val isRestarting: Boolean = false,
        val subtitle: String? = null,
        /**
         * The book's series as paths — one line per series, "Cosmere › Mistborn #1" — with every
         * part a link. A membership already implied by a deeper one is left out.
         */
        val seriesPaths: List<BookSeriesPath> = [],
        /**
         * One line for each reading order the reader follows that holds this book, "Book 4 of 12 in Ultimate Read
         * Order", ready to draw in this order. Empty for a book held for review.
         */
        val orderLines: List<BookOrderLine> = [],
        /**
         * The other orders that hold the book. One quiet line counts them, "Also in 2 reading orders", or "In 2 reading
         * orders" when [orderLines] is empty; it opens the list of them.
         */
        val otherOrders: List<BookOrderRow> = [],
        /**
         * Book synopsis for the Description section. Named `descriptionText` (not `description`)
         * deliberately: every bridged object already carries `NSObject.description` on the Swift
         * side, and Swift Export does not export a Kotlin property called `description` under that
         * name, so `ready.description` there returns the object's own description instead of this
         * field. The distinct name keeps the iOS accessor unambiguous.
         */
        val descriptionText: String = "",
        val narrators: String = "",
        val year: Int? = null,
        val addedAt: Long? = null,
        val hasScanWarning: Boolean = false,
        val chapters: List<ChapterUiModel> = [],
        /** How far through the book, `0..1`, for the bar while in progress; null otherwise. Printed as [progressPercent]. */
        val progress: Float? = null,
        /** The percent to print or announce while in progress (`BookProgress.InProgress.percent`); null otherwise. */
        val progressPercent: Int? = null,
        val timeRemainingFormatted: String? = null,
        val genres: List<Genre> = [],
        val tags: List<Tag> = [],
        val allTags: List<Tag> = [],
        val moods: List<Mood> = [],
        val isLoadingTags: Boolean = false,
        val showShelfPicker: Boolean = false,
        val isAddingToShelf: Boolean = false,
        val shelfError: String? = null,
        val showCollectionPicker: Boolean = false,
        val isAddingToCollection: Boolean = false,
        val collectionError: String? = null,
        /** True while [BookDetailViewModel.deleteBook] is in flight — the confirm dialog goes busy. */
        val isDeletingBook: Boolean = false,
        /**
         * The typed refusal from the last delete attempt, or null. Held as an [AppError] rather
         * than a rendered string so the UI can name the blocking book from
         * [com.calypsan.listenup.api.error.BookError.FolderNotExclusive] instead of parsing a
         * sentence back apart.
         */
        val deleteError: AppError? = null,
        /**
         * Held for review in the admin inbox — hidden from every member until released. A held book
         * is **triage-only**: when true, every platform renders the triage layout — the
         * held section ("Held for review · Hidden from all members") with **Edit** and **Release**
         * — and no other action. [canPlay], [canDownload] and [showServerWarning] are already forced
         * false for it. Follows Room live; always false on a member's device.
         */
        val isHeld: Boolean = false,
        /** True while [BookDetailViewModel.releaseFromInbox] is in flight — the Release button goes busy. */
        val isReleasingFromInbox: Boolean = false,
        /**
         * Who cannot see this book — an admin's view only; null on a member's device, which cannot
         * know. Live: a share added or revoked updates it with no refresh. The visibility section
         * renders only [BookVisibility.Restricted] and [BookVisibility.Stranded]; for a held book
         * ([isHeld], [BookVisibility.Held]) the inbox's held section already says "Hidden from all
         * members", so the visibility section stays out of the triage layout.
         */
        val visibility: BookVisibility? = null,
        /**
         * True from [BookDetailViewModel.restoreToAllBooks] until the book stops being
         * [BookVisibility.Stranded]. Usually that is at once, because the local write puts the book
         * in All Books. When the book's library's All Books has not synced, the local write cannot,
         * so this stays true until the server's echo does. That is the honest thing to show.
         */
        val isRestoringToAllBooks: Boolean = false,
        val downloadStatus: BookDownloadStatus = BookDownloadStatus.NotDownloaded(""), // overwritten before emit; "" id never observed
        val isPlaybackAvailable: Boolean = true,
        val canPlay: Boolean = true,
        val canDownload: Boolean = false,
        val showServerWarning: Boolean = false,
        val isWaitingForWifi: Boolean = false,
        /** Where the reader is with the book. Live. */
        val readingStage: ReadingStage = ReadingStage.NotStarted,
        /**
         * The sections below the action unit, in order. Decided once per visit, at the first load, and never changed
         * while the page is open, even when [readingStage] changes. Platforms skip a section they have
         * nothing to show for (Readers, Ratings, Hardcover); Series and Chapters are already left out when absent.
         */
        val sectionOrder: List<BookDetailSection> = [],
        /** The primary button. Live. Disabled only when [PrimaryAction.UnavailableOffline]. */
        val primaryAction: PrimaryAction = PrimaryAction.Play,
        /** The chapter the saved position is in, while in progress; null otherwise. */
        val currentChapter: CurrentChapter? = null,
        /**
         * The collapsed chapter list of a book with no markers: five rows around [currentChapter], or the first five.
         * [chapters] stays the full list. A book with markers draws [groupedChapters]' preview.
         */
        val chapterPreview: List<ChapterUiModel> = [],
        /** [chapters] with their parts and books; null for a book with no markers, which draws [chapterPreview] as ever. */
        val groupedChapters: GroupedChapters? = null,
        /** Time left in milliseconds while in progress, for platforms to format in their own units; null otherwise. */
        val timeRemainingMs: Long? = null,
        /** When a finished book was read; null unless finished with a recorded finish time. */
        val finishedSpan: FinishedSpan? = null,
        /** The size of every audio file together, in bytes: what a download costs. */
        val downloadSizeBytes: Long = 0L,
        /** [hasScanWarning], for an admin only: members are never shown the scanner's flag. */
        val showScanWarning: Boolean = false,
    ) : BookDetailUiState {
        /** How many chapters the page says the book has: those with a number, so not the ones shown as a part's header. */
        val chapterCount: Int
            get() = if (groupedChapters == null) chapters.size else groupedChapters.rows.chapterCount

        /** A progress write (mark finished, mark not started, restart) is in flight: the three progress items wait. */
        val isChangingProgress: Boolean
            get() = isMarkingComplete || isDiscardingProgress || isRestarting

        /**
         * The sections a page shows, in the visit's stage order ([sectionOrder]). A held book is
         * triage-only: it keeps About, Chapters and Details, and its social sections (Ratings, Readers,
         * Hardcover) stay hidden. Every platform renders this list, never [sectionOrder] directly.
         */
        val shownSections: List<BookDetailSection>
            get() =
                if (isHeld) {
                    sectionOrder.filter { section ->
                        section == BookDetailSection.About ||
                            section == BookDetailSection.Chapters ||
                            section == BookDetailSection.Details
                    }
                } else {
                    sectionOrder
                }

        /**
         * How many description lines a phone shows before "Read more": four, whatever the reading stage.
         * Wide layouts show the synopsis whole; that is their layout's decision.
         */
        val aboutLineLimit: Int
            get() = ABOUT_LINES
    }

    /** Load failure (e.g. the book is not in the local library); carries the typed [error] to localize. */
    data class Error(
        val error: AppError,
    ) : BookDetailUiState
}

/**
 * Per-chapter row data for the book detail screen's chapter list. Pre-formatted
 * for direct display so the Composable layer does no formatting work.
 *
 * [isCurrent] marks the chapter the saved playback position currently sits in,
 * derived in the ViewModel from the position and each chapter's start time. It
 * drives the current-chapter highlight; it is `false` for every chapter when the
 * book has no meaningful progress.
 */
data class ChapterUiModel(
    val id: String,
    val title: String,
    val duration: String,
    val imageUrl: String?,
    val isCurrent: Boolean = false,
    /**
     * Where the chapter starts, in milliseconds. Carried alongside the formatted [duration]
     * because a list is not the only way to draw chapters: the web Book Detail lays them out
     * proportionally along the book, which needs the offsets themselves rather than text. The
     * mobile screens render [duration] and ignore these.
     */
    val startMs: Long = 0L,
    /** How long the chapter runs, in milliseconds. See [startMs]. */
    val durationMs: Long = 0L,
)

/**
 * One-shot navigation and side-effect events emitted by [BookDetailViewModel].
 *
 * Consumed once at the screen entry point via [BookDetailViewModel.navActions].
 */
sealed interface BookDetailNavAction {
    /**
     * Open the in-app document viewer for the given local file.
     *
     * @param localPath Absolute path to the cached document file on disk, as returned
     *   by [DocumentRepository.ensureLocal].
     */
    data class OpenDocumentViewer(
        val localPath: String,
    ) : BookDetailNavAction

    /**
     * Show a transient snackbar informing the user that a viewer is not yet available
     * for this document format.
     */
    data object ShowViewerComingSoon : BookDetailNavAction

    /**
     * The book was deleted from the server, folder and all — leave this screen.
     *
     * A one-shot event rather than a state flag because the row is about to disappear from Room
     * when the tombstone syncs, and a detail screen watching a book that no longer exists has
     * nothing honest left to render.
     */
    data object BookDeleted : BookDetailNavAction
}

/** Description lines on a phone before "Read more". */
private const val ABOUT_LINES = 4
