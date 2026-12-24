package com.calypsan.listenup.web.features.listeninghistory

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryDay
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.presentation.history.ListeningHistoryUiState
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.CrumbStep
import com.calypsan.listenup.web.design.EmptyState
import com.calypsan.listenup.web.design.PageHeader
import com.calypsan.listenup.web.design.PathCrumb
import com.calypsan.listenup.web.design.SkeletonRegion
import com.calypsan.listenup.web.design.focusAsLanding
import com.calypsan.listenup.web.features.match.TwoPaneWatch
import com.calypsan.listenup.web.nav.focusWithoutScroll
import kotlinx.browser.window
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement

/** Everything a history page can ask for. */
internal class HistoryActions(
    val onOpenHome: () -> Unit,
    val onOpenLibrary: () -> Unit,
    /** Opens a book's own page, from the trail above its history. */
    val onOpenBook: (bookId: String) -> Unit,
    /** Opens everything heard of one book. */
    val onOpenBookHistory: (bookId: String) -> Unit,
    val onRetry: () -> Unit,
    val onOpenSitting: (key: String) -> Unit,
    val onCloseSitting: () -> Unit,
    val onPlayFrom: (HistoryPlace) -> Unit,
)

/**
 * What the listener heard, day by day: of every book, or of [bookId] alone.
 *
 * A sitting opens in a column beside the list from [WIDE_QUERY], and in a sheet over it below that. [landsOnDay] opens
 * the list at the state's own `openDay`; it is false on Back, which returns to where the reader was instead.
 */
@Composable
internal fun HistoryPage(
    state: ListeningHistoryUiState,
    bookId: String?,
    actions: HistoryActions,
    memory: HistoryListMemory,
    landsOnDay: Boolean,
) {
    var root by remember { mutableStateOf<HTMLElement?>(null) }
    var isWide by remember { mutableStateOf(window.matchMedia(WIDE_QUERY).matches) }
    TwoPaneWatch(root, useTwoPane = { isWide = it }, twoPaneQuery = WIDE_QUERY)

    Div(attrs = {
        classes("hl-page")
        ref { element ->
            root = element
            onDispose { root = null }
        }
    }) {
        if (bookId == null) {
            PathCrumb("Breadcrumb", [CrumbStep("Home", actions.onOpenHome)], HistoryWords.TITLE)
            PageHeader(title = HistoryWords.TITLE)
        } else {
            BookHistoryHeader(state, bookId, actions)
        }
        when (state) {
            ListeningHistoryUiState.Loading -> {
                SkeletonRegion(HistoryWords.LOADING) { HistorySkeleton(isOneBook = bookId != null) }
            }

            ListeningHistoryUiState.Empty -> {
                EmptyState(title = HistoryWords.EMPTY) {
                    Button(ButtonKind.Secondary, onClick = actions.onOpenLibrary) { Text(HistoryWords.GO_TO_LIBRARY) }
                }
            }

            ListeningHistoryUiState.Error -> {
                EmptyState(title = HistoryWords.COULDNT_LOAD) {
                    Button(ButtonKind.Secondary, onClick = actions.onRetry) { Text(HistoryWords.TRY_AGAIN) }
                }
            }

            is ListeningHistoryUiState.Ready -> {
                ReadyHistory(state, bookId != null, isWide, actions, memory, landsOnDay)
            }
        }
    }
}

/** "Library › The Long Orbit › Your listening", and what all of it adds up to. */
@Composable
private fun BookHistoryHeader(
    state: ListeningHistoryUiState,
    bookId: String,
    actions: HistoryActions,
) {
    val ready = state as? ListeningHistoryUiState.Ready
    val title = remember(ready?.days) { ready?.days?.let(::bookTitle) }
    PathCrumb(
        label = "Breadcrumb",
        steps =
            [
                CrumbStep("Library", actions.onOpenLibrary),
                CrumbStep(title ?: "Book") { actions.onOpenBook(bookId) },
            ],
        current = HistoryWords.YOUR_LISTENING,
    )
    PageHeader(
        title = HistoryWords.YOUR_LISTENING,
        subtitle = ready?.let { listOfNotNull(title, HistoryWords.totals(it.totals)).joinToString(" · ") },
    )
}

private fun bookTitle(days: List<HistoryDay>): String? =
    days.firstOrNull()?.let { it.sittings + it.brief }?.firstNotNullOfOrNull {
        (it.book as? HistoryBook.InLibrary)?.title
    }

@Composable
private fun ReadyHistory(
    state: ListeningHistoryUiState.Ready,
    isOneBook: Boolean,
    isWide: Boolean,
    actions: HistoryActions,
    memory: HistoryListMemory,
    landsOnDay: Boolean,
) {
    val clock = remember(state.today, state.timeZone) { HistoryClock(state.today, state.timeZone) }
    val opened = state.opened
    val focus = remember { DetailFocus() }
    val close = {
        focus.returnsToRow = true
        actions.onCloseSitting()
    }
    val rows =
        RowContext(
            clock = clock,
            isOneBook = isOneBook,
            openKey = opened?.sitting?.key,
            hasColumn = isWide,
            onPress = { key, row ->
                if (isWide && opened?.sitting?.key == key) {
                    actions.onCloseSitting()
                } else {
                    focus.row = row
                    focus.movesToDetail = true
                    actions.onOpenSitting(key)
                }
            },
        )
    Div(attrs = {
        classes("hl-cols")
        if (isWide && opened != null) classes("has-side")
    }) {
        HistoryDays(state, rows, memory, landsOnDay)
        if (opened != null) {
            val date = remember(opened, state.days) { dateOf(opened.sitting.key, state.days) } ?: state.today
            val openBookHistory = actions.onOpenBookHistory.takeUnless { isOneBook }
            if (isWide) {
                SittingColumn(
                    detail = opened,
                    date = date,
                    clock = clock,
                    actions = DetailActions(actions.onPlayFrom, openBookHistory, close),
                    onHeading = { focus.heading = it },
                )
            } else {
                SittingSheet(
                    detail = opened,
                    date = date,
                    clock = clock,
                    actions =
                        DetailActions(
                            // Played, the sheet has done its work, and the toast's Undo is on the page beneath it.
                            onPlayFrom = { place ->
                                actions.onPlayFrom(place)
                                actions.onCloseSitting()
                            },
                            onOpenBookHistory = openBookHistory,
                            onClose = actions.onCloseSitting,
                        ),
                )
            }
        }
    }
    // The sheet is a modal dialog, which places focus itself. The column is not, so focus is moved here.
    LaunchedEffect(opened?.sitting?.key, isWide) {
        if (isWide) focus.follow(isOpen = opened != null)
    }
}

/** Where focus goes as sittings open and close in the column: into the sitting, and back to the row that opened it. */
private class DetailFocus {
    var row: HTMLElement? = null
    var heading: HTMLElement? = null
    var movesToDetail = false
    var returnsToRow = false

    fun follow(isOpen: Boolean) {
        if (isOpen) {
            // Only for a press: a sitting that sync has just redrawn takes no focus.
            if (movesToDetail) heading?.let(::focusWithoutScroll)
        } else if (returnsToRow) {
            row?.takeIf { it.isConnected }?.let(::focusAsLanding)
        }
        movesToDetail = false
        returnsToRow = false
    }
}

/** The day a sitting is listed under. */
private fun dateOf(
    key: String,
    days: List<HistoryDay>,
): String? = days.firstOrNull { day -> (day.sittings + day.brief).any { it.key == key } }?.date

/** From here a sitting opens beside the list. */
private const val WIDE_QUERY = "(min-width: 1024px)"
