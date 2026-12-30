package com.calypsan.listenup.web.features.seriesdetail

import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.calypsan.listenup.client.domain.model.BookContributor
import com.calypsan.listenup.web.design.AppLink
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesResumeUi
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesEvent
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesUiState
import com.calypsan.listenup.web.features.seriesedit.AddSubSeriesDialogs
import com.calypsan.listenup.web.design.LoadingState
import com.calypsan.listenup.web.design.EmptyState
import com.calypsan.listenup.web.design.Cover
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.PageHeader
import com.calypsan.listenup.web.design.Panel
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.coverUrl
import com.calypsan.listenup.web.motion.staggerChildrenOnArrival
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import com.calypsan.listenup.web.motion.seriesHeroKey

/**
 * Series Detail — a series in reading order, over the shared
 * [com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailViewModel]'s state.
 *
 * Pure in [state], the same split [com.calypsan.listenup.web.features.bookdetail.BookDetailPage]
 * and [com.calypsan.listenup.web.features.contributordetail.ContributorDetailPage] make: the store
 * wiring lives one level up, so this page renders what the ViewModel gives it and fetches nothing.
 *
 * **The order is the page.** A series is a sequence, so the books render as ordered rows carrying
 * their position, not as a grid that reflows into a different "third book" at every width — the
 * same reasoning `.shelf-books` already applies to a shelf.
 *
 * ⛔ **The hero cover is the first book's, not [SeriesDetailUiState.Ready.coverPath].** That field
 * is a *server filesystem path*, and the ViewModel collapses three sources into it (a local file,
 * the series' own artwork, the first book's cover) with no way left to tell which one won — so a
 * browser, which needs a URL, cannot address it. `/api/v1/series/{id}/cover` would be addressable
 * but 404s for every series whose artwork was never set, which is most of them, and
 * [Cover] falls back to a gradient rather than to a second URL. The first book's cover is a real
 * URL that always resolves, and it is the same image the ViewModel's own last-resort branch picks.
 *
 */
@Composable
fun SeriesDetailPage(
    state: SeriesDetailUiState,
    onOpenLibrary: () -> Unit,
    onOpenBook: (String) -> Unit,
    onPlayBook: (String) -> Unit,
    onPlayPart: (entryId: String) -> Unit,
    onEdit: () -> Unit,
    onOpenSeries: (String) -> Unit,
    onToggleSection: (String) -> Unit,
    onChooseOrder: (SeriesOrderChoiceUi) -> Unit,
    onToggleNotInOrder: () -> Unit,
    onOpenNewOrder: () -> Unit,
    onCreateOrder: (name: String) -> Unit,
    onClearNewOrderError: () -> Unit,
    onDismissNewOrder: () -> Unit,
    /** Open the editor of one order, named with the series it was made for. */
    onEditOrder: (orderId: String, seriesId: String) -> Unit,
    /** Each new value moves keyboard focus to the order button: where Undo leaves the reader. */
    orderFocusRequest: Int = 0,
    addSubSeries: AddSubSeriesUiState = AddSubSeriesUiState.Closed(),
    onAddSubSeriesEvent: (AddSubSeriesEvent) -> Unit,
    onOpenContributor: (String) -> Unit,
) {
    Div(attrs = { classes("sd") }) {
        // Renders in every state, including the ones with no series: a page that cannot show what
        // you asked for must still show the way out of it. On a sub-series it is the series' path.
        SeriesPathCrumb(
            ancestors = (state as? SeriesDetailUiState.Ready)?.ancestors.orEmpty(),
            current = crumb(state),
            onOpenLibrary = onOpenLibrary,
            onOpenSeries = onOpenSeries,
        )

        when (state) {
            is SeriesDetailUiState.Ready -> {
                ReadyContent(
                    state,
                    SeriesPageActions(
                        onOpenBook,
                        onPlayBook,
                        onPlayPart,
                        onEdit,
                        onOpenSeries,
                        onToggleSection,
                        onChooseOrder,
                        onToggleNotInOrder,
                        onOpenNewOrder,
                        onCreateOrder,
                        onClearNewOrderError,
                        onDismissNewOrder,
                        onEditOrder,
                        onAddSubSeriesEvent,
                        onOpenContributor,
                    ),
                    orderFocusRequest,
                )
                AddSubSeriesDialogs(addSubSeries, onAddSubSeriesEvent)
            }

            is SeriesDetailUiState.Error -> {
                PageHeader(title = crumb(state))
                WayBack(
                    heading = "This series can't be shown",
                    body = state.message,
                    onOpenLibrary = onOpenLibrary,
                )
            }

            SeriesDetailUiState.Loading, SeriesDetailUiState.Idle -> {
                PageHeader(title = crumb(state), pending = true)
                LoadingState()
            }
        }
    }
}

private fun crumb(state: SeriesDetailUiState): String =
    if (state is SeriesDetailUiState.Ready) state.seriesName else "Series"

/**
 * The shape every non-Ready state takes: what happened, in plain words, and the one honest
 * destination left. Library rather than a series list — web has no series index to go back to.
 */
