package com.calypsan.listenup.web.features.home

import com.calypsan.listenup.web.features.narration.AiNarrationWords
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.model.ContinueListeningItem
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.domain.model.UpNextCard
import com.calypsan.listenup.client.presentation.home.HomeConnectivity
import com.calypsan.listenup.client.presentation.home.HomeStatsUiState
import com.calypsan.listenup.client.presentation.home.HomeUiState
import com.calypsan.listenup.client.presentation.home.WeekChartColumn
import com.calypsan.listenup.client.presentation.home.genreShareBars
import com.calypsan.listenup.client.presentation.home.needsConnection
import com.calypsan.listenup.client.presentation.home.upNextPlaces
import com.calypsan.listenup.client.presentation.home.weekChartColumns
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Cover
import com.calypsan.listenup.web.design.EmptyState
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.LinkButton
import com.calypsan.listenup.web.design.ProgressBar
import com.calypsan.listenup.web.design.ProgressLook
import com.calypsan.listenup.web.design.RestrictedMarker
import com.calypsan.listenup.web.design.UnderHeading
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.coverUrl
import com.calypsan.listenup.web.features.books.BookSelection
import com.calypsan.listenup.web.features.books.press
import com.calypsan.listenup.web.features.listeninghistory.HistoryWords
import com.calypsan.listenup.web.features.listeninghistory.SpokenHistory
import com.calypsan.listenup.web.features.listeninghistory.weekdayName
import com.calypsan.listenup.web.features.shelf.ShelfCard
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.H2
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Section
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.jetbrains.compose.web.dom.Button as DomButton
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import com.calypsan.listenup.web.design.SkeletonRegion

/** The last bar's label, sharedUI's `home_today` verbatim: the others keep their weekday letter. */
private const val TODAY_LABEL = "Today"

/** The caps: desktop one row of up to six; the phone CSS shows the first four. */
internal const val CONTINUE_LISTENING_CAP = 6

/** How many of those the phone CSS shows. Up next leaves a place for a book in progress among them, on every width. */
private const val PHONE_CARDS = 4

/** The cover rung a card asks the server for, in px. */
private const val CARD_COVER_RUNG = 168

private const val PERCENT = 100

private const val STREAK_ICON_SIZE = 16

private const val UP_NEXT_ICON_SIZE = 14

private const val SKELETON_SHELVES = 2

private const val ARIA_LABEL = "aria-label"

/** A section's own heading is an H2, so anything headed inside it is an H3. */
internal const val SECTION_HEADING_LEVEL = 2

/**
 * "Continue listening": the next book in each reading order the reader follows, then every book in progress, the loaded
 * one first, with its header link. Absent when there are none of either.
 */
@Composable
internal fun ContinueListeningSection(
    state: HomeUiState.Ready,
    isWide: Boolean,
    actions: HomeActions,
    selection: BookSelection?,
) {
    Section(attrs = {
        classes("home-section", "home-listening")
        attr("aria-labelledby", "home-listening-h")
    }) {
        Div(attrs = { classes("home-section-row") }) {
            H2(attrs = {
                id("home-listening-h")
                classes("home-section-h", "home-listening-h")
            }) { Text(HomeWords.CONTINUE_LISTENING) }
            Div(attrs = { classes("home-section-actions") }) {
                // The way into selection on web: a pointer has no long-press. Hidden while selecting — the bulk
                // bar's Done ends it.
                if (selection != null && !selection.isSelecting) {
                    Button(kind = ButtonKind.Secondary, onClick = selection.onStart) { Text(HomeWords.SELECT) }
                }
                LinkButton(label = "In Library →", onClick = actions.onOpenInProgress)
            }
        }
        Div(attrs = { classes("home-continue") }) {
            val inProgress = state.continueListening
            val upNext =
                state.upNext.take(upNextPlaces(PHONE_CARDS, upNext = state.upNext.size, inProgress = inProgress.size))
            upNext.forEach { card ->
                key(card.orderId) { UpNextHomeCard(card, state.connectivity, actions.onOpenBook, selection) }
            }
            inProgress.take(CONTINUE_LISTENING_CAP - upNext.size).forEach { item ->
                key(item.bookId) { HomeCard(item, isWide, state.connectivity, actions.onOpenBook, selection) }
            }
        }
    }
}

