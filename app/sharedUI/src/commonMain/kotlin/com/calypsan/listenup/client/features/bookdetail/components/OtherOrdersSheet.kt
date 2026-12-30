package com.calypsan.listenup.client.features.bookdetail.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.AdaptiveSheet
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.theme.extendedColors
import com.calypsan.listenup.client.domain.model.BookOrderRow
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_order_row_parts_by
import listenup.composeapp.generated.resources.book_order_row_place
import listenup.composeapp.generated.resources.book_order_row_place_by
import listenup.composeapp.generated.resources.series_order_following_on
import listenup.composeapp.generated.resources.series_order_made_for
import listenup.composeapp.generated.resources.series_order_sheet_title
import org.jetbrains.compose.resources.stringResource

/**
 * The reading orders that hold the book and the reader doesn't follow for it, under the series each was made for.
 * [onOpen] is a look at one on its series page, not a choice to follow it.
 */
@Composable
internal fun OtherOrdersSheet(
    orders: List<BookOrderRow>,
    onOpen: (BookOrderRow) -> Unit,
    onDismiss: () -> Unit,
) {
    AdaptiveSheet(
        title = stringResource(Res.string.series_order_sheet_title),
        onDismiss = onDismiss,
    ) { _ ->
        orders.groupBy { it.seriesId }.values.forEach { group ->
            Text(
                text = stringResource(Res.string.series_order_made_for, group.first().seriesName),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = Spacing.md, bottom = Spacing.xs).semantics { heading() },
            )
            group.forEach { order -> OtherOrderRow(order = order, onClick = { onOpen(order) }) }
        }
    }
}

@Composable
private fun OtherOrderRow(
    order: BookOrderRow,
    onClick: () -> Unit,
) {
    val haptics = LocalHaptics.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .clickable(role = Role.Button) {
                    haptics.press()
                    onClick()
                }.heightIn(min = RowMinHeight)
                .padding(vertical = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = order.orderName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(text = placeLabel(order), style = MaterialTheme.typography.bodyMedium, color = muted)
            order.followingOn?.let { FollowingOn(it) }
        }
        Icon(ListenUpIcons.KeyboardArrowRightFilled, contentDescription = null, tint = muted)
    }
}

/**
 * "Book 9 of 18 · by Jess", or only the place while its maker's name hasn't synced. An order that holds parts of the
 * book has their names for its place.
 */
@Composable
private fun placeLabel(order: BookOrderRow): String {
    val maker = order.makerName
    val names = partNames(order.parts)
    return when {
        names != null && maker != null -> stringResource(Res.string.book_order_row_parts_by, names, maker)
        names != null -> names
        maker != null -> stringResource(Res.string.book_order_row_place_by, order.number, order.total, maker)
        else -> stringResource(Res.string.book_order_row_place, order.number, order.total)
    }
}

/** The reader follows this order already, on another series: "Following on The Stormlight Archive". */
@Composable
private fun FollowingOn(seriesName: String) {
    val color = MaterialTheme.extendedColors.success
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = ListenUpIcons.CheckFilled,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(FollowingIcon),
        )
        Text(
            text = stringResource(Res.string.series_order_following_on, seriesName),
            style = MaterialTheme.typography.labelLarge,
            color = color,
        )
    }
}

private val RowMinHeight = 72.dp
private val FollowingIcon = 18.dp
