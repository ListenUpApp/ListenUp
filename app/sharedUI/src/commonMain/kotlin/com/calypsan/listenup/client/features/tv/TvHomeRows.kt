package com.calypsan.listenup.client.features.tv

import listenup.composeapp.generated.resources.home_opens_book
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.AvatarSize
import com.calypsan.listenup.client.design.components.ShelfCoverMosaic
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.model.Shelf
import com.calypsan.listenup.client.features.devicesignin.focusRing
import com.calypsan.listenup.client.presentation.discover.CurrentlyListeningUiSession
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_see_all
import listenup.composeapp.generated.resources.discover_recently_added
import listenup.composeapp.generated.resources.home_my_shelves
import listenup.composeapp.generated.resources.home_shelf_books_count
import listenup.composeapp.generated.resources.home_shelf_one_book
import listenup.composeapp.generated.resources.library_card_progress_a11y
import listenup.composeapp.generated.resources.series_order_up_next
import listenup.composeapp.generated.resources.tv_here_so_far
import listenup.composeapp.generated.resources.tv_listener_a11y
import listenup.composeapp.generated.resources.tv_others_listening
import org.jetbrains.compose.resources.stringResource

internal val CaptionGap = 14.dp
private val HeadingGap = 15.dp
private val TileCorner = 12.dp
private const val SEE_ALL = "see-all"
private const val TITLE_LINES = 2

/** What the rows need from the page around them. */
internal data class RowActions(
    val openBook: (bookId: String) -> Unit,
    /** Plays a part of a book, by its entry in a reading order. */
    val playPart: (entryId: String, bookTitle: String) -> Unit,
    val openShelf: (shelfId: String) -> Unit,
    val seeAllBooks: () -> Unit,
    val seeAllShelves: () -> Unit,
    val avatar: @Composable (userId: String, name: String, size: AvatarSize) -> Unit,
)

/** The items of this row, by the names [TvPlaces] knows them by. */
internal fun TvRow.keys(): List<String> =
    when (this) {
        is TvRow.Books -> books.map { it.key } + listOfNotNull(SEE_ALL.takeIf { kind == TvRow.Kind.RecentlyAdded })
        is TvRow.Shelves -> shelves.map { it.id.value } + SEE_ALL
        is TvRow.Others -> sessions.map { it.sessionId }
    }

/**
 * A heading and what stands under it.
 *
 * @param up Where Up goes from here, for the row that has no other above it.
 */