/**
 * A Home card: square art with the coral line on its bottom edge and the lock, then title, author, "Read by …"
 * on wide pages, and the time left. A book left in one of its stories is that story's card, and says "from" the book. One `aria-label` names it; the line is `aria-hidden`.
 *
 * A [ContinueListeningItem.Loading] keeps its place as a skeleton of the SAME size rather than being dropped: its
 * position row has already arrived, so the book is genuinely coming, and hiding it would shrink the row and then grow
 * it again mid-sync.
 */
@Composable
private fun HomeCard(
    item: ContinueListeningItem,
    isWide: Boolean,
    connectivity: HomeConnectivity,
    onOpenBook: (String) -> Unit,
    selection: BookSelection?,
) {
    when (item) {
        is ContinueListeningItem.Loading -> {
            Div(attrs = { classes("home-card", "is-loading") }) {
                Div(attrs = { classes("skel", "home-card-cover-skel") })
                Div(attrs = { classes("skel", "home-skel-line") })
            }
        }

        is ContinueListeningItem.Ready -> {
            ReadyCard(item.book, isWide, item.book.needsConnection(connectivity), onOpenBook, selection)
        }
    }
}

@Composable
private fun ReadyCard(
    book: ContinueListeningBook,
    isWide: Boolean,
    needsConnection: Boolean,
    onOpenBook: (String) -> Unit,
    selection: BookSelection?,
) {
    HomeBookCard(
        bookId = book.bookId,
        label = homeCardLabel(book, withNarrator = isWide, needsConnection = needsConnection),
        isDimmed = needsConnection,
        onOpenBook = onOpenBook,
        selection = selection,
    ) {
        CardCover(book.bookId, book.title, book.coverHash) {
            ProgressBar(
                value = book.shownProgress,
                look = ProgressLook.Overlay,
                decorative = true,
            )
        }
        Span(attrs = { classes("home-card-t") }) { Text(book.shownTitle) }
        val byline = book.fromLine() ?: book.authorNames
        if (byline.isNotBlank()) Span(attrs = { classes("home-card-a") }) { Text(byline) }
        if (isWide) {
            AiNarrationWords.narratorLine(book.narratorNames, book.narratedByAi)?.let { line ->
                Span(attrs = { classes("home-card-n") }) { Text(line) }
            }
        }
        if (needsConnection) {
            NeedsConnection()
        } else {
            Span(attrs = { classes("home-card-sub") }) { Text(timeLeftText(book.shownRemainingMs)) }
        }
    }
}

/**
 * What is next in a reading order the reader follows: "Up next · 8 of 12", then the book and the order's name, or the
 * story and the book it is from. A story left halfway shows how far it was heard, as a book in progress does.
 */
