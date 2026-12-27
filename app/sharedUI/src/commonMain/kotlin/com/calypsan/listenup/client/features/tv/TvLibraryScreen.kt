package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.ShelfCoverMosaic
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.features.devicesignin.focusRing
import com.calypsan.listenup.client.features.library.components.catalogDirectionLabel
import com.calypsan.listenup.client.features.library.components.catalogLabel
import com.calypsan.listenup.client.features.library.components.label
import com.calypsan.listenup.client.presentation.library.BookStatusFilter
import com.calypsan.listenup.client.presentation.library.SortCategory
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_try_again
import listenup.composeapp.generated.resources.library_authors
import listenup.composeapp.generated.resources.library_books
import listenup.composeapp.generated.resources.library_empty_title
import listenup.composeapp.generated.resources.library_narrators
import listenup.composeapp.generated.resources.library_series
import listenup.composeapp.generated.resources.library_sort_by
import listenup.composeapp.generated.resources.library_status_filters_label
import listenup.composeapp.generated.resources.series_finished_count
import listenup.composeapp.generated.resources.shelf_no_books_title
import listenup.composeapp.generated.resources.tv_count_and_finished
import listenup.composeapp.generated.resources.tv_couldnt_load
import listenup.composeapp.generated.resources.tv_empty_text
import listenup.composeapp.generated.resources.tv_failed_text
import listenup.composeapp.generated.resources.tv_filter_and_sort
import listenup.composeapp.generated.resources.tv_filter_and_sort_short
import listenup.composeapp.generated.resources.tv_none_finished
import listenup.composeapp.generated.resources.tv_none_in_progress
import listenup.composeapp.generated.resources.tv_none_not_started
import listenup.composeapp.generated.resources.tv_nothing_here
import org.jetbrains.compose.resources.stringResource

private const val CHOICE = "choice"
private val GridTop = 98.dp
private val GridLeft = 150.dp
private val PeopleLeft = 136.dp
private val SeriesCover = 190.dp

/** Everything the Library can ask for. */
internal data class TvLibraryActions(
    val openTab: (TvLibraryTab) -> Unit,
    val openBook: (bookId: String) -> Unit,
    val openSeries: (seriesId: String) -> Unit,
    val openPerson: (contributorId: String) -> Unit,
    val show: (BookStatusFilter) -> Unit,
    /** Sorts by this, or turns the order round when it already is. */
    val sortBy: (SortCategory) -> Unit,
    val tryAgain: () -> Unit,
)

private enum class LibraryPanel { Letters, Choice }

/**
 * The whole library on a television: four ways in at the top, and books, series or names under them. A letter at the
 * left says where in a long list they are, and is the fast way through it.
 *
 * @param markOf How far a book has been heard.
 */
