package com.calypsan.listenup.client.features.seriesdetail.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.BookCoverImage
import com.calypsan.listenup.client.design.components.RestrictedBookMarker
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.HeroInk
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.domain.BookProgress
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_percent
import listenup.composeapp.generated.resources.series_also_in
import listenup.composeapp.generated.resources.series_book_finished
import listenup.composeapp.generated.resources.series_continue_where
import listenup.composeapp.generated.resources.series_order_up_next
import org.jetbrains.compose.resources.stringResource

/**
 * One book of a user-made order as it is drawn.
 *
 * @property number its place in the whole order; null for a book outside it.
 * @property meta the line under the title: "Mistborn Era 1 · Book 3 · 42%".
 * @property isNext whether this is the place Continue resumes.
 */
internal data class OrderedBookUi(
    val book: BookListItem,
    val number: Int?,
    val meta: String,
    val progress: BookProgress.InProgress?,
    val isFinished: Boolean,
    val isNext: Boolean,
)

/** The order's place [row], as the page's progress has it. */
@Composable
internal fun orderedBookUi(
    state: SeriesDetailUiState.Ready,
    row: OrderedBookRow,
): OrderedBookUi {
    // By number, not by book: an order may hold the book Continue resumes twice.
    val isNext = state.resumeBook?.order?.number == row.number
    val progress = state.bookProgress[row.book.id]
    val isFinished = row.book.id in state.finishedBookIds
    val status = statusLabel(progress, isFinished, isNext)
    return OrderedBookUi(
        book = row.book,
        number = row.number,
        meta = listOfNotNull(placeLabel(row.place), status).joinToString(META_SEPARATOR),
        progress = progress,
        isFinished = isFinished,
        isNext = isNext,
    )
}

/** [book] in the "Not in this order" group: no number, and its length until it is begun. */
@Composable
internal fun unorderedBookUi(
    state: SeriesDetailUiState.Ready,
    book: BookListItem,
): OrderedBookUi {
    val progress = state.bookProgress[book.id]
    val isFinished = book.id in state.finishedBookIds
    val isNext = book.id == state.resumeTarget
    val status = statusLabel(progress, isFinished, isNext)
    return OrderedBookUi(
        book = book,
        number = null,
        meta = listOfNotNull(book.formatDuration(), status).joinToString(META_SEPARATOR),
        progress = progress,
        isFinished = isFinished,
        isNext = isNext,
    )
}

/** "Mistborn Era 1 · Book 2", "Also in Cosmere", or the series' name alone. */
@Composable
internal fun placeLabel(place: BookPlaceUi): String {
    val sequence = place.sequence
    return when {
        sequence != null -> stringResource(Res.string.series_continue_where, place.seriesName, sequence)
        place.isAlsoIn -> stringResource(Res.string.series_also_in, place.seriesName)
        else -> place.seriesName
    }
}

/** "Finished", "42%", "Up next", or null for a book not begun. */
@Composable
private fun statusLabel(
    progress: BookProgress.InProgress?,
    isFinished: Boolean,
    isNext: Boolean,
): String? =
    when {
        isFinished -> stringResource(Res.string.series_book_finished)
        progress != null -> stringResource(Res.string.common_percent, progress.percent)
        isNext -> stringResource(Res.string.series_order_up_next)
        else -> null
    }

/** [item] as [layout] draws it: a row on a phone, a cover card in the wide grid. [shape] is the row's in its group. */
@Composable
internal fun OrderedBookItem(
    item: OrderedBookUi,
    layout: SeriesBookLayout,
    onClick: () -> Unit,
    gutter: Dp,
    shape: Shape = MaterialTheme.shapes.medium,
) {
    val haptics = LocalHaptics.current
    val colors = MaterialTheme.colorScheme
    // Once begun, the next book's line gives its progress, and only the row's colour says it is next.
    val spokenState =
        ifOrNull(item.isNext && item.progress != null) {
            stringResource(Res.string.series_order_up_next)
        }
    val modifier =
        Modifier
            .padding(horizontal = gutter)
            .fillMaxWidth()
            .clip(shape)
            .background(if (item.isNext) colors.primaryContainer else colors.surfaceContainerLow)
            .clickable(role = Role.Button) {
                haptics.press()
                onClick()
            }.semantics { spokenState?.let { stateDescription = it } }
    when (layout) {
        SeriesBookLayout.Rows -> OrderedBookRow(item, modifier)
        SeriesBookLayout.Cards -> OrderedBookCard(item, modifier)
    }
}

@Composable
private fun OrderedBookRow(
    item: OrderedBookUi,
    modifier: Modifier,
) {
    Row(
        modifier = modifier.padding(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        PlaceNumber(item, Modifier.widthIn(min = 28.dp))
        Box {
            BookCoverImage(
                bookId = item.book.id.value,
                coverPath = item.book.coverPath,
                coverHash = item.book.coverHash,
                contentDescription = null,
                title = item.book.title,
                author =
                    item.book.authors
                        .firstOrNull()
                        ?.name,
                modifier = Modifier.size(48.dp).clip(MaterialTheme.shapes.small),
            )
            RestrictedBookMarker(
                bookId = item.book.id.value,
                compact = true,
                modifier = Modifier.align(Alignment.TopStart).padding(2.dp),
            )
        }
        OrderedBookText(item, Modifier.weight(1f))
    }
}

@Composable
private fun OrderedBookCard(
    item: OrderedBookUi,
    modifier: Modifier,
) {
    Column(
        modifier = modifier.padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        PlaceNumber(item)
        SeriesBookCardCover(
            book = item.book,
            finished = item.isFinished,
            highlighted = item.isNext && item.progress != null,
        )
        OrderedBookText(item)
    }
}

/** The book's place in the whole order, which is what the list is for; nothing for a book outside it. */
@Composable
private fun PlaceNumber(
    item: OrderedBookUi,
    modifier: Modifier = Modifier,
) {
    if (item.number == null) return
    val colors = MaterialTheme.colorScheme
    Text(
        text = item.number.toString(),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.ExtraBold,
        textAlign = TextAlign.Center,
        color =
            when {
                item.isNext -> colors.onPrimaryContainer
                item.isFinished -> colors.tertiary
                else -> colors.primary
            },
        modifier = modifier,
    )
}

@Composable
private fun OrderedBookText(
    item: OrderedBookUi,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = item.book.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (item.isNext) colors.onPrimaryContainer else colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = item.meta,
            style = MaterialTheme.typography.bodySmall,
            color = if (item.isNext) HeroInk.muted() else colors.onSurfaceVariant,
        )
        if (item.progress != null) {
            LinearProgressIndicator(
                progress = { item.progress.fraction },
                // The default track is the highlighted row's own colour.
                trackColor = if (item.isNext) HeroInk.wash() else ProgressIndicatorDefaults.linearTrackColor,
                modifier =
                    Modifier
                        .padding(top = Spacing.xs)
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
            )
        }
    }
}