@Composable
private fun UpNextHomeCard(
    card: UpNextCard,
    connectivity: HomeConnectivity,
    onOpenBook: (String) -> Unit,
    selection: BookSelection?,
) {
    val needsConnection = card.needsConnection(connectivity)
    val progress = card.inProgress
    val timeLeft = progress?.let { timeLeftText(it.remainingMs) }
    HomeBookCard(
        bookId = card.bookId,
        label =
            listOfNotNull(
                HomeWords.upNextLabel(card),
                progress?.let { "${it.percent}% listened" },
                if (needsConnection) HomeWords.NEEDS_CONNECTION_A11Y else timeLeft,
            ).joinToString(", "),
        isDimmed = needsConnection,
        onOpenBook = onOpenBook,
        selection = selection,
    ) {
        CardCover(card.bookId, card.title, card.coverHash) {
            progress?.let { ProgressBar(value = it.fraction, look = ProgressLook.Overlay, decorative = true) }
        }
        Span(attrs = { classes("home-up-next") }) {
            Icon(WebIcon.ListOrdered, size = UP_NEXT_ICON_SIZE)
            Span { Text(HomeWords.upNextPlace(card.number, card.total)) }
        }
        Span(attrs = { classes("home-card-t") }) { Text(card.part?.name ?: card.title) }
        Span(attrs = { classes("home-card-a") }) {
            Text(card.part?.let { HomeWords.from(part = it.name, book = card.title) } ?: card.orderName)
        }
        if (needsConnection) {
            NeedsConnection()
        } else if (timeLeft != null) {
            Span(attrs = { classes("home-card-sub") }) { Text(timeLeft) }
        }
    }
}

@Composable
private fun NeedsConnection() {
    Span(attrs = { classes("home-card-n") }) { Text(HomeWords.NEEDS_CONNECTION) }
}

/** The shell of a Home card: one control named [label], which opens its book, or picks it while selecting. */
@Composable
private fun HomeBookCard(
    bookId: String,
    label: String,
    isDimmed: Boolean,
    onOpenBook: (String) -> Unit,
    selection: BookSelection?,
    content: @Composable () -> Unit,
) {
    val selecting = selection?.isSelecting == true
    val isSelected = selection?.isSelected(bookId) == true
    // While selecting, a press picks instead of opening — one gesture, two jobs, decided by the mode, exactly as the
    // library grid does it.
    val press = { selection.press(bookId) { onOpenBook(bookId) } }
    Div(attrs = {
        classes("home-card")
        if (isSelected) classes("is-sel")
        if (isDimmed) classes("is-dim")
        tabIndex(0)
        attr("role", if (selecting) "checkbox" else "button")
        if (selecting) attr("aria-checked", isSelected.toString())
        attr(ARIA_LABEL, label)
        onKeyDown { event ->
            if (event.key == "Enter" || event.key == " ") {
                event.preventDefault()
                press()
            }
        }
        onClick { press() }
    }) { content() }
}

/** A card's square art, with the lock over it and whatever else [overlay] adds. */
@Composable
private fun CardCover(
    bookId: String,
    title: String,
    coverHash: String?,
    overlay: @Composable () -> Unit = {},
) {
    Cover(
        title = title,
        imageUrl = coverUrl(bookId, coverHash, width = CARD_COVER_RUNG),
        size = null,
        decorative = true,
        overlay = {
            RestrictedMarker(bookId)
            overlay()
        },
    )
}

/** Under a story's name: the book it is from. Null for a book. */
private fun ContinueListeningBook.fromLine(): String? = part?.let { HomeWords.from(part = it.part.name, book = title) }

/** "18h 40m left" — Library's wording on every card, whatever its length (no "Almost done"). */
internal fun timeLeftText(remainingMs: Long): String =
    "${DurationFormatter.hoursMinutes(remainingMs.milliseconds)} left"

/**
 * "Babel, by R. F. Kuang, 11% listened, 18h 40m left"; wide pages add ", read by …". A card that [needsConnection] ends
 * "not downloaded, needs a connection" instead. A story says the book it is from in the author's place.
 */
internal fun homeCardLabel(
    book: ContinueListeningBook,
    withNarrator: Boolean,
    needsConnection: Boolean = false,
): String =
    listOfNotNull(
        book.shownTitle,
        book.fromLine() ?: book.authorNames.takeIf { it.isNotBlank() }?.let { "by $it" },
        if (withNarrator) AiNarrationWords.narratorPart(book.narratorNames, book.narratedByAi) else null,
        "${book.shownPercent}% listened",
        if (needsConnection) HomeWords.NEEDS_CONNECTION_A11Y else timeLeftText(book.shownRemainingMs),
    ).joinToString(", ")