@Composable
private fun WayBack(
    heading: String,
    body: String,
    onOpenLibrary: () -> Unit,
) {
    EmptyState(title = heading, body = body) {
        Button(kind = ButtonKind.Primary, onClick = { onOpenLibrary() }) {
            Text("Back to Library")
        }
    }
}

/** What the reader can do on a loaded series page, gathered so the sections take one parameter. */
internal class SeriesPageActions(
    val onOpenBook: (String) -> Unit,
    val onPlayBook: (String) -> Unit,
    val onPlayPart: (entryId: String) -> Unit,
    val onEdit: () -> Unit,
    val onOpenSeries: (String) -> Unit,
    val onToggleSection: (String) -> Unit,
    val onChooseOrder: (SeriesOrderChoiceUi) -> Unit,
    val onToggleNotInOrder: () -> Unit,
    val onOpenNewOrder: () -> Unit,
    val onCreateOrder: (name: String) -> Unit,
    val onClearNewOrderError: () -> Unit,
    val onDismissNewOrder: () -> Unit,
    val onEditOrder: (orderId: String, seriesId: String) -> Unit,
    val onAddSubSeriesEvent: (AddSubSeriesEvent) -> Unit,
    val onOpenContributor: (String) -> Unit,
)

@Composable
private fun ReadyContent(
    state: SeriesDetailUiState.Ready,
    actions: SeriesPageActions,
    orderFocusRequest: Int,
) {
    Hero(state, actions)

    val description = state.seriesDescription
    if (!description.isNullOrBlank()) {
        Panel(title = "About") {
            Div(attrs = { classes("sd-desc") }) { P { Text(description) } }
        }
    }

    // An editor gets the panel on a flat series too: its tile is how a hierarchy starts.
    if (state.childSeries.isNotEmpty() || state.canEditMetadata) SubSeriesPanel(state, actions)

    val orderButton: @Composable () -> Unit = { SeriesOrderButton(state, actions, orderFocusRequest) }
    // en.json's series.books
    Panel(
        title = "Books",
        trailing = { CountBadge(state.books.size) },
        toolbar = orderButton.takeIf { state.offersOrders || state.canMakeOrders },
    ) {
        JustLookingNote(state, actions)
        if (state.offersOrders) SeriesOrderSource(state, actions.onOpenSeries)
        state.nudge?.let { nudge -> NewBooksNote(nudge) { actions.onEditOrder(nudge.orderId, state.seriesId) } }
        when (val list = state.order.list) {
            SeriesOrderList.Sections -> SectionedBooks(state, actions)
            is SeriesOrderList.ByPublication -> PublicationBooks(state, list, actions.onOpenBook)
            is SeriesOrderList.Numbered -> OrderedBooks(state, list, actions)
        }
    }
    NewOrderDialog(state, actions)
}

/** Series order: each sub-series' group in turn, or a flat page's one section, which needs no heading. */
@Composable
private fun SectionedBooks(
    state: SeriesDetailUiState.Ready,
    actions: SeriesPageActions,
) {
    if (state.isGrouped) {
        GroupedBooks(state, actions)
        return
    }
    Div(attrs = {
        classes("sd-books")
        staggerChildrenOnArrival()
    }) {
        state.books.forEach { book ->
            key(book.id.value) {
                SeriesBookRow(
                    book = book,
                    seriesId = state.seriesId,
                    progress = state.progressOf(book),
                    onOpen = { actions.onOpenBook(book.id.value) },
                )
            }
        }
    }
}

@Composable
private fun Hero(
    state: SeriesDetailUiState.Ready,
    actions: SeriesPageActions,
) {
    Div(attrs = { classes("sd-head") }) {
        val first = state.books.firstOrNull()
        Cover(
            title = state.seriesName,
            imageUrl = first?.let { coverUrl(it.id.value, it.coverHash, COVER_RUNG) },
            size = COVER_SIZE,
            radius = COVER_RADIUS,
            heroKey = seriesHeroKey(state.seriesId),
            decorative = true,
        )
        Div(attrs = { classes("sd-tblock") }) {
            PageHeader(title = state.seriesName, display = true)

            AuthorLine(state.seriesAuthors, actions.onOpenContributor)

            Div(attrs = { classes("sd-stats") }) {
                // A parent counts its sub-series too: "4 series · 23 books" (en.json's series.count_books).
                val books =
                    if (state.isGrouped) {
                        seriesAndBookCount(state.childSeries.size, state.books.size)
                    } else {
                        seriesBookCount(state.books.size)
                    }
                StatPill(WebIcon.Book, books)
                // "of audio" — never "listened", the same distinction the contributor hero draws:
                // this is the series' total duration, not a record of what anyone has heard.
                StatPill(WebIcon.Clock, "${state.formatTotalDuration()} of audio")
                // Only when there is something finished to report. "0 finished" on a series nobody
                // has started is a statistic the page invented about a reader who did nothing.
                if (state.finishedCount > 0) {
                    StatPill(WebIcon.Check, "${state.finishedCount} finished")
                }
            }

            ResumeAction(state, actions)
        }

        // Icon-only, so the accessible name is the attribute rather than the content — the same
        // shape Book Detail and Contributor Detail use, for the same reason: a hero has no room
        // for a verb. Offered only to a reader who may edit metadata.
        if (state.canEditMetadata) {
            Button(
                kind = ButtonKind.Icon,
                size = ButtonSize.Lg,
                onClick = { actions.onEdit() },
                label = "Edit series",
                attrs = {
                    classes("sd-edit")
                },
            ) { Icon(WebIcon.Pencil) }
        }
    }
}

