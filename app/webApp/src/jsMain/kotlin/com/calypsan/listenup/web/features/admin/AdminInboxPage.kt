package com.calypsan.listenup.web.features.admin

import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Breadcrumb
import com.calypsan.listenup.web.design.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.api.dto.scan.ScanIssue
import com.calypsan.listenup.api.dto.scan.ScanIssueReason
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.domain.model.InboxBookItem
import com.calypsan.listenup.client.presentation.admin.AdminInboxUiState
import com.calypsan.listenup.web.design.EmptyState
import com.calypsan.listenup.web.design.BulkAction
import com.calypsan.listenup.web.design.BulkBar
import com.calypsan.listenup.web.design.booksSelectedLabel
import com.calypsan.listenup.web.design.MenuAction
import com.calypsan.listenup.web.design.ActionsMenu
import com.calypsan.listenup.web.design.Checkbox
import com.calypsan.listenup.web.design.Cover
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.PageHeader
import com.calypsan.listenup.web.design.Panel
import com.calypsan.listenup.web.design.VirtualList
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.coverUrl
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import kotlin.time.Duration.Companion.milliseconds

/**
 * The inbox — what the scanner brought in and what it could not.
 *
 * Two halves that are independent by design, and the ViewModel is explicit that they are: books
 * held for review are things awaiting a decision, scan issues are things that went wrong and
 * produced no book at all. Either can be empty while the other has content, so neither is a
 * section of the other and the page says so only when both are empty.
 *
 * Pure in [state]; the store wiring lives one level up.
 *
 * **Releasing is public.** A released book joins the shared collection every member can see, and
 * that is not undone by pressing something else — so it asks first, exactly as both native clients
 * do. The scan-issue Dismiss does not ask: it hides a report, touches nothing on disk, and the
 * next scan that hits the same folder raises it again.
 */
@Composable
fun AdminInboxPage(
    state: AdminInboxUiState,
    onToggleBook: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onRelease: () -> Unit,
    onDismissIssue: (String) -> Unit,
    onClearError: () -> Unit,
    onClearReleaseResult: () -> Unit,
    onRetry: () -> Unit,
    onOpenAdmin: () -> Unit,
    onOpenBookEdit: (String) -> Unit,
    onOpenMatch: (String) -> Unit,
    /** Open a held book's page — its triage layout (spec §8): a row's press, not its checkbox. */
    onOpenBook: (String) -> Unit,
) {
    Div(attrs = { classes("inbox") }) {
        Breadcrumb(trail = listOf("Admin", "Inbox"), onNavigate = { onOpenAdmin() })

        PageHeader(title = "Inbox", subtitle = "Books that need a look before they join your library.")

        when (state) {
            AdminInboxUiState.Loading -> {
                Div(attrs = { classes("skel", "inbox-skel") })
            }

            is AdminInboxUiState.Error -> {
                EmptyState(title = "The inbox can't be shown", body = state.message) {
                    Button(kind = ButtonKind.Primary, onClick = { onRetry() }) { Text("Try again") }
                }
            }

            is AdminInboxUiState.Ready -> {
                ReadyContent(
                    state = state,
                    onToggleBook = onToggleBook,
                    onSelectAll = onSelectAll,
                    onClearSelection = onClearSelection,
                    onRelease = onRelease,
                    onDismissIssue = onDismissIssue,
                    onClearError = onClearError,
                    onClearReleaseResult = onClearReleaseResult,
                    onOpenBookEdit = onOpenBookEdit,
                    onOpenMatch = onOpenMatch,
                    onOpenBook = onOpenBook,
                )
            }
        }
    }
}

@Composable
private fun ReadyContent(
    state: AdminInboxUiState.Ready,
    onToggleBook: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onRelease: () -> Unit,
    onDismissIssue: (String) -> Unit,
    onClearError: () -> Unit,
    onClearReleaseResult: () -> Unit,
    onOpenBookEdit: (String) -> Unit,
    onOpenMatch: (String) -> Unit,
    onOpenBook: (String) -> Unit,
) {
    // Whether the release confirmation is up. View-local by nature: nothing has been asked of the
    // server yet, so there is nothing for the ViewModel to hold.
    var confirmingRelease by remember { mutableStateOf(false) }

    state.error?.let { message ->
        Notice(classes = "inbox-err", role = "alert", text = message, onDismiss = onClearError)
    }
    state.lastReleasedCount?.let { count ->
        Notice(
            classes = "inbox-note",
            // A receipt, not a failure: polite, so it never interrupts what is being read.
            role = "status",
            text = releaseReceipt(released = count, unreleased = state.lastUnreleasedCount),
            onDismiss = onClearReleaseResult,
        )
    }

    if (state.hasBooks) {
        WaitingForReview(state, onToggleBook, onSelectAll, onClearSelection, onOpenBookEdit, onOpenMatch, onOpenBook)
    }
    if (state.hasIssues) {
        NeedsAttention(state.scanIssues, onDismissIssue)
    }
    // Both halves absent is the good outcome, not a failure — say so rather than trailing off
    // after the heading and looking like the page failed to finish loading.
    if (state.isEmpty) {
        EmptyState(
            title = "Inbox empty",
            body = "Newly scanned books will appear here, and so will anything the scan could not make sense of.",
        )
    }

    if (state.hasSelection) {
        BulkBar(
            count = state.selectedCount,
            label = booksSelectedLabel(state.selectedCount),
            actions =
                listOf(
                    BulkAction(
                        label = if (state.isReleasing) "Releasing…" else "Release ${state.selectedCount}",
                        icon = WebIcon.Check,
                        onClick = { if (!state.isReleasing) confirmingRelease = true },
                    ),
                ),
            onClear = onClearSelection,
        )
    }

    ReleaseToEveryoneDialog(
        open = confirmingRelease,
        bookCount = state.selectedCount,
        onConfirm = {
            confirmingRelease = false
            onRelease()
        },
        onDismiss = { confirmingRelease = false },
    )
}