/**
 * "Your last 7 days": one card with its heading inside. Loading is a skeleton of the data's size, a new
 * listener gets a one-line invitation, and a failure says so with **Try again**.
 */
@Composable
internal fun LastSevenDays(
    stats: HomeStatsUiState,
    actions: HomeActions,
) {
    Section(attrs = {
        classes("home-stats-card")
        attr("aria-labelledby", "home-stats-h")
    }) {
        H2(attrs = {
            id("home-stats-h")
            classes("home-stats-h")
        }) { Text(HomeWords.YOUR_LAST_7_DAYS) }
        UnderHeading(level = SECTION_HEADING_LEVEL) {
            when (stats) {
                is HomeStatsUiState.Loading -> {
                    SkeletonRegion { Div(attrs = { classes("skel", "home-stats-skel") }) }
                }

                is HomeStatsUiState.Empty -> {
                    // A one-line invitation, never a zeroed week.
                    P(attrs = { classes("home-stats-invite") }) { Text(HomeWords.STATS_INVITATION_BODY) }
                }

                is HomeStatsUiState.Error -> {
                    StatsError(stats, actions.onRetryStats)
                }

                is HomeStatsUiState.Data -> {
                    StatsBody(stats, actions)
                }
            }
        }
    }
}

@Composable
private fun StatsError(
    stats: HomeStatsUiState.Error,
    onRetry: () -> Unit,
) {
    if (stats.isRetryable) {
        EmptyState(title = HomeWords.COULDNT_LOAD_STATS) {
            Button(kind = ButtonKind.Secondary, onClick = { onRetry() }) { Text(HomeWords.TRY_AGAIN) }
        }
    } else {
        EmptyState(title = HomeWords.COULDNT_LOAD_STATS)
    }
}

@Composable
private fun StatsBody(
    stats: HomeStatsUiState.Data,
    actions: HomeActions,
) {
    val streak = stats.streak
    Div(attrs = { classes("home-stats-top") }) {
        Span(attrs = { classes("home-stats-total") }) { Text(stats.formattedListenTime) }
        streak.chipDays?.let { days ->
            Span(attrs = { classes("home-streak-chip") }) {
                Icon(WebIcon.Flame, size = STREAK_ICON_SIZE)
                Text("$days-day streak")
            }
        }
    }
    WeekChart(weekChartColumns(stats.dailyBuckets), stats.maxDailySeconds, actions.onOpenDay)
    if (stats.hasGenreData) TopGenres(stats)
    Div(attrs = { classes("home-stats-foot") }) {
        Span(attrs = { classes("home-stats-best") }) {
            streak.bestDays?.let { Text(if (it == 1) "Best streak 1 day" else "Best streak $it days") }
        }
        Div(attrs = { classes("home-stats-links") }) {
            LinkButton(label = HistoryWords.HISTORY, onClick = actions.onOpenHistory)
            LinkButton(label = "7-day leaderboard →", onClick = actions.onOpenLeaderboard)
        }
    }
}

/** The last seven days as bars, today last. A day with listening opens the history at that day. */
@Composable
private fun WeekChart(
    columns: List<WeekChartColumn>,
    maxSeconds: Long,
    onOpenDay: (String) -> Unit,
) {
    // Scale against the busiest day, floored at 1 so an all-zero week divides cleanly and every
    // column falls back to the empty nub rather than a full-height bar.
    val scale = maxSeconds.coerceAtLeast(1L).toDouble()
    Div(attrs = {
        classes("home-chart")
        attr("role", "group")
        attr(ARIA_LABEL, "Listening per day")
    }) {
        columns.forEach { column -> key(column.date) { WeekDay(column, scale, onOpenDay) } }
    }
}

