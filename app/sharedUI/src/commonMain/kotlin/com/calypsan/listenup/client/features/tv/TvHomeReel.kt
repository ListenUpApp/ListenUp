package com.calypsan.listenup.client.features.tv

import androidx.compose.animation.core.animateDpAsState
import kotlin.time.Duration.Companion.milliseconds
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.motion.LocalReduceMotion
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.features.nowplaying.spokenDuration
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_narrated_by_value
import listenup.composeapp.generated.resources.book_narrated_by_ai
import listenup.composeapp.generated.resources.book_time_left
import listenup.composeapp.generated.resources.home_needs_connection
import listenup.composeapp.generated.resources.home_next_in_order
import listenup.composeapp.generated.resources.home_opens_book
import listenup.composeapp.generated.resources.player_mini_paused
import listenup.composeapp.generated.resources.player_now_playing
import listenup.composeapp.generated.resources.tv_you_finished
import org.jetbrains.compose.resources.stringResource

private val WaitingCover = 170.dp
private val WaitingGap = 28.dp
private val WordsGap = 32.dp
private val WordsWidth = 300.dp
private val LineWidth = 230.dp
private const val WAITING_ALPHA = 0.8f
private const val LONG_TITLE_LINES = 3
private const val FROM_LINES = 2

/** What the large place needs from the page around it. */
internal data class ReelActions(
    /** Plays a book from where they were: partway through a part of it, that goes on. */
    val play: (bookId: String) -> Unit,
    /** Plays a book as the whole book, though they were in a part of it. */
    val playWholeBook: (bookId: String) -> Unit,
    /** Plays a part of a book, by its entry in a reading order. */
    val playPart: (entryId: String, bookTitle: String) -> Unit,
    val open: (bookId: String) -> Unit,
)

/**
 * The books already chosen, one of them large with its words beside it. The one with the focus always stands in the
 * same place, and the others move past it, so OK always means the book in the corner of the eye.
 *
 * @param up Where Up goes from here.
 */
@Composable
internal fun TvHomeReel(
    reel: TvReel,
    row: String,
    places: TvPlaces,
    cover: Dp,
    canPlay: Boolean,
    up: FocusRequester,
    actions: ReelActions,
) {
    val keys = reel.books.map { it.book.key }
    val placeKey = places.itemOf(row, keys)
    val openIndex = keys.indexOf(placeKey)
    val shift by animateDpAsState(
        targetValue = (WaitingCover + WaitingGap) * openIndex,
        animationSpec = if (LocalReduceMotion.current) snap() else MaterialTheme.motionScheme.defaultSpatialSpec(),
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(WaitingGap),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .fillMaxWidth()
                .height(cover)
                .tvRow(places, row)
                .wrapContentWidth(Alignment.Start, unbounded = true)
                .offset { IntOffset(x = -shift.roundToPx(), y = 0) }
                .padding(start = TvEdge),
    ) {
        reel.books.forEachIndexed { index, book ->
            val key = book.book.key
            ReelItem(
                book = book,
                isOpen = index == openIndex,
                playsOnOk = reel.kind == TvReel.Kind.ContinueListening || book.book.entryId != null,
                canPlay = canPlay,
                cover = cover,
                actions = actions,
                modifier =
                    Modifier
                        .tvItem(
                            places = places,
                            row = row,
                            item = key,
                            isPlace = key == placeKey,
                            ends = RowEnds(index, keys.size),
                        ).focusProperties { this.up = up },
            )
        }
    }
}

@Composable
private fun ReelItem(
    book: TvReelBook,
    isOpen: Boolean,
    playsOnOk: Boolean,
    canPlay: Boolean,
    cover: Dp,
    actions: ReelActions,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val size by animateDpAsState(
        targetValue = if (isOpen) cover else WaitingCover,
        animationSpec = if (LocalReduceMotion.current) snap() else MaterialTheme.motionScheme.defaultSpatialSpec(),
    )
    val waiting by animateFloatAsState(if (isOpen) 1f else WAITING_ALPHA)
    val id = book.book.id
    val play = {
        val entryId = book.book.entryId
        when {
            entryId != null -> actions.playPart(entryId, book.book.title)
            book.comesNext -> actions.playWholeBook(id)
            else -> actions.play(id)
        }
    }
    val spoken = book.spoken()
    Row(
        horizontalArrangement = Arrangement.spacedBy(WordsGap),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .combinedClickable(
                    interactionSource = interactions,
                    indication = null,
                    role = Role.Button,
                    onLongClickLabel = stringResource(Res.string.home_opens_book),
                    onLongClick = { actions.open(id) },
                    onClick = { if (playsOnOk) play() else actions.open(id) },
                ).semantics { contentDescription = spoken },
    ) {
        TvCover(
            book = book.book,
            size = size,
            isFocused = isFocused,
            modifier = Modifier.graphicsLayer { alpha = waiting },
        ) {
            if (isOpen && playsOnOk && canPlay) PlaySign()
            if (!isOpen && book.place != null) CoverBar(book.place.progress)
        }
        if (isOpen) ReelWords(book)
    }
}