@Composable
internal fun TvHomeRow(
    row: TvRow,
    places: TvPlaces,
    up: FocusRequester?,
    actions: RowActions,
    modifier: Modifier = Modifier,
) {
    val heading =
        when (row.kind) {
            TvRow.Kind.UpNext -> Res.string.series_order_up_next
            TvRow.Kind.RecentlyAdded -> Res.string.discover_recently_added
            TvRow.Kind.SoFar -> Res.string.tv_here_so_far
            TvRow.Kind.Shelves -> Res.string.home_my_shelves
            TvRow.Kind.Others -> Res.string.tv_others_listening
        }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(HeadingGap)) {
        TvHeading(stringResource(heading), Modifier.padding(horizontal = TvEdge))
        Strip(row, places) { key, itemModifier ->
            val item = if (up == null) itemModifier else itemModifier.focusProperties { this.up = up }
            when (row) {
                is TvRow.Books -> {
                    val book = row.books.find { it.key == key }
                    if (book == null) {
                        SeeAllTile(actions.seeAllBooks, item)
                    } else {
                        BookItem(book, actions, item)
                    }
                }

                is TvRow.Shelves -> {
                    val shelf = row.shelves.find { it.id.value == key }
                    if (shelf == null) {
                        SeeAllTile(actions.seeAllShelves, item)
                    } else {
                        ShelfItem(shelf, onClick = { actions.openShelf(shelf.id.value) }, modifier = item)
                    }
                }

                is TvRow.Others -> {
                    val session = row.sessions.first { it.sessionId == key }
                    ListenerItem(session, actions, item)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Strip(
    row: TvRow,
    places: TvPlaces,
    item: @Composable (key: String, modifier: Modifier) -> Unit,
) {
    val name = row.kind.name
    val keys = row.keys()
    val placeKey = places.itemOf(name, keys)
    SideEffect { if (placeKey != null) places.stoodAt(name, keys.indexOf(placeKey)) }
    val margin = with(LocalDensity.current) { TvEdge.toPx() }
    CompositionLocalProvider(LocalBringIntoViewSpec provides remember(margin) { ClearOfEdges(margin) }) {
        LazyRow(
            state = rememberTvRowState(keys, placeKey),
            contentPadding = PaddingValues(horizontal = TvEdge),
            horizontalArrangement = Arrangement.spacedBy(TvGap),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .requiredHeight(TvRowCover + captionHeight())
                    .tvRow(places, name),
        ) {
            itemsIndexed(keys, key = { _, key -> key }) { index, key ->
                item(
                    key,
                    Modifier
                        .tvItem(
                            places = places,
                            row = name,
                            item = key,
                            isPlace = key == placeKey,
                            ends = RowEnds(index, keys.size),
                        ),
                )
            }
        }
    }
}

/** Room kept for the words under a cover, so nothing jumps as they come and go. */
@Composable
internal fun captionHeight(): Dp =
    with(LocalDensity.current) {
        CaptionGap + TvText.label.lineHeight.toDp() * TITLE_LINES + TvText.small.lineHeight.toDp()
    }

@Composable
internal fun RowItem(
    spoken: String,
    onClick: () -> Unit,
    modifier: Modifier,
    width: Dp = TvRowCover,
    /** Opens the book, where [onClick] plays. */
    onLongClick: (() -> Unit)? = null,
    picture: @Composable (isFocused: Boolean) -> Unit,
    caption: @Composable (isFocused: Boolean) -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    Column(
        verticalArrangement = Arrangement.spacedBy(CaptionGap),
        modifier =
            modifier
                .width(width)
                .combinedClickable(
                    interactionSource = interactions,
                    indication = null,
                    role = Role.Button,
                    onLongClickLabel = onLongClick?.let { stringResource(Res.string.home_opens_book) },
                    onLongClick = onLongClick,
                    onClick = onClick,
                ).semantics { contentDescription = spoken },
    ) {
        picture(isFocused)
        Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).clearAndSetSemantics {}) {
            caption(isFocused)
        }
    }
}

/**
 * Only the book with the focus says its title: the covers of the others do. OK plays a story, whose book is a long press
 * away, and opens a book.
 */
@Composable
private fun BookItem(
    book: TvBook,
    actions: RowActions,
    modifier: Modifier,
) {
    val byline = book.byline()
    val heard = book.inProgress?.let { stringResource(Res.string.library_card_progress_a11y, it.percent) }
    val open = { actions.openBook(book.id) }
    RowItem(
        spoken = listOfNotNull(book.name, byline, heard).joinToString(),
        onClick = book.entryId?.let { { actions.playPart(it, book.title) } } ?: open,
        onLongClick = open.takeIf { book.entryId != null },
        modifier = modifier,
        picture = { isFocused ->
            TvCover(book, size = TvRowCover, isFocused = isFocused) { book.inProgress?.let { CoverBar(it.fraction) } }
        },
        caption = { isFocused -> if (isFocused) Caption(book.name, byline) },
    )
}

@Composable
internal fun ShelfItem(
    shelf: Shelf,
    onClick: () -> Unit,
    modifier: Modifier,
    size: Dp = TvRowCover,
) {
    val count = bookCount(shelf.bookCount)
    RowItem(
        spoken = "${shelf.name}, $count",
        onClick = onClick,
        modifier = modifier,
        width = size,
        picture = { isFocused ->
            ShelfCoverMosaic(
                covers = shelf.covers,
                modifier = Modifier.size(size).focusLift(isFocused).focusRing(isFocused, MosaicCorner),
            )
        },
        // Four small covers don't say what a shelf is, so its name is always there.
        caption = { isFocused -> Caption(title = shelf.name, under = count, isQuiet = !isFocused, titleLines = 1) },
    )
}

/** The corner [ShelfCoverMosaic] cuts itself to (`shapes.extraLarge`). */
internal val MosaicCorner = 28.dp

/** What somebody else is listening to, with their face on it. */
@Composable
private fun ListenerItem(
    session: CurrentlyListeningUiSession,
    actions: RowActions,
    modifier: Modifier,
) {
    val firstName = session.displayName.substringBefore(' ')
    val book =
        TvBook(
            id = session.bookId,
            title = session.bookTitle,
            authors = session.authorName,
            coverPath = session.coverPath,
            coverHash = session.coverHash,
        )
    RowItem(
        spoken = stringResource(Res.string.tv_listener_a11y, session.displayName, session.bookTitle),
        onClick = { actions.openBook(session.bookId) },
        modifier = modifier,
        picture = { isFocused ->
            TvCover(book, size = TvRowCover, isFocused = isFocused) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 7.dp, y = 7.dp)
                        .background(MaterialTheme.colorScheme.surface, CircleShape)
                        .padding(4.dp),
                ) { actions.avatar(session.userId, session.displayName, AvatarSize.Small) }
            }
        },
        caption = { isFocused ->
            Caption(
                title = firstName,
                under = if (isFocused) session.bookTitle else null,
                isQuiet = !isFocused,
                titleLines = 1,
            )
        },
    )
}

/** "14 books", or "1 book". */
@Composable
internal fun bookCount(count: Int): String =
    if (count == 1) {
        stringResource(Res.string.home_shelf_one_book)
    } else {
        stringResource(Res.string.home_shelf_books_count, count)
    }

@Composable
internal fun Caption(
    title: String,
    under: String?,
    isQuiet: Boolean = false,
    titleLines: Int = TITLE_LINES,
    titleStyle: TextStyle = TvText.label,
) {
    Text(
        text = title,
        style = titleStyle,
        color = if (isQuiet) quietColor() else MaterialTheme.colorScheme.onSurface,
        maxLines = titleLines,
        overflow = TextOverflow.Ellipsis,
    )
    if (under != null) {
        Text(text = under, style = TvText.small, color = quietColor(), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The end of a row that goes on elsewhere. */
@Composable
private fun SeeAllTile(
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val content = focusedContent(isFocused)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        modifier =
            modifier
                .size(TvRowCover)
                .focusLift(isFocused)
                .background(focusContainer(isFocused), RoundedCornerShape(TileCorner))
                .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick),
    ) {
        Icon(
            imageVector = ListenUpIcons.ArrowForward,
            contentDescription = null,
            tint = content,
            modifier = Modifier.size(24.dp),
        )
        Text(stringResource(Res.string.common_see_all), style = TvText.label, color = content)
    }
}
