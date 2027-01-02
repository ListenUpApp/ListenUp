package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.features.bookdetail.components.ClampedMarkdownPreview
import com.calypsan.listenup.client.features.devicesignin.RemoteButton
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.presentation.player.PickedPart
import com.calypsan.listenup.client.presentation.bookdetail.PrimaryAction
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.part_resume_left
import listenup.composeapp.generated.resources.book_detail_add_to_shelf
import listenup.composeapp.generated.resources.book_detail_chapters
import listenup.composeapp.generated.resources.book_detail_finished
import listenup.composeapp.generated.resources.book_detail_listen_again
import listenup.composeapp.generated.resources.book_detail_play
import listenup.composeapp.generated.resources.book_detail_resume
import listenup.composeapp.generated.resources.common_try_again
import listenup.composeapp.generated.resources.tv_ai_narrated_and_length
import listenup.composeapp.generated.resources.tv_book_and_series
import listenup.composeapp.generated.resources.tv_in_series
import listenup.composeapp.generated.resources.tv_in_series_unnumbered
import listenup.composeapp.generated.resources.tv_looking_for_server
import listenup.composeapp.generated.resources.tv_more
import listenup.composeapp.generated.resources.tv_narrated_and_length
import listenup.composeapp.generated.resources.tv_resume_left
import listenup.composeapp.generated.resources.tv_series_and_finished
import listenup.composeapp.generated.resources.tv_server_unreachable
import org.jetbrains.compose.resources.stringResource

private const val BUTTONS = "buttons"
private const val PLAY = "play"
private const val CHAPTERS = "chapters"
private const val SHELF = "shelf"
private const val MORE = "more"
private const val SERIES = "series"

private val BookCover = 220.dp
private val BookTop = 42.dp

/** Longer titles than this are set smaller, so that all of one can be read. */
private const val VERY_LONG_TITLE = 60

/**
 * How long the page looks for the server after they asked, before it says again that there is none. From then on nothing
 * of that press is left: a book must not start by itself in an empty room. The player's own Retry gives up as late.
 */
private val SaysItLooks = 15.seconds

/** Everything a book's page can ask for. */
internal data class TvBookActions(
    /** Plays it from where they were, and opens the player. */
    val play: () -> Unit,
    val playFrom: (startMs: Long) -> Unit,
    /** Asks the server again. */
    val tryAgain: () -> Unit,
    val openBook: (bookId: String) -> Unit,
    val openPerson: (TvCredit) -> Unit,
    val shelves: TvShelfActions,
)

private enum class BookPanel { Chapters, Shelves, More }

/** One book: what it is, one button that matters, and the rest of its series. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvBookScreen(
    content: TvBookContent,
    shelves: List<TvShelfChoice>,
    actions: TvBookActions,
    frame: TvPageFrame,
) {
    val places = rememberTvPlaces()
    val scroll = rememberScrollState()
    val tops = remember { mutableStateMapOf<String, Float>() }
    val scope = rememberCoroutineScope()
    var panel by remember { mutableStateOf<BookPanel?>(null) }
    val others = content.series?.others.orEmpty()
    val rows = frame.topRow() + content.rows(others)

    Box(Modifier.fillMaxSize()) {
        TvPage(
            places = places,
            rows = rows,
            start = BUTTONS,
            isCovered = frame.isCovered || panel != null,
            onBack = {
                if (places.row == SERIES) {
                    places.goTo(BUTTONS, PLAY)
                    scope.launch { scroll.animateScrollTo(0) }
                } else {
                    frame.leave()
                }
            },
        ) {
            FollowFocus(places = places, scroll = scroll, tops = tops, firstRows = setOf(TOP_BAR, BUTTONS, MORE))
            CompositionLocalProvider(LocalBringIntoViewSpec provides StaysPut) {
                Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = 40.dp)) {
                    About(content)
                    Buttons(
                        content = content,
                        items = rows.getValue(BUTTONS),
                        places = places,
                        actions = actions,
                        open = { panel = it },
                    )
                    if (content.description != null) {
                        DescriptionRow(
                            description = content.description,
                            lines = descriptionLines(isAlone = others.isEmpty()),
                            onClick = { panel = BookPanel.More },
                            modifier = Modifier.padding(start = 48.dp, top = 16.dp).onlyIn(places, MORE),
                        )
                    }
                    if (others.isNotEmpty()) {
                        TvHeading(
                            text = content.series?.name.orEmpty(),
                            modifier =
                                Modifier
                                    .padding(start = TvEdge, top = 26.dp, end = TvEdge, bottom = 10.dp)
                                    .onPlaced { tops[SERIES] = it.positionInParent().y },
                        )
                        SeriesRow(others, places, actions.openBook)
                    }
                }
            }
            if (frame.playing != null) WayBackToPlayer(frame.playing, places)
        }
        Panels(open = panel, content = content, shelves = shelves, actions = actions, onClose = { panel = null })
    }
}

@Composable
private fun BoxScope.WayBackToPlayer(
    playing: TvNowPlaying,
    places: TvPlaces,
) {
    NowPlayingPill(
        playing = playing,
        modifier =
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = PageTop, end = TvEdge)
                .tvRow(places, TOP_BAR)
                // The description stands nearer, but the buttons come first.
                .focusProperties { down = places.requester(BUTTONS) }
                .onlyIn(places, TOP_BAR, PLAYING),
    )
}

@Composable
private fun Panels(
    open: BookPanel?,
    content: TvBookContent,
    shelves: List<TvShelfChoice>,
    actions: TvBookActions,
    onClose: () -> Unit,
) {
    BookChaptersPanel(
        isOpen = open == BookPanel.Chapters && content.chapters.isNotEmpty(),
        chapters = content.chapters,
        onPlay = actions.playFrom,
        onClose = onClose,
    )
    ShelvesPanel(
        isOpen = open == BookPanel.Shelves,
        shelves = shelves,
        actions = actions.shelves,
        onClose = onClose,
    )
    MorePanel(
        isOpen = open == BookPanel.More && content.description != null,
        content = content,
        onPerson = actions.openPerson,
        onClose = onClose,
    )
}

private fun TvBookContent.rows(others: List<TvCell>): Map<String, List<String>> =
    buildMap {
        put(BUTTONS, listOfNotNull(PLAY, CHAPTERS.takeIf { chapters.isNotEmpty() }, SHELF))
        if (description != null) put(MORE, [ONLY])
        if (others.isNotEmpty()) put(SERIES, others.map { it.book.id })
    }

private const val LINES = 2
private const val LINES_ALONE = 4

/** With no series under it there is room for more. */
@Composable
private fun descriptionLines(isAlone: Boolean): Int = if (isAlone && !isLargeText()) LINES_ALONE else LINES