@Composable
internal fun TvLibraryScreen(
    tab: TvLibraryTab,
    content: TvLibraryContent,
    markOf: (bookId: String) -> TvMark?,
    actions: TvLibraryActions,
    frame: TvPageFrame,
) {
    val places = rememberTvPlaces()
    val grid = rememberTvGridState()
    var panel by remember { mutableStateOf<LibraryPanel?>(null) }
    val shown = content as? TvLibraryContent.Shown
    val keys = shown?.run { things.keys }.orEmpty()
    val letters = shown?.letters ?: TvLetters.None
    val columns = shown?.run { things.columns(hasLetter = letters.steps.isNotEmpty()) } ?: 1
    val step = letters.stepOf(keys.indexOf(places.itemOf(GRID, keys)))
    val hasNoMatch = shown?.choice != null && keys.isEmpty()
    remember(places, tab, hasNoMatch) { places.startsAt(TOP_BAR, if (hasNoMatch) CHOICE else tab.name) }

    fun backToTheFirst() {
        places.forget(GRID)
        grid.showFirst(0, rows = 1)
    }

    fun lookAt(newStep: Int): String {
        val index = letters.steps[newStep].firstIndex
        grid.showFirst(index / columns, rows = (keys.size + columns - 1) / columns)
        return keys[index].also { places.remember(GRID, it) }
    }

    Box(Modifier.fillMaxSize()) {
        TvPage(
            places = places,
            rows = content.rows(frame, letters),
            start = content.startingRow(),
            isCovered = frame.isCovered || panel != null,
            onBack = {
                val isAtTheTop = places.row == GRID && places.itemOf(GRID, keys) == keys.firstOrNull()
                if (places.row == TOP_BAR || isAtTheTop || keys.isEmpty()) {
                    frame.leave()
                } else {
                    backToTheFirst()
                    places.goTo(TOP_BAR, tab.name)
                }
            },
            focusOn = { row, key ->
                focusInGridOr(places = places, grid = grid, row = row, key = key, keys = keys, columns = columns)
            },
        ) {
            TopBar(
                tab = tab,
                choice = shown?.choice,
                playing = frame.playing,
                places = places,
                under = content.startingRow().takeIf { it != TOP_BAR },
                onTab = { chosen ->
                    if (chosen != tab) backToTheFirst()
                    actions.openTab(chosen)
                },
                onChoice = { panel = LibraryPanel.Choice },
            )
            if (letters.steps.isNotEmpty()) {
                TvLetterColumn(
                    letters = letters,
                    step = step,
                    onStep = { val _ = lookAt(it) },
                    onOpen = { panel = LibraryPanel.Letters },
                    onRight = { places.itemOf(GRID, keys)?.let { grid.moveTo(keys.indexOf(it), keys, columns) } },
                    modifier = Modifier.padding(start = 48.dp, top = 170.dp).onlyIn(places, LETTER),
                )
            }
            Under(content = content, places = places, actions = actions) { things ->
                key(tab) {
                    Things(
                        things = things,
                        markOf = markOf,
                        actions = actions,
                        places = places,
                        grid = grid,
                        letter = if (letters.steps.isEmpty()) null else places.requester(LETTER),
                    )
                }
            }
        }
        JumpPanel(
            isOpen = panel == LibraryPanel.Letters && letters.steps.isNotEmpty(),
            letters = letters,
            step = step,
            onStep = { newStep ->
                places.goTo(GRID, lookAt(newStep))
                panel = null
            },
            onClose = { panel = null },
        )
        shown?.choice?.let { choice ->
            ChoicePanel(
                isOpen = panel == LibraryPanel.Choice,
                choice = choice,
                onShow = { filter ->
                    backToTheFirst()
                    actions.show(filter)
                },
                onSortBy = { category ->
                    backToTheFirst()
                    actions.sortBy(category)
                },
                onClose = { panel = null },
            )
        }
    }
}

private fun TvLibraryContent.rows(
    frame: TvPageFrame,
    letters: TvLetters,
): Map<String, List<String>> =
    buildMap {
        val shown = this@rows as? TvLibraryContent.Shown
        put(
            TOP_BAR,
            TvLibraryTab.entries.map { it.name } +
                listOfNotNull(PLAYING.takeIf { frame.playing != null }, CHOICE.takeIf { shown?.choice != null }),
        )
        if (letters.steps.isNotEmpty()) put(LETTER, [ONLY])
        if (shown != null && shown.things.keys.isNotEmpty()) put(GRID, shown.things.keys)
        if (hasTryAgain()) put(MESSAGE, [ONLY])
    }

private fun TvLibraryContent.hasTryAgain() = this == TvLibraryContent.Failed || this == TvLibraryContent.Empty

private fun TvLibraryContent.startingRow(): String =
    when {
        hasTryAgain() -> MESSAGE
        this is TvLibraryContent.Shown && things.keys.isNotEmpty() -> GRID
        else -> TOP_BAR
    }

/** Longer words than these leave no room for others beside them. */
private const val ROOM_FOR_WORDS = 20

