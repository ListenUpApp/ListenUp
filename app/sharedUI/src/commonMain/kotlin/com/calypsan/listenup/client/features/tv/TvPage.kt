package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.BookCoverImage
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.features.devicesignin.RemoteButton
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.player_mini_paused
import listenup.composeapp.generated.resources.player_now_playing
import listenup.composeapp.generated.resources.tv_loading_books_a11y
import listenup.composeapp.generated.resources.tv_now_playing_a11y
import listenup.composeapp.generated.resources.tv_paused_a11y
import org.jetbrains.compose.resources.stringResource

/** The way back to the player, among what stands at the top of a page. */
internal const val PLAYING = "playing"
internal const val MESSAGE = "message"
internal const val ONLY = "only"

internal val PageTop = 29.dp
private val PillHeight = 46.dp
private val PillCover = 36.dp

/** The book in the player, for a page that isn't the player. */
internal data class TvNowPlaying(
    val book: TvBook,
    val isPlaying: Boolean,
    val open: () -> Unit,
)

/** What every page of the television has around it, whatever it shows. */
internal data class TvPageFrame(
    val playing: TvNowPlaying?,
    /** Whether the player lies over the page and has the focus. */
    val isCovered: Boolean,
    /** Back, to the page before. */
    val leave: () -> Unit,
)

/**
 * A page worked with a remote: something on it always has the focus, coming back finds it where it was, and Back leads
 * out of it.
 *
 * @param rows Every row a remote can go to, each with its items.
 * @param start The row to begin on.
 * @param isCovered Whether something over the page has the focus.
 */
@Composable
internal fun TvPage(
    places: TvPlaces,
    rows: Map<String, List<String>>,
    start: String,
    isCovered: Boolean,
    onBack: () -> Unit,
    focusOn: (row: String, item: String) -> Unit = { row, _ -> places.requester(row).requestFocus() },
    content: @Composable BoxScope.() -> Unit,
) {
    var hasMoved by rememberSaveable { mutableStateOf(false) }
    KeepFocus(
        places = places,
        rows = rows,
        start = start,
        hasMoved = { hasMoved },
        onRowGone = { hasMoved = false },
        isCovered = isCovered,
        focusOn = focusOn,
    )
    PlatformBackHandler(enabled = !isCovered, onBack = onBack)
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .onPreviewKeyEvent { event ->
                    if (event.key in Arrows) hasMoved = true
                    false
                }.then(if (isCovered) Modifier.clearAndSetSemantics {} else Modifier),
        content = content,
    )
}

/** What a page of things to open is called, and what stands beside its name. */
internal data class TvPageHeader(
    val title: String,
    val under: String? = null,
    /** Somebody's photo, where the page is about them. */
    val picture: (@Composable () -> Unit)? = null,
)

/**
 * A name at the top and things to open under it: a series, a person, a shelf, or all the shelves.
 *
 * @param start Where it begins, when that isn't the first.
 */
@Composable
internal fun <T> TvGridPage(
    header: TvPageHeader,
    items: List<T>,
    keys: List<String>,
    layout: TvGridLayout,
    frame: TvPageFrame,
    start: String? = null,
    item: @Composable (item: T, modifier: Modifier) -> Unit,
) {
    val places = rememberTvPlaces()
    val grid = rememberTvGridState()
    // Before anything asks where the page begins.
    remember(places, start) { places.startsAt(GRID, start) }
    TvPage(
        places = places,
        rows = frame.topRow() + (GRID to keys),
        start = GRID,
        isCovered = frame.isCovered,
        onBack = {
            // From far down to where it began; from there, out.
            val first = start ?: keys.firstOrNull()
            if (grid.top > 0 && places.row == GRID && places.itemOf(GRID, keys) != first) {
                places.forget(GRID)
            } else {
                frame.leave()
            }
        },
        focusOn = { row, key ->
            focusInGridOr(places = places, grid = grid, row = row, key = key, keys = keys, columns = layout.columns)
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            TvHeader(header = header, places = places, playing = frame.playing)
            TvGrid(
                items = items,
                keys = keys,
                layout = layout,
                places = places,
                state = grid,
                modifier = Modifier.weight(1f).padding(start = TvEdge - GridBleed),
                item = item,
            )
        }
    }
}

/** An item of the grid may have to be brought onto the screen first; everything else is there. */
internal fun focusInGridOr(
    places: TvPlaces,
    grid: TvGridState,
    row: String,
    key: String,
    keys: List<String>,
    columns: Int,
) {
    if (row == GRID) {
        grid.moveTo(keys.indexOf(key), keys = keys, columns = columns)
    } else {
        places.requester(row).requestFocus()
    }
}

internal fun TvPageFrame.topRow(): Map<String, List<String>> =
    if (playing == null) emptyMap() else mapOf(TOP_BAR to [PLAYING])

@Composable
internal fun TvHeader(
    header: TvPageHeader,
    places: TvPlaces,
    playing: TvNowPlaying?,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(17.dp),
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth().padding(start = TvEdge, top = PageTop, end = TvEdge),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(17.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f).padding(top = 4.dp, bottom = 5.dp),
        ) {
            header.picture?.invoke()
            Column {
                Text(
                    text = header.title,
                    style = TvText.title,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                if (header.under != null) Text(header.under, style = TvText.body, color = quietColor())
            }
        }
        if (playing != null) {
            NowPlayingPill(playing, Modifier.tvRow(places, TOP_BAR).onlyIn(places, TOP_BAR, PLAYING))
        }
    }
}