/** The cover, and beside it what it is. */
@Composable
private fun About(content: TvBookContent) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(36.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = TvEdge, top = BookTop, end = TvEdge),
    ) {
        TvCover(content.book, size = if (isLargeText()) 200.dp else BookCover, isFocused = false)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
            val isLong = content.book.title.length > VERY_LONG_TITLE
            Text(
                text = content.book.title,
                style =
                    if (isLong) {
                        TvText.head
                    } else if (isLargeText()) {
                        TvText.title
                    } else {
                        TvText.hero
                    },
                maxLines = if (isLong) 4 else 2,
                overflow = TextOverflow.Ellipsis,
                // Clear of the way back to the player.
                modifier = Modifier.padding(top = 24.dp).semantics { heading() },
            )
            content.book.authors?.let {
                Text(text = it, style = TvText.lead, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Quiet(content.voiceAndLength())
            content.seriesLine()?.let { Quiet(it) }
            if (content.progress != null) {
                TvLine(progress = { content.progress }, modifier = Modifier.padding(top = 8.dp).width(260.dp))
            }
        }
    }
}

@Composable
private fun Quiet(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = TvText.body,
        color = quietColor(),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** "Narrated by Stephen Fry · 12h 4m", "Narrated by AI · 12h 4m", or the length alone when the book names nobody. */
@Composable
private fun TvBookContent.voiceAndLength(): String {
    val length = shortDuration(durationMs)
    return when {
        narratedByAi -> stringResource(Res.string.tv_ai_narrated_and_length, length)
        narrators == null -> length
        else -> stringResource(Res.string.tv_narrated_and_length, narrators, length)
    }
}

/** "Book 2 of 9 in Sherlock Holmes · Finished", or as much of it as is true. */
@Composable
private fun TvBookContent.seriesLine(): String? {
    val place =
        series?.run {
            when {
                number == null -> stringResource(Res.string.tv_in_series_unnumbered, name)
                total == null -> stringResource(Res.string.tv_book_and_series, number, name)
                else -> stringResource(Res.string.tv_in_series, number, total, name)
            }
        }
    return when {
        !isFinished -> place
        place == null -> stringResource(Res.string.book_detail_finished)
        else -> stringResource(Res.string.tv_series_and_finished, place)
    }
}

@Composable
private fun Buttons(
    content: TvBookContent,
    items: List<String>,
    places: TvPlaces,
    actions: TvBookActions,
    open: (BookPanel) -> Unit,
) {
    val place = places.itemOf(BUTTONS, items)
    val isOffline = content.action == PrimaryAction.UnavailableOffline
    // OK without a connection asks again, and plays the moment it can, unless they have gone on or the search has ended.
    var isWaiting by remember(content.book.id) { mutableStateOf(false) }
    var isLooking by remember(content.book.id) { mutableStateOf(false) }
    // Each press has the whole time to itself.
    var presses by remember(content.book.id) { mutableIntStateOf(0) }
    LaunchedEffect(presses) {
        if (isLooking) {
            delay(SaysItLooks)
            isLooking = false
            isWaiting = false
        }
    }
    LaunchedEffect(isWaiting, isOffline) {
        if (isWaiting && !isOffline) {
            isWaiting = false
            actions.play()
        }
    }

    @Composable
    fun Modifier.button(item: String) =
        tvItem(
            places = places,
            row = BUTTONS,
            item = item,
            isPlace = item == place,
            ends = RowEnds(isFirst = item == items.first(), isLast = item == items.last()),
        )

    Row(
        horizontalArrangement = Arrangement.spacedBy(content.betweenButtons()),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = TvEdge, top = 28.dp).tvRow(places, BUTTONS),
    ) {
        RemoteButton(
            text = if (isOffline) stringResource(Res.string.common_try_again) else content.playLabel(),
            icon = if (isOffline) ListenUpIcons.Refresh else ListenUpIcons.PlayArrowFilled,
            onClick = {
                if (isOffline) {
                    isWaiting = true
                    isLooking = true
                    presses++
                    actions.tryAgain()
                } else {
                    actions.play()
                }
            },
            modifier = Modifier.button(PLAY).onFocusChanged { if (!it.isFocused) isWaiting = false },
        )
        if (CHAPTERS in items) {
            RemoteButton(
                text = stringResource(Res.string.book_detail_chapters),
                icon = ListenUpIcons.ListFilled,
                onClick = { open(BookPanel.Chapters) },
                modifier = Modifier.button(CHAPTERS),
            )
        }
        RemoteButton(
            text = stringResource(Res.string.book_detail_add_to_shelf),
            icon = ListenUpIcons.PlaylistAdd,
            onClick = { open(BookPanel.Shelves) },
            modifier = Modifier.button(SHELF),
        )
        if (isOffline) ServerAway(isLooking)
    }
}

