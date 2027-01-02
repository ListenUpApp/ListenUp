package com.calypsan.listenup.client.features.seriesdetail.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.segmentShape
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_collapse
import listenup.composeapp.generated.resources.common_collapsed
import listenup.composeapp.generated.resources.common_expand
import listenup.composeapp.generated.resources.common_expanded
import listenup.composeapp.generated.resources.series_order_not_in
import listenup.composeapp.generated.resources.series_order_undated
import org.jetbrains.compose.resources.stringResource

/** Publication order: one flat list, each book under the year it came out. */
internal fun LazyGridScope.publicationBooks(
    state: SeriesDetailUiState.Ready,
    list: SeriesOrderList.ByPublication,
    layout: SeriesBookLayout,
    onBookClick: (String) -> Unit,
    gutter: Dp,
) {
    items(
        items = list.rows,
        key = { "publication/${it.book.id.value}" },
        contentType = { layout },
    ) { row ->
        SeriesBookItem(
            state = state,
            book = row.book,
            overline = row.year?.toString() ?: stringResource(Res.string.series_order_undated),
            layout = layout,
            onBookClick = onBookClick,
            gutter = gutter,
        )
    }
}

/**
 * A user-made order: its books, each with its place in the whole of it, then the page's other books in a group of
 * their own that folds. A row is keyed by its place in the order, because an order may hold a book twice.
 *
 * @param headingGap extra room over the second group's heading, where rows sit closer than headings should.
 */
internal fun LazyGridScope.orderedBooks(
    state: SeriesDetailUiState.Ready,
    list: SeriesOrderList.Numbered,
    layout: SeriesBookLayout,
    actions: SeriesBookListActions,
    gutter: Dp,
    headingGap: Dp,
) {
    itemsIndexed(
        items = list.rows,
        key = { _, row -> "order/${row.entryId}" },
        contentType = { _, _ -> "ordered-$layout" },
    ) { index, row ->
        OrderedBookItem(
            item = orderedBookUi(state, row),
            layout = layout,
            // A part has no page of its own to open: a sheet starts it.
            onClick = {
                if (row.part == null) actions.onBookClick(row.book.id.value) else actions.onPartClick(row.entryId)
            },
            gutter = gutter,
            shape = shapeInGroup(layout, index, list.rows.size),
        )
    }
    if (list.notInOrder.isEmpty()) return
    item(key = "not-in-order", span = { GridItemSpan(maxLineSpan) }, contentType = "not-in-order") {
        NotInOrderHeading(
            list = list,
            onToggle = actions.onToggleNotInOrder,
            modifier = Modifier.padding(start = gutter, end = gutter, top = headingGap),
        )
    }
    if (list.isNotInOrderCollapsed) return
    itemsIndexed(
        items = list.notInOrder,
        key = { _, book -> "outside/${book.id.value}" },
        contentType = { _, _ -> "ordered-$layout" },
    ) { index, book ->
        OrderedBookItem(
            item = unorderedBookUi(state, book),
            layout = layout,
            onClick = { actions.onBookClick(book.id.value) },
            gutter = gutter,
            shape = shapeInGroup(layout, index, list.notInOrder.size),
        )
    }
}

/** Rows join into one group; a card in the wide grid stands by itself. */
@Composable
private fun shapeInGroup(
    layout: SeriesBookLayout,
    index: Int,
    count: Int,
): Shape =
    when (layout) {
        SeriesBookLayout.Rows -> segmentShape(index, count)
        SeriesBookLayout.Cards -> MaterialTheme.shapes.medium
    }

/** "Not in this order", with how many books that is and, while folded, which ones. The whole row folds it. */
@Composable
private fun NotInOrderHeading(
    list: SeriesOrderList.Numbered,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    val isFolded = list.isNotInOrderCollapsed
    val foldState = stringResource(if (isFolded) Res.string.common_collapsed else Res.string.common_expanded)
    val count = bookCountLabel(list.notInOrder.size)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .clickable(
                    onClickLabel =
                        stringResource(
                            if (isFolded) Res.string.common_expand else Res.string.common_collapse,
                        ),
                    role = Role.Button,
                ) {
                    haptics.press()
                    onToggle()
                }.semantics { stateDescription = foldState }
                .heightIn(min = MinTouchTarget)
                .padding(horizontal = Spacing.xs, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(Res.string.series_order_not_in),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = if (isFolded) "$count$META_SEPARATOR${list.notInOrder.joinToString { it.title }}" else count,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = if (isFolded) ListenUpIcons.ExpandMoreFilled else ListenUpIcons.ExpandLessFilled,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
