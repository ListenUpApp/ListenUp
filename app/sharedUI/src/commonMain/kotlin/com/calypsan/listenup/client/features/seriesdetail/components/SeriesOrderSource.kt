package com.calypsan.listenup.client.features.seriesdetail.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.calypsan.listenup.client.design.components.TonalLabel
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesCrumb
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderOptionUi
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_edit
import listenup.composeapp.generated.resources.series_order_all_in_here
import listenup.composeapp.generated.resources.series_order_books_on_page
import listenup.composeapp.generated.resources.series_order_by
import listenup.composeapp.generated.resources.series_order_edit_a11y
import listenup.composeapp.generated.resources.series_order_empty
import listenup.composeapp.generated.resources.series_order_following_on
import listenup.composeapp.generated.resources.series_order_from
import listenup.composeapp.generated.resources.series_order_in_here
import listenup.composeapp.generated.resources.series_order_in_here_one
import listenup.composeapp.generated.resources.series_order_see_full
import org.jetbrains.compose.resources.stringResource

/**
 * What the switcher's buttons can't say about the order showing: who made it and how much of the page it covers;
 * or, for one made for a series above, how much of it is here and the way to the whole of it. When the choice
 * itself comes from a series above, it says that too, unless the order's own line already names that series. Whoever
 * may change the page's own order has Edit at the end of its line.
 */
@Composable
internal fun SeriesOrderSource(
    state: SeriesDetailUiState.Ready,
    onSeriesClick: (String) -> Unit,
    onEditOrder: (orderId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val numbered = state.order.list as? SeriesOrderList.Numbered
    val fullOrderOn = numbered?.fullOrderOn
    val followedOn = state.order.inheritedFrom?.takeIf { it != fullOrderOn }
    if (numbered == null && followedOn == null) return

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (followedOn != null) QuietLine(stringResource(Res.string.series_order_following_on, followedOn.name))
        if (numbered != null) {
            if (fullOrderOn != null) {
                FullOrderNote(
                    list = numbered,
                    fullOrderOn = fullOrderOn,
                    pageName = state.seriesName,
                    onSeriesClick = onSeriesClick,
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    QuietLine(ownOrderLine(state, numbered), Modifier.weight(1f))
                    state.order.featured
                        ?.takeIf { it.canEdit }
                        ?.let { EditOrderLink(it, onEditOrder) }
                }
            }
        }
    }
}

@Composable
private fun EditOrderLink(
    order: SeriesOrderOptionUi,
    onEditOrder: (orderId: String) -> Unit,
) {
    val haptics = LocalHaptics.current
    val label = stringResource(Res.string.series_order_edit_a11y, order.name)
    TextButton(
        onClick = {
            haptics.press()
            onEditOrder(order.orderId)
        },
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        Text(stringResource(Res.string.common_edit), modifier = Modifier.clearAndSetSemantics {})
    }
}

/** "By Simon · 12 of 23 books". */
@Composable
private fun ownOrderLine(
    state: SeriesDetailUiState.Ready,
    list: SeriesOrderList.Numbered,
): String {
    val maker =
        state.order.featured
            ?.makerName
            ?.let { stringResource(Res.string.series_order_by, it) }
    val booksInOrder = state.booksInOrder
    val coverage =
        when {
            list.rows.isEmpty() -> {
                stringResource(Res.string.series_order_empty)
            }

            booksInOrder == state.books.size -> {
                bookCountLabel(booksInOrder)
            }

            // All it holds is from outside the series.
            booksInOrder == 0 -> {
                bookCountLabel(list.totalBooks)
            }

            else -> {
                stringResource(Res.string.series_order_books_on_page, booksInOrder, state.books.size)
            }
        }
    return listOfNotNull(maker, coverage).joinToString(META_SEPARATOR)
}

@Composable
private fun FullOrderNote(
    list: SeriesOrderList.Numbered,
    fullOrderOn: SeriesCrumb,
    pageName: String,
    onSeriesClick: (String) -> Unit,
) {
    val haptics = LocalHaptics.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        TonalLabel(
            label = stringResource(Res.string.series_order_from, fullOrderOn.name),
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        Text(
            text = shareOfFullOrder(here = list.booksHere, total = list.totalBooks, pageName = pageName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    TextButton(
        onClick = {
            haptics.press()
            onSeriesClick(fullOrderOn.id)
        },
    ) {
        Text(
            text = stringResource(Res.string.series_order_see_full, fullOrderOn.name),
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(ListenUpIcons.KeyboardArrowRightFilled, contentDescription = null)
    }
}

@Composable
private fun shareOfFullOrder(
    here: Int,
    total: Int,
    pageName: String,
): String =
    when {
        total == 0 -> stringResource(Res.string.series_order_empty)
        here == total -> stringResource(Res.string.series_order_all_in_here, pageName)
        here == 1 -> stringResource(Res.string.series_order_in_here_one, total, pageName)
        else -> stringResource(Res.string.series_order_in_here, here, total, pageName)
    }

@Composable
private fun QuietLine(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = Spacing.xs),
    )
}

/** Between the facts of one line: "By Simon · 12 books". */
internal const val META_SEPARATOR = " · "