/** Beside the buttons while the server can't be reached. */
@Composable
private fun ServerAway(isLooking: Boolean) =
    Quiet(
        text = stringResource(if (isLooking) Res.string.tv_looking_for_server else Res.string.tv_server_unreachable),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )

/** A button grows by a share of its width in focus: beside the long words of a part it takes more to stand clear. */
@Composable
private fun TvBookContent.betweenButtons(): Dp =
    when {
        partToPlay?.goesOn != true -> 14.dp
        isLargeText() -> 40.dp
        else -> 36.dp
    }

/** The part of the book that OK plays. A finished book has one too, once a part of it was heard again. */
private val TvBookContent.partToPlay: PickedPart?
    get() = picked?.takeIf { action == PrimaryAction.Resume || action == PrimaryAction.ListenAgain }

/** Whether OK goes on with it. One that has ended starts over. */
private val PickedPart.goesOn: Boolean get() = leftMs > 0

@Composable
private fun TvBookContent.playLabel(): String {
    val part = partToPlay
    return when {
        part != null && part.goesOn -> stringResource(Res.string.part_resume_left, shortDuration(part.leftMs))
        part != null -> stringResource(Res.string.book_detail_play)
        action == PrimaryAction.ListenAgain -> stringResource(Res.string.book_detail_listen_again)
        action != PrimaryAction.Resume -> stringResource(Res.string.book_detail_play)
        leftMs == null -> stringResource(Res.string.book_detail_resume)
        else -> stringResource(Res.string.tv_resume_left, shortDuration(leftMs))
    }
}

/** How it begins. OK opens the rest. */
@Composable
private fun DescriptionRow(
    description: String,
    lines: Int,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val content = focusedContent(isFocused)
    val more = stringResource(Res.string.tv_more)
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .width(864.dp)
                .background(focusContainer(isFocused, resting = Color.Transparent), RoundedCornerShape(16.dp))
                .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = "$more. $description" }
                .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Box(Modifier.width(750.dp).clearAndSetSemantics {}) {
            ClampedMarkdownPreview(markdown = description, maxLines = lines, style = TvText.body, color = content)
        }
        Text(text = more, style = TvText.label, color = content, modifier = Modifier.clearAndSetSemantics {})
    }
}

private val SeriesCover: Dp = GridCover

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SeriesRow(
    others: List<TvCell>,
    places: TvPlaces,
    openBook: (bookId: String) -> Unit,
) {
    val keys = others.map { it.book.id }
    val place = places.itemOf(SERIES, keys)
    SideEffect { if (place != null) places.stoodAt(SERIES, keys.indexOf(place)) }
    val margin = with(LocalDensity.current) { TvEdge.toPx() }
    CompositionLocalProvider(LocalBringIntoViewSpec provides remember(margin) { ClearOfEdges(margin) }) {
        LazyRow(
            state = rememberTvRowState(keys, place),
            contentPadding = PaddingValues(horizontal = TvEdge),
            horizontalArrangement = Arrangement.spacedBy(TvGap),
            modifier = Modifier.fillMaxWidth().requiredHeight(cellHeight(SeriesCover)).tvRow(places, SERIES),
        ) {
            itemsIndexed(others, key = { _, cell -> cell.book.id }) { index, cell ->
                BookCell(
                    cell = cell,
                    size = SeriesCover,
                    onClick = { openBook(cell.book.id) },
                    modifier =
                        Modifier.height(cellHeight(SeriesCover)).tvItem(
                            places = places,
                            row = SERIES,
                            item = cell.book.id,
                            isPlace = cell.book.id == place,
                            ends = RowEnds(index, keys.size),
                        ),
                )
            }
        }
    }
}
