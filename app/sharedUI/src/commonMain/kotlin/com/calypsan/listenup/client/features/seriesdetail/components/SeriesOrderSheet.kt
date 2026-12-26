package com.calypsan.listenup.client.features.seriesdetail.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.AdaptiveSheet
import com.calypsan.listenup.client.design.components.ListenUpSearchField
import com.calypsan.listenup.client.design.components.UnavailableControl
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.HeroInk
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.isSheetTooShortForFixedParts
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.series_order_edit_a11y
import listenup.composeapp.generated.resources.series_order_new
import listenup.composeapp.generated.resources.series_order_new_for
import listenup.composeapp.generated.resources.series_order_none_yet
import listenup.composeapp.generated.resources.series_order_scope_note
import listenup.composeapp.generated.resources.series_order_search
import listenup.composeapp.generated.resources.series_order_search_no_matches
import listenup.composeapp.generated.resources.series_order_sheet_title
import listenup.composeapp.generated.resources.series_order_visible_note
import listenup.composeapp.generated.resources.server_support_option_order_editing
import org.jetbrains.compose.resources.stringResource

/**
 * Every order this page can be read in, as one set of radio buttons: the built-in two, the page's own, then those
 * of each series above it. Picking one closes the sheet. A long list gets a search field. Whoever may make orders
 * makes one here, and the orders a reader may change have Edit beside them.
 */