/**
 * Where the reader picks the series back up. `resumeTarget` is the ViewModel's word on it — the
 * first in-progress book, else the first unstarted one, and null once the whole series is finished.
 * A finished series gets no button rather than one that restarts book one, which is a decision the
 * reader did not make.
 *
 * A flat series says which book: "Continue Book 3" / "Start Book 1" (en.json's `series.continue_book`
 * and `series.start_book`). On a parent page "Book 3" alone is ambiguous across four series, so the
 * button names the book — "Continue The Hero of Ages", or "Start The Final Empire" on a series not
 * yet begun (`series.continue_title` / `series.start_title`) — and says where it sits underneath
 * (`series.continue_where`). So does any page in a reading order someone made, flat ones included, since "Book 3" would
 * sit beside that order's own numbers: over "Ultimate Read Order · Book 8", or the book's place in its series once
 * Continue has moved on to the books outside the order. Start or Continue is the ViewModel's word on every page —
 * [com.calypsan.listenup.client.presentation.seriesdetail.SeriesResumeUi.hasStarted] — so a series
 * with Book 1 finished continues Book 2, the same as Android and iOS. A part of a book is named and played as itself.
 */
@Composable
private fun ResumeAction(
    state: SeriesDetailUiState.Ready,
    actions: SeriesPageActions,
) {
    val target = state.resumeTarget ?: return
    val verb = if (state.resumeBook?.hasStarted == true) "Continue" else "Start"
    val named = state.resumeBook?.takeIf { state.isGrouped || state.order.list is SeriesOrderList.Numbered }
    val label =
        if (named != null) {
            "$verb ${named.title}"
        } else {
            val index = state.books.indexOfFirst { it.id == target }
            val position = state.books.getOrNull(index)?.seriesSequenceLabel ?: (index + 1).toString()
            "$verb Book $position"
        }
    Div(attrs = { classes("sd-actions") }) {
        val part = state.resumeBook?.part
        Button(
            kind = ButtonKind.Primary,
            onClick = { if (part != null) actions.onPlayPart(part.entryId) else actions.onPlayBook(target.value) },
        ) {
            Icon(WebIcon.Play, size = PLAY_ICON_SIZE)
            Text(label)
        }
        if (named != null) {
            Span(attrs = { classes("sd-resume-where") }) {
                Text(resumePlace(named, state.order.list))
            }
        }
    }
}

/**
 * Where the resumed book sits: its place in the order the page follows, else in its series. A part's is "Ultimate Read
 * Order · 17 of 28", since it is not the 17th book of anything.
 */
private fun resumePlace(
    resume: SeriesResumeUi,
    list: SeriesOrderList,
): String {
    val order = resume.order
    return when {
        order == null -> resume.sequence?.let { bookOfSeries(resume.seriesName, it) } ?: resume.seriesName
        resume.part != null && list is SeriesOrderList.Numbered -> "${order.name} · ${order.number} of ${list.total}"
        else -> bookOfSeries(order.name, order.number.toString())
    }
}

@Composable
private fun StatPill(
    icon: WebIcon,
    label: String,
) {
    Span(attrs = { classes("sd-stat") }) {
        Icon(icon, size = STAT_ICON_SIZE)
        Span(attrs = { classes("sd-stat-label") }) { Text(label) }
    }
}

@Composable
internal fun CountBadge(count: Int) {
    Span(attrs = { classes("sd-count-badge") }) { Text(count.toString()) }
}

/**
 * Every author across the series, as the ViewModel deduped them — a multi-author series (Wheel of
 * Time) or an anthology names all of them, not just whoever wrote book one. Each name links to its
 * contributor page, as on Android, iOS and Now Playing; the commas between them stay text. No line
 * at all when no book in the series names an author.
 */
@Composable
private fun AuthorLine(
    authors: List<BookContributor>,
    onOpenContributor: (String) -> Unit,
) {
    if (authors.isEmpty()) return
    Div(attrs = { classes("sd-by") }) {
        authors.forEachIndexed { index, author ->
            key(author.id) {
                if (index > 0) Text(", ")
                AppLink(
                    href = Routes.Contributor.detail(author.id).toUrl(),
                    onOpen = { onOpenContributor(author.id) },
                ) { Text(author.name) }
            }
        }
    }
}

/** The hero is the largest cover this page shows, so it asks for its own rung. See `coverUrl`. */
private const val COVER_RUNG = 600

private const val COVER_SIZE = 180

private const val COVER_RADIUS = 18

private const val PLAY_ICON_SIZE = 17

private const val STAT_ICON_SIZE = 17