@Composable
private fun TopBar(
    tab: TvLibraryTab,
    choice: TvBookChoice?,
    playing: TvNowPlaying?,
    places: TvPlaces,
    under: String?,
    onTab: (TvLibraryTab) -> Unit,
    onChoice: () -> Unit,
) {
    val tabs = TvLibraryTab.entries
    val last =
        if (choice != null) {
            CHOICE
        } else if (playing != null) {
            PLAYING
        } else {
            tabs.last().name
        }
    val place =
        places.itemOf(
            TOP_BAR,
            tabs.map { it.name } + listOfNotNull(PLAYING.takeIf { playing != null }, CHOICE.takeIf { choice != null }),
        )

    fun Modifier.inBar(item: String) =
        // Down is to the books, although the letter stands nearer to the first tabs.
        focusProperties { if (under != null) down = places.requester(under) }.tvItem(
            places = places,
            row = TOP_BAR,
            item = item,
            isPlace = item == place,
            ends = RowEnds(isFirst = item == tabs.first().name, isLast = item == last),
        )

    val words = choice?.words(isShort = isLargeText() || playing != null)
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .tvRow(places, TOP_BAR)
                .fillMaxWidth()
                .padding(start = TvEdge, top = PageTop, end = TvEdge),
    ) {
        tabs.forEach { each ->
            TvPill(
                text = each.label(),
                onClick = { onTab(each) },
                isChosen = each == tab,
                modifier = Modifier.inBar(each.name),
            )
        }
        Spacer(Modifier.weight(1f))
        if (playing != null) {
            // Six things side by side: what the books are sorted by can't be told from a picture, the player can.
            val isTight = words != null && (isLargeText() || words.length > ROOM_FOR_WORDS)
            NowPlayingPill(playing, Modifier.inBar(PLAYING), isShort = isTight)
        }
        if (words != null) {
            TvPill(
                text = words,
                onClick = onChoice,
                modifier = Modifier.inBar(CHOICE),
            ) { content ->
                Icon(
                    imageVector = ListenUpIcons.FilterListFilled,
                    contentDescription = null,
                    tint = content,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun TvLibraryTab.label(): String =
    stringResource(
        when (this) {
            TvLibraryTab.Books -> Res.string.library_books
            TvLibraryTab.Series -> Res.string.library_series
            TvLibraryTab.Authors -> Res.string.library_authors
            TvLibraryTab.Narrators -> Res.string.library_narrators
        },
    )

/** "All · Title, A–Z", or without the way round where there is less room. */
@Composable
private fun TvBookChoice.words(isShort: Boolean): String {
    val category = sort.category
    return if (isShort) {
        stringResource(Res.string.tv_filter_and_sort_short, filter.label(), category.catalogLabel())
    } else {
        stringResource(
            Res.string.tv_filter_and_sort,
            filter.label(),
            category.catalogLabel(),
            category.catalogDirectionLabel(sort.direction),
        )
    }
}

/** What stands under the top of the page. */
@Composable
private fun Under(
    content: TvLibraryContent,
    places: TvPlaces,
    actions: TvLibraryActions,
    grid: @Composable (TvThings) -> Unit,
) {
    val tryAgain = stringResource(Res.string.common_try_again)
    val message: TvMessage? =
        when (content) {
            TvLibraryContent.Loading -> {
                null
            }

            is TvLibraryContent.Arriving -> {
                Box(Modifier.padding(top = 46.dp)) { Arriving(content.scan) }
                null
            }

            TvLibraryContent.Failed -> {
                TvMessage(
                    title = stringResource(Res.string.tv_couldnt_load),
                    text = stringResource(Res.string.tv_failed_text),
                    button = tryAgain,
                    onClick = actions.tryAgain,
                )
            }

            TvLibraryContent.Empty -> {
                TvMessage(
                    title = stringResource(Res.string.library_empty_title),
                    text = stringResource(Res.string.tv_empty_text),
                    button = tryAgain,
                    onClick = actions.tryAgain,
                )
            }

            is TvLibraryContent.Shown -> {
                if (content.things.keys.isEmpty()) {
                    TvMessage(
                        title =
                            stringResource(
                                if (content.choice ==
                                    null
                                ) {
                                    Res.string.tv_nothing_here
                                } else {
                                    Res.string.shelf_no_books_title
                                },
                            ),
                        text = content.choice?.run { filter.whyNothing() },
                    )
                } else {
                    grid(content.things)
                    null
                }
            }
        }
    if (message != null) TvMessageWords(message, places)
}

@Composable
private fun BookStatusFilter.whyNothing(): String? =
    when (this) {
        BookStatusFilter.ALL -> null
        BookStatusFilter.IN_PROGRESS -> stringResource(Res.string.tv_none_in_progress)
        BookStatusFilter.NOT_STARTED -> stringResource(Res.string.tv_none_not_started)
        BookStatusFilter.FINISHED -> stringResource(Res.string.tv_none_finished)
    }

private const val SERIES_COLUMNS = 3
private const val PEOPLE_COLUMNS = 2

/** How many stand side by side: without a letter there is room for one more series. */
private fun TvThings.columns(hasLetter: Boolean): Int =
    when (this) {
        is TvThings.Books -> GRID_COLUMNS
        is TvThings.Series -> if (hasLetter) SERIES_COLUMNS else SERIES_COLUMNS + 1
        is TvThings.People -> PEOPLE_COLUMNS
    }

@Composable
private fun TvThings.layout(hasLetter: Boolean): TvGridLayout =
    when (this) {
        is TvThings.Books -> {
            TvGridLayout(
                columns = columns(hasLetter),
                cellWidth = GridCover,
                cellHeight = cellHeight(GridCover),
                columnGap = if (hasLetter) 35.dp else GridGapWide,
                rowGap = GridRowGap,
            )
        }

        is TvThings.Series -> {
            TvGridLayout(
                columns = columns(hasLetter),
                cellWidth = SeriesCover,
                cellHeight = cellHeight(SeriesCover),
                columnGap = if (hasLetter) 40.dp else 28.dp,
                rowGap = GridRowGap,
            )
        }

        is TvThings.People -> {
            TvGridLayout(
                columns = columns(hasLetter),
                cellWidth = if (hasLetter) 373.dp else 412.dp,
                cellHeight = with(LocalDensity.current) { TvText.body.lineHeight.toDp() * 2 } + 4.dp,
                columnGap = 20.dp,
                rowGap = 12.dp,
            )
        }
    }

@Composable
private fun Things(
    things: TvThings,
    markOf: (bookId: String) -> TvMark?,
    actions: TvLibraryActions,
    places: TvPlaces,
    grid: TvGridState,
    letter: FocusRequester?,
) {
    val left =
        when {
            letter == null -> TvEdge
            things is TvThings.People -> PeopleLeft
            else -> GridLeft
        }
    val layout = things.layout(hasLetter = letter != null)
    val modifier = Modifier.padding(start = left - GridBleed, top = GridTop - GridBleed)
    when (things) {
        is TvThings.Books -> {
            TvGrid(
                items = things.books,
                keys = things.keys,
                layout = layout,
                places = places,
                state = grid,
                modifier = modifier,
                left = letter,
            ) { cell, itemModifier ->
                BookCell(
                    cell = cell.copy(mark = markOf(cell.book.id)),
                    size = layout.cellWidth,
                    onClick = { actions.openBook(cell.book.id) },
                    modifier = itemModifier,
                )
            }
        }

        is TvThings.Series -> {
            TvGrid(
                items = things.series,
                keys = things.keys,
                layout = layout,
                places = places,
                state = grid,
                modifier = modifier,
                left = letter,
            ) { cell, itemModifier ->
                SeriesItem(cell, onClick = { actions.openSeries(cell.id) }, modifier = itemModifier)
            }
        }

        is TvThings.People -> {
            TvGrid(
                items = things.people,
                keys = things.keys,
                layout = layout,
                places = places,
                state = grid,
                modifier = modifier,
                left = letter,
            ) { cell, itemModifier ->
                PersonItem(cell, onClick = { actions.openPerson(cell.contributor.id.value) }, modifier = itemModifier)
            }
        }
    }
}

/** "9 books · 1 finished", or only the books when none is. */
@Composable
internal fun countAndFinished(
    books: Int,
    finished: Int,
): String =
    if (finished == 0) {
        bookCount(books)
    } else {
        stringResource(
            Res.string.tv_count_and_finished,
            bookCount(books),
            stringResource(Res.string.series_finished_count, finished),
        )
    }

@Composable
private fun SeriesItem(
    cell: TvSeriesCell,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val count = countAndFinished(cell.bookCount, cell.finishedCount)
    RowItem(
        spoken = "${cell.name}, $count",
        onClick = onClick,
        modifier = modifier,
        width = SeriesCover,
        picture = { isFocused ->
            ShelfCoverMosaic(
                covers = cell.covers,
                modifier = Modifier.size(SeriesCover).focusLift(isFocused).focusRing(isFocused, MosaicCorner),
            )
        },
        caption = { isFocused -> CellCaption(title = cell.name, under = count, isFocused = isFocused) },
    )
}

private val PersonPhoto = 38.dp
private val PersonCorner = 16.dp

@Composable
private fun PersonItem(
    cell: TvPersonCell,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val content = focusedContent(isFocused)
    val count = bookCount(cell.bookCount)
    val spoken = "${cell.contributor.name}, $count"
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .fillMaxWidth()
                .background(focusContainer(isFocused, resting = Color.Transparent), RoundedCornerShape(PersonCorner))
                .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = spoken }
                .padding(horizontal = 14.dp),
    ) {
        PersonPhoto(cell.contributor, size = PersonPhoto)
        Text(
            text = cell.contributor.name,
            style = TvText.body,
            color = content,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).clearAndSetSemantics {},
        )
        Text(
            text = count,
            style = TvText.small,
            color = if (isFocused) content else quietColor(),
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** Which books, and in which order. Both change behind the panel at once. */
@Composable
private fun ChoicePanel(
    isOpen: Boolean,
    choice: TvBookChoice,
    onShow: (BookStatusFilter) -> Unit,
    onSortBy: (SortCategory) -> Unit,
    onClose: () -> Unit,
) {
    TvPanel(isOpen = isOpen, title = stringResource(Res.string.library_status_filters_label), onClose = onClose) {
        val here = remember { FocusRequester() }
        LaunchedEffect(Unit) { here.requestFocus() }
        // One they chose on a phone is there too, even if it isn't one a television offers.
        val categories = remember { (Sorts + choice.sort.category).distinct() }
        Column(
            verticalArrangement = Arrangement.spacedBy(PadGap),
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
        ) {
            BookStatusFilter.entries.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(PadGap)) {
                    pair.forEach { filter ->
                        PadKey(
                            text = filter.label(),
                            onClick = { onShow(filter) },
                            isChosen = filter == choice.filter,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Text(
                text = stringResource(Res.string.library_sort_by),
                style = TvText.title,
                modifier = Modifier.padding(start = 4.dp, top = 12.dp).semantics { heading() },
            )
            categories.forEach { category ->
                val isChosen = category == choice.sort.category
                TvListRow(
                    text = category.catalogLabel(),
                    end = if (isChosen) category.catalogDirectionLabel(choice.sort.direction) else null,
                    onClick = { onSortBy(category) },
                    modifier = if (isChosen) Modifier.focusRequester(here) else Modifier,
                )
            }
        }
    }
}

private val Sorts: List<SortCategory> =
    [
        SortCategory.TITLE,
        SortCategory.AUTHOR,
        SortCategory.ADDED,
        SortCategory.DURATION,
        SortCategory.YEAR,
        SortCategory.RATING,
    ]