/** The books being held, and the selection that decides which of them go out. */
@Composable
private fun WaitingForReview(
    state: AdminInboxUiState.Ready,
    onToggleBook: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onOpenBookEdit: (String) -> Unit,
    onOpenMatch: (String) -> Unit,
    onOpenBook: (String) -> Unit,
) {
    Panel(
        title = "Waiting for review",
        trailing = {
            Button(
                kind = ButtonKind.Secondary,
                size = ButtonSize.Sm,
                onClick = { if (state.allSelected) onClearSelection() else onSelectAll() },
                attrs = {
                    classes("inbox-selall")
                },
            ) { Text(if (state.allSelected) "Deselect all" else "Select all") }
        },
    ) {
        // `books` is the hydrated projection and may lag `bookIds` until Room catches up, so
        // the count comes from the ids — the authoritative set — while the rows come from
        // whatever has hydrated. A row that has not arrived yet is simply not drawn.
        //
        // Windowed: a first scan can hold thousands of books, and only the rows near the viewport
        // are composed. The row (card, not its inner button) is the item, so the border and the
        // list's gap are part of the height the window counts by.
        VirtualList(
            items = state.books,
            key = { it.id },
            containerClass = "inbox-books",
            itemSelector = ".inbox-book-row",
            label = "Books waiting for review",
        ) { book ->
            InboxBookRow(
                book = book,
                selected = book.id in state.selectedBookIds,
                onToggle = { onToggleBook(book.id) },
                onOpen = { onOpenBook(book.id) },
                onEdit = { onOpenBookEdit(book.id) },
                onMatch = { onOpenMatch(book.id) },
            )
        }
    }
}

/**
 * One book waiting for review: its checkbox, the book itself, and what can be done about it alone.
 *
 * Three controls side by side, each meaning one thing. The checkbox selects (for the bulk Release);
 * pressing the book opens its page — the triage layout, where a single book is released, edited or
 * matched (spec §8: a held book opens "from the inbox or from search"); the menu is the shortcut.
 *
 * ⛔ Side by side, never nested. The book is a `<button>`, and a `<button>` cannot contain another
 * control — the markup is invalid and a screen reader loses the inner one. iOS's inbox row reaches
 * the identical arrangement: "a single row-spanning Button can't host a nested control, so the two
 * sit side by side."
 */
@Composable
private fun InboxBookRow(
    book: InboxBookItem,
    selected: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onMatch: () -> Unit,
) {
    Div(attrs = {
        classes("inbox-book-row")
        if (selected) classes("is-sel")
    }) {
        Div(attrs = { classes("inbox-book-sel") }) {
            Checkbox(checked = selected, indeterminate = false, label = "Select ${book.title}", onToggle = onToggle)
        }
        InboxBookButton(book, onOpen)
        ActionsMenu(
            items =
                listOf(
                    MenuAction("Edit details", WebIcon.Pencil, onEdit),
                    MenuAction("Match details", WebIcon.Sparkles, onMatch),
                ),
            label = "Actions for ${book.title}",
        )
    }
}

@Composable
private fun InboxBookButton(
    book: InboxBookItem,
    onOpen: () -> Unit,
) {
    Button(attrs = {
        classes("inbox-book")
        attr("type", VALUE_BUTTON)
        onClick { onOpen() }
    }) {
        Cover(
            title = book.title,
            imageUrl = coverUrl(book.id, book.coverHash, width = COVER_RUNG),
            size = COVER_SIZE,
            radius = COVER_RADIUS,
            decorative = true,
        )
        Div(attrs = { classes("inbox-book-t") }) {
            Span(attrs = {
                classes("inbox-book-title")
                // The line is clamped; the whole title is still one hover away.
                attr("title", book.title)
            }) { Text(book.title) }
            // No byline when the scan could not work out the author — that is one of the reasons the
            // book is sitting in here — but the line it would have taken is held, hidden from
            // assistive technology, so the row is as tall as any other (the list is windowed by
            // counting rows).
            val author = book.author?.takeIf { it.isNotBlank() }
            if (author != null) {
                Span(attrs = { classes("inbox-book-by") }) { Text(author) }
            } else {
                Span(attrs = {
                    classes("inbox-book-by-gap")
                    attr("aria-hidden", "true")
                }) { Text(NBSP) }
            }
        }
        Span(attrs = { classes("inbox-book-dur") }) {
            Text(DurationFormatter.hoursMinutes(book.durationMs.milliseconds))
        }
    }
}