/** The sign that OK plays this. Without it OK opens, but for a story in one of the rows below. */
@Composable
private fun BoxScope.PlaySign() {
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .align(Alignment.BottomStart)
                .padding(12.dp)
                .size(48.dp)
                .background(MaterialTheme.colorScheme.onSurface, CircleShape),
    ) {
        Icon(
            imageVector = ListenUpIcons.PlayArrowFilled,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.surface,
            modifier = Modifier.size(30.dp),
        )
    }
}

/** How far along a waiting book is, on a dark bed so that it shows on any cover. */
@Composable
internal fun BoxScope.CoverBar(progress: Float) {
    val bed = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.82f)
    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .padding(horizontal = 9.dp, vertical = 9.dp)
            .background(bed, RoundedCornerShape(5.dp))
            .padding(2.5.dp),
    ) {
        TvLine(progress = { progress }, height = 5.dp, track = bed)
    }
}

@Composable
private fun ReelWords(book: TvReelBook) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        // The row says all of this in one breath.
        modifier = Modifier.width(WordsWidth).clearAndSetSemantics {},
    ) {
        book.note?.let { ReelNote(it) }
        Text(
            text = book.book.name,
            style = titleStyleFor(book.book.name),
            maxLines = LONG_TITLE_LINES,
            overflow = TextOverflow.Ellipsis,
        )
        val leavesNoRoom = isLargeText() && book.book.name.length > LONG_TITLE
        book.book.byline()?.let { byline ->
            Text(
                text = byline,
                style = TvText.lead,
                color = quietColor(),
                maxLines = if (book.book.part == null || leavesNoRoom) 1 else FROM_LINES,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when (val place = book.place) {
            null -> {
                book.durationMs?.let { Text(shortDuration(it), style = TvText.label, color = quietColor()) }
            }

            else -> {
                TvLine(progress = { place.progress }, modifier = Modifier.padding(top = 7.dp).width(LineWidth))
                Text(stringResource(Res.string.book_time_left, shortDuration(place.leftMs)), style = TvText.label)
            }
        }
        (book.note as? TvNote.NextIn)?.let { next ->
            Text(
                stringResource(Res.string.tv_you_finished, next.finishedTitle),
                style = TvText.small,
                color = quietColor(),
            )
        }
    }
}

@Composable
private fun ReelNote(note: TvNote) {
    val icon =
        when (note) {
            TvNote.Paused -> ListenUpIcons.PauseFilled
            TvNote.NeedsConnection -> ListenUpIcons.CloudOff
            TvNote.NowPlaying, TvNote.NarratedByAi, is TvNote.NarratedBy, is TvNote.NextIn -> null
        }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (note == TvNote.NowPlaying) PlayingBars()
        if (icon !=
            null
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = quietColor(),
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = note.words(),
            style = TvText.label,
            color = quietColor(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TvNote.words(): String =
    when (this) {
        TvNote.NowPlaying -> stringResource(Res.string.player_now_playing)
        TvNote.Paused -> stringResource(Res.string.player_mini_paused)
        TvNote.NeedsConnection -> stringResource(Res.string.home_needs_connection)
        is TvNote.NarratedBy -> stringResource(Res.string.book_detail_narrated_by_value, names)
        TvNote.NarratedByAi -> stringResource(Res.string.book_narrated_by_ai)
        is TvNote.NextIn -> stringResource(Res.string.home_next_in_order, name)
    }

@Composable
private fun TvReelBook.spoken(): String =
    listOfNotNull(
        book.name,
        book.byline(),
        note?.words(),
        place?.let { stringResource(Res.string.book_time_left, spokenDuration(it.leftMs.milliseconds)) },
    ).joinToString()

private const val LONG_TITLE = 34

/** A long title steps down one size rather than lose its end. */
@Composable
private fun titleStyleFor(title: String) = if (title.length > LONG_TITLE) TvText.head else TvText.title