@Composable
internal fun SeriesOrderSheet(
    state: SeriesDetailUiState.Ready,
    onChoose: (SeriesOrderChoiceUi) -> Unit,
    onNewOrder: () -> Unit,
    onEditOrder: (orderId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    AdaptiveSheet(
        title = stringResource(Res.string.series_order_sheet_title),
        onDismiss = onDismiss,
        scrollable = false,
    ) { _ ->
        SeriesOrderSheetContent(
            state = state,
            onChoose = onChoose,
            onEditOrder = onEditOrder,
            modifier = Modifier.weight(1f, fill = false),
        ) {
            if (state.canMakeOrders) NewOrderFooter(state = state, onNewOrder = onNewOrder)
        }
    }
}

@Composable
private fun SeriesOrderSheetContent(
    state: SeriesDetailUiState.Ready,
    onChoose: (SeriesOrderChoiceUi) -> Unit,
    onEditOrder: (orderId: String) -> Unit,
    modifier: Modifier = Modifier,
    footer: @Composable () -> Unit,
) {
    val isFooterInList = isSheetTooShortForFixedParts()
    val groups = orderGroups(state)
    val query = rememberTextFieldState()
    val matches = groups.matching(query.text.trim())

    Column(modifier = modifier.fillMaxWidth()) {
        if (state.order.groups.sumOf { it.options.size } > MOST_WITHOUT_SEARCH) {
            ListenUpSearchField(
                state = query,
                onSubmit = {},
                placeholder = stringResource(Res.string.series_order_search, groups.sumOf { it.rows.size }),
                clearable = true,
                modifier = Modifier.padding(vertical = Spacing.md),
            )
        }
        LazyColumn(modifier = Modifier.weight(1f, fill = false).selectableGroup()) {
            matches.forEach { group ->
                orderGroup(
                    group = group,
                    selected = state.order.followed(),
                    onChoose = onChoose,
                    onEditOrder = onEditOrder,
                )
            }
            if (matches.isEmpty()) {
                item(key = "no-matches", contentType = "note") {
                    SheetNote(stringResource(Res.string.series_order_search_no_matches))
                }
            }
            if (state.order.groups.any { !it.isOwn }) {
                item(key = "scope", contentType = "note") {
                    SheetNote(stringResource(Res.string.series_order_scope_note, state.seriesName))
                }
            }
            if (isFooterInList) item(key = "footer", contentType = "footer") { footer() }
        }
        if (!isFooterInList) footer()
    }
}

/** The way to make an order, and who will see it. */
@Composable
private fun NewOrderFooter(
    state: SeriesDetailUiState.Ready,
    onNewOrder: () -> Unit,
) {
    val haptics = LocalHaptics.current
    Column(modifier = Modifier.padding(top = Spacing.sm)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (state.order.groups.isEmpty()) {
            SheetNote(stringResource(Res.string.series_order_none_yet, state.seriesName))
        }
        val button = @Composable {
            FilledTonalButton(
                onClick = {
                    haptics.press()
                    onNewOrder()
                },
                enabled = state.makingOrders.isAvailable,
                modifier = Modifier.padding(top = Spacing.md).fillMaxWidth().heightIn(min = MinTouchTarget),
            ) {
                Icon(
                    ListenUpIcons.AddFilled,
                    contentDescription = null,
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(state.newOrderLabel())
            }
        }
        if (state.makingOrders.isAvailable) {
            button()
        } else {
            UnavailableControl(
                name = state.newOrderLabel(),
                availability = state.makingOrders,
                modifier = Modifier.fillMaxWidth(),
                explainedAs = stringResource(Res.string.server_support_option_order_editing),
                control = button,
            )
        }
        if (state.order.groups.isNotEmpty()) {
            Row(
                modifier = Modifier.padding(Spacing.lg),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Icon(
                    imageVector = ListenUpIcons.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(NOTE_ICON_SIZE),
                )
                Text(
                    text = stringResource(Res.string.series_order_visible_note, state.seriesName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun LazyListScope.orderGroup(
    group: OrderGroup,
    selected: SeriesOrderChoiceUi,
    onChoose: (SeriesOrderChoiceUi) -> Unit,
    onEditOrder: (orderId: String) -> Unit,
) {
    item(key = "group:${group.key}", contentType = "group") { GroupLabel(group.label) }
    items(group.rows, key = { it.key }, contentType = { "order" }) { row ->
        OrderRow(
            row = row,
            isSelected = row.choice == selected,
            onClick = { onChoose(row.choice) },
            onEdit = row.editableOrderId?.let { orderId -> { onEditOrder(orderId) } },
        )
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier =
            Modifier
                .padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.md, bottom = Spacing.xs)
                .semantics { heading() },
    )
}

@Composable
private fun OrderRow(
    row: OrderRowUi,
    isSelected: Boolean,
    onClick: () -> Unit,
    onEdit: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHaptics.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .background(if (isSelected) colors.primaryContainer else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OrderChoice(row = row, isSelected = isSelected, onClick = onClick, modifier = Modifier.weight(1f))
        if (onEdit != null) {
            IconButton(
                onClick = {
                    haptics.press()
                    onEdit()
                },
            ) {
                Icon(
                    ListenUpIcons.EditFilled,
                    contentDescription = stringResource(Res.string.series_order_edit_a11y, row.name),
                    tint = if (isSelected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun OrderChoice(
    row: OrderRowUi,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            modifier
                .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
                .heightIn(min = 64.dp)
                .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        // The row is the radio button; this is its picture.
        RadioButton(selected = isSelected, onClick = null)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = row.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (isSelected) colors.onPrimaryContainer else colors.onSurface,
            )
            Text(
                text = row.detail,
                style = MaterialTheme.typography.bodySmall,
                color = if (isSelected) HeroInk.muted() else colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SheetNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(Spacing.lg),
    )
}

/** Most user-made orders the sheet lists before it offers a search. */
private const val MOST_WITHOUT_SEARCH = 8

private val NOTE_ICON_SIZE = 18.dp

/**
 * "New order for Mistborn" on a sub-series page, so that nobody takes it for one of the series above; else the plain
 * "New reading order".
 */
@Composable
internal fun SeriesDetailUiState.Ready.newOrderLabel(): String =
    newOrderSeriesName?.let { stringResource(Res.string.series_order_new_for, it) }
        ?: stringResource(Res.string.series_order_new)