private const val NBSP = "\u00A0"

/** The folders the scan walked but could not turn into a book. */
@Composable
private fun NeedsAttention(
    issues: List<ScanIssue>,
    onDismissIssue: (String) -> Unit,
) {
    Panel(title = "Needs attention") {
        P(attrs = { classes("inbox-hint") }) {
            Text("ListenUp walked these folders but couldn't make a book from them.")
        }
        Div(attrs = { classes("inbox-issues") }) {
            issues.forEach { issue ->
                key(issue.id) {
                    IssueRow(issue, onDismissIssue)
                }
            }
        }
    }
}

@Composable
private fun IssueRow(
    issue: ScanIssue,
    onDismissIssue: (String) -> Unit,
) {
    Div(attrs = { classes("inbox-issue") }) {
        Div(attrs = { classes("inbox-issue-t") }) {
            Span(attrs = { classes("inbox-issue-what") }) { Text(issue.reason.headline()) }
            // The path is what tells two issues apart, so it is the line under the headline
            // rather than a detail behind a disclosure.
            Span(attrs = { classes("inbox-issue-path") }) { Text(issue.rootRelPath) }
            Span(attrs = { classes("inbox-issue-fix") }) { Text(issue.reason.fixHint()) }
            // What the scan actually reported. Only some issues carry it, and it is the only part
            // of the row that is not written in advance.
            issue.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                Span(attrs = { classes("inbox-issue-detail") }) { Text(detail) }
            }
        }
        Button(
            kind = ButtonKind.Secondary,
            size = ButtonSize.Sm,
            onClick = { onDismissIssue(issue.id) },
            attrs = {
                classes("inbox-issue-x")
            },
        ) { Text("Dismiss") }
    }
}

/** A dismissible line above the content — a transient failure, or the receipt for a release. */
@Composable
private fun Notice(
    classes: String,
    role: String,
    text: String,
    onDismiss: () -> Unit,
) {
    Div(attrs = {
        classes(classes)
        attr("role", role)
    }) {
        Span(attrs = { classes("inbox-notice-t") }) { Text(text) }
        Button(attrs = {
            classes("inbox-notice-x")
            attr("type", VALUE_BUTTON)
            attr("aria-label", "Dismiss")
            onClick { onDismiss() }
        }) { Icon(WebIcon.X, size = TICK_ICON_SIZE) }
    }
}

/** What went wrong, in the reader's terms rather than the enum's. */
private fun ScanIssueReason.headline(): String =
    when (this) {
        ScanIssueReason.NO_RECOGNIZED_AUDIO -> "No audio in this folder"
        ScanIssueReason.FILE_UNREADABLE -> "A file here couldn't be read"
        ScanIssueReason.METADATA_PARSE_FAILED -> "The tags couldn't be read"
        ScanIssueReason.TITLE_INFERENCE_FAILED -> "No title could be worked out"
        ScanIssueReason.UNKNOWN -> "Something went wrong here"
    }

/**
 * What to do about it.
 *
 * Every reason has one, because an issue row that only names the problem leaves the reader with a
 * list of things that are wrong and no idea which of them they can fix.
 */
private fun ScanIssueReason.fixHint(): String =
    when (this) {
        ScanIssueReason.NO_RECOGNIZED_AUDIO -> "Add the audio files, or dismiss this if the folder isn't a book."
        ScanIssueReason.FILE_UNREADABLE -> "Check the file is still there and ListenUp has permission to read it."
        ScanIssueReason.METADATA_PARSE_FAILED -> "The audio is there, but its metadata is unreadable. Re-tagging usually fixes it."
        ScanIssueReason.TITLE_INFERENCE_FAILED -> "Name the folder after the book, or give the audio a title tag."
        ScanIssueReason.UNKNOWN -> "The scan couldn't say why. The details below are what it reported."
    }

/** Every button here is an action, never a form submit. */
private const val VALUE_BUTTON = "button"

private const val COVER_SIZE = 56

/** 2× the rendered width, so the derivative the server picks stays sharp on dense displays. */
private const val COVER_RUNG = 112

private const val COVER_RADIUS = 8

private const val TICK_ICON_SIZE = 16

/**
 * The receipt for a release in which [released] books left the inbox and [unreleased] stayed held:
 * the plain count when every book left, both counts when some could not be released — so a partial
 * release never reads as a complete one. Mirrors `admin.inbox_released_partial` in the shared catalog.
 */
private fun releaseReceipt(
    released: Int,
    unreleased: Int,
): String =
    when {
        unreleased > 0 -> "Released $released of ${released + unreleased} books. $unreleased couldn't be released."
        released == 1 -> "Released 1 book"
        else -> "Released $released books"
    }