/** The one thing there is in [row]. */
internal fun Modifier.onlyIn(
    places: TvPlaces,
    row: String,
    item: String = ONLY,
): Modifier =
    tvItem(
        places = places,
        row = row,
        item = item,
        isPlace = true,
        ends = RowEnds(isFirst = true, isLast = true),
    )

/**
 * The way back to the player: its book, small, and whether it is playing.
 *
 * @param isShort Leaves the words out, where something beside it needs the room.
 */
@Composable
internal fun NowPlayingPill(
    playing: TvNowPlaying,
    modifier: Modifier = Modifier,
    isShort: Boolean = false,
) {
    val spoken =
        stringResource(
            if (playing.isPlaying) Res.string.tv_now_playing_a11y else Res.string.tv_paused_a11y,
            playing.book.title,
        )
    TvPill(
        text =
            if (isShort) {
                null
            } else {
                stringResource(if (playing.isPlaying) Res.string.player_now_playing else Res.string.player_mini_paused)
            },
        onClick = playing.open,
        modifier = modifier.semantics { contentDescription = spoken },
        startPadding = 6.dp,
        endPadding = 18.dp,
    ) { content ->
        BookCoverImage(
            bookId = playing.book.id,
            coverPath = playing.book.coverPath,
            contentDescription = null,
            title = playing.book.title,
            author = playing.book.authors,
            coverHash = playing.book.coverHash,
            modifier = Modifier.size(PillCover).clip(RoundedCornerShape(10.dp)),
        )
        if (playing.isPlaying) {
            PlayingBars(color = content)
        } else {
            Icon(
                imageVector = ListenUpIcons.PauseFilled,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * One of the small round things at the top of a page.
 *
 * @param isChosen Whether it is the one in use, which keeps a line around it. Null where there is nothing to choose.
 * @param before What stands before the words, in the colour it is given.
 */
@Composable
internal fun TvPill(
    text: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isChosen: Boolean? = null,
    startPadding: Dp = 22.dp,
    endPadding: Dp = 22.dp,
    before: @Composable (content: Color) -> Unit = {},
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val content = focusedContent(isFocused)
    val edge = if (isChosen == true && !isFocused) MaterialTheme.colorScheme.onSurface else Color.Transparent
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .focusLift(isFocused, lifted = 1.05f)
                .background(focusContainer(isFocused), CircleShape)
                .border(2.dp, edge, CircleShape)
                .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
                .semantics { if (isChosen != null) selected = isChosen }
                .heightIn(min = PillHeight)
                .padding(start = startPadding, end = endPadding),
    ) {
        before(content)
        if (text != null) {
            Text(
                text = text,
                style = TvText.label,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** What a page says instead of things to open, and the one thing to do about it, if there is one here. */
internal data class TvMessage(
    val title: String,
    val text: String?,
    val button: String? = null,
    val onClick: () -> Unit = {},
)

/** A page with nothing to open on it. */
@Composable
internal fun TvMessagePage(
    message: TvMessage,
    frame: TvPageFrame,
    header: TvPageHeader = TvPageHeader(title = ""),
) {
    val places = rememberTvPlaces()
    TvPage(
        places = places,
        rows = if (message.button == null) frame.topRow() else frame.topRow() + (MESSAGE to [ONLY]),
        start = MESSAGE,
        isCovered = frame.isCovered,
        onBack = frame.leave,
    ) {
        TvHeader(header = header, places = places, playing = frame.playing)
        TvMessageWords(message, places)
    }
}

private val MessageTop = 190.dp

@Composable
internal fun TvMessageWords(
    message: TvMessage,
    places: TvPlaces,
    top: Dp = MessageTop,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.padding(start = TvEdge, top = top).widthIn(max = 600.dp),
    ) {
        Text(
            text = message.title,
            style = TvText.title,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (message.text != null) Text(message.text, style = TvText.lead, color = quietColor())
        if (message.button != null) {
            RemoteButton(
                text = message.button,
                onClick = message.onClick,
                modifier = Modifier.padding(top = 8.dp).onlyIn(places, MESSAGE),
            )
        }
    }
}

/** A page that isn't there yet. Back works, and nothing else can be pressed. */
@Composable
internal fun TvLoadingPage(frame: TvPageFrame) {
    val loading = stringResource(Res.string.tv_loading_books_a11y)
    PlatformBackHandler(enabled = !frame.isCovered, onBack = frame.leave)
    Row(
        horizontalArrangement = Arrangement.spacedBy(GridGapWide),
        modifier =
            Modifier
                .clearAndSetSemantics { contentDescription = loading }
                .padding(start = TvEdge, top = 109.dp),
    ) {
        repeat(PLACEHOLDERS) { TvPlaceholder(Modifier.size(GridCover), corner = coverCorner(GridCover)) }
    }
}

private const val PLACEHOLDERS = 5

/** A cover in a grid: five stand across a television. */
internal val GridCover = 120.dp

/** Between them, where nothing stands at their left. */
internal val GridGapWide = 61.dp
internal const val GRID_COLUMNS = 5
internal val GridRowGap = 10.dp

/** Books in a grid of five, or a few of them larger. */
@Composable
internal fun bookGrid(count: Int): TvGridLayout =
    if (count <= FEW_BOOKS && !isLargeText()) {
        TvGridLayout(
            columns = FEW_BOOKS,
            cellWidth = FewCover,
            cellHeight = cellHeight(FewCover),
            columnGap = 40.dp,
            rowGap = GridRowGap,
        )
    } else {
        TvGridLayout(
            columns = GRID_COLUMNS,
            cellWidth = GridCover,
            cellHeight = cellHeight(GridCover),
            columnGap = GridGapWide,
            rowGap = GridRowGap,
        )
    }

private const val FEW_BOOKS = 4
private val FewCover = 170.dp