@Composable
private fun WeekDay(
    column: WeekChartColumn,
    scale: Double,
    onOpenDay: (String) -> Unit,
) {
    val day = if (column.isToday) TODAY_LABEL else weekdayName(column.date)
    if (column.totalSeconds > 0L) {
        DomButton(attrs = {
            classes("home-chart-col")
            attr("type", "button")
            attr(ARIA_LABEL, SpokenHistory.openDay(day, column.totalSeconds.seconds.inWholeMilliseconds))
            onClick { onOpenDay(column.date) }
        }) { DayBar(column, scale) }
    } else {
        Div(attrs = {
            classes("home-chart-col")
            attr("role", "img")
            attr(ARIA_LABEL, SpokenHistory.nothingOn(day))
        }) { DayBar(column, scale) }
    }
}

@Composable
private fun DayBar(
    column: WeekChartColumn,
    scale: Double,
) {
    Div(attrs = {
        classes("home-bar")
        if (column.isToday) classes("is-today")
        if (column.totalSeconds <= 0L) classes("is-empty")
        style {
            property("height", "${(column.totalSeconds / scale * PERCENT).toInt()}%")
        }
    })
    Span(attrs = {
        classes("home-bar-label")
        if (column.isToday) classes("is-today")
    }) { Text(if (column.isToday) TODAY_LABEL else column.label) }
}

@Composable
private fun TopGenres(stats: HomeStatsUiState.Data) {
    Div(attrs = { classes("home-genres") }) {
        Span(attrs = { classes("home-genres-h") }) { Text("Top genres") }
        genreShareBars(stats.topGenres).forEach { bar ->
            key(bar.genreName) {
                Div(attrs = { classes("home-genre") }) {
                    Span(attrs = { classes("home-genre-name") }) { Text(bar.genreName) }
                    Div(attrs = { classes("home-genre-track") }) {
                        Div(attrs = {
                            classes("home-genre-fill")
                            style { property("width", "${bar.percent}%") }
                        })
                    }
                    Span(attrs = { classes("home-genre-pct") }) { Text("${bar.percent}%") }
                }
            }
        }
    }
}

/**
 * "My shelves": the header always offers New shelf, so the first shelf is one press away, and See all once
 * there is a shelf to see; the shelves are a grid of mosaic cards, or, with none yet, a line inviting the first.
 */
@Composable
internal fun MyShelves(
    shelves: List<Shelf>,
    actions: HomeActions,
    isLoading: Boolean = false,
) {
    Section(attrs = {
        classes("home-section", "home-shelves-section")
        attr("aria-labelledby", "home-shelves-h")
    }) {
        Div(attrs = { classes("home-section-row") }) {
            H2(attrs = {
                id("home-shelves-h")
                classes("home-section-h")
            }) { Text("My shelves") }
            Div(attrs = { classes("home-section-actions") }) {
                if (!isLoading && shelves.isNotEmpty()) {
                    Button(
                        kind = ButtonKind.Ghost,
                        onClick = actions.onSeeAllShelves,
                        label = HomeWords.SEE_ALL_SHELVES,
                    ) {
                        Text(HomeWords.SEE_ALL)
                    }
                }
                Button(kind = ButtonKind.Secondary, onClick = { actions.onCreateShelf() }) { Text("New shelf") }
            }
        }
        if (isLoading) {
            // The library is still arriving: no shelves yet is not yet the reader's, so no invitation.
            Div(attrs = {
                classes("home-shelves")
                attr("role", "img")
                attr(ARIA_LABEL, HomeWords.LOADING_SHELVES)
            }) {
                repeat(SKELETON_SHELVES) { Div(attrs = { classes("skel", "home-shelf-skel") }) }
            }
        } else if (shelves.isEmpty()) {
            P(attrs = { classes("home-shelves-invite") }) {
                Text("A shelf is your own list of audiobooks — a series, a mood, a plan for the winter.")
            }
        } else {
            Div(attrs = { classes("home-shelves") }) {
                shelves.forEach { shelf ->
                    key(shelf.idString) { ShelfCard(shelf, actions.onOpenShelf) }
                }
            }
        }
    }
}
