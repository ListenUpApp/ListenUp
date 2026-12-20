package com.calypsan.listenup.client.features.seriesdetail.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.ButtonGroupChoice
import com.calypsan.listenup.client.design.components.ButtonGroupMenu
import com.calypsan.listenup.client.design.components.ConnectedSelectButtonGroup
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderOptionUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderUi
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_series
import listenup.composeapp.generated.resources.series_order_all
import listenup.composeapp.generated.resources.series_order_choose_another_a11y
import listenup.composeapp.generated.resources.series_order_current
import listenup.composeapp.generated.resources.series_order_publication
import listenup.composeapp.generated.resources.series_order_publication_short
import listenup.composeapp.generated.resources.series_order_series
import listenup.composeapp.generated.resources.series_order_switcher_label
import org.jetbrains.compose.resources.stringResource

/**
 * Picks the order a series page lists its books in, and says where that order comes from.
 *
 * Series, Publication and one user-made order share a connected button group; the rest are in the sheet behind
 * that order's ▾. Where the three can't share a row — a large font — one full-width "Order: …" button opens the
 * sheet instead. Until someone has made an order, a reader who may has a + beside the two; from then on, making
 * one is in the sheet.
 *
 * The sheet itself belongs to the page, not here: this scrolls away, and a sheet inside it would close.
 */
@Composable
internal fun SeriesOrderSwitcher(
    state: SeriesDetailUiState.Ready,
    actions: SeriesBookListActions,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OrderButtonGroup(
                order = state.order,
                onChoose = { choice ->
                    haptics.press()
                    actions.onChooseOrder(choice)
                },
                onOpenSheet = actions.onOpenOrders,
                // The group stops growing at its widest; the + stays beside it.
                modifier = Modifier.weight(1f, fill = false),
            )
            if (state.canMakeOrders &&
                state.order.groups.isEmpty()
            ) {
                NewOrderButton(state.newOrderLabel(), actions.onNewOrder)
            }
        }
        SeriesOrderSource(state = state, onSeriesClick = actions.onSeriesClick, onEditOrder = actions.onEditOrder)
    }
}

@Composable
private fun NewOrderButton(
    label: String,
    onClick: () -> Unit,
) {
    val haptics = LocalHaptics.current
    FilledTonalIconButton(
        onClick = {
            haptics.press()
            onClick()
        },
        modifier = Modifier.size(MinTouchTarget),
    ) {
        Icon(ListenUpIcons.AddFilled, contentDescription = label)
    }
}

@Composable
private fun OrderButtonGroup(
    order: SeriesOrderUi,
    onChoose: (SeriesOrderChoiceUi) -> Unit,
    onOpenSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    // The menu's two ways in make no feedback of their own; the full-width button below does.
    val openFromMenu = {
        haptics.press()
        onOpenSheet()
    }
    val builtIn =
        [
            ButtonGroupChoice<SeriesOrderChoiceUi>(
                value = SeriesOrderChoiceUi.Series,
                label = stringResource(Res.string.common_series),
                accessibleLabel = stringResource(Res.string.series_order_series),
            ),
            ButtonGroupChoice<SeriesOrderChoiceUi>(
                value = SeriesOrderChoiceUi.Publication,
                label = stringResource(Res.string.series_order_publication_short),
                accessibleLabel = stringResource(Res.string.series_order_publication),
            ),
        ]
    ConnectedSelectButtonGroup(
        choices = builtIn + listOfNotNull(order.featured?.toChoice(openFromMenu)),
        selected = order.selected,
        onSelect = onChoose,
        groupLabel = stringResource(Res.string.series_order_switcher_label),
        modifier = modifier,
        tooNarrow = {
            ListenUpButton(
                text = stringResource(Res.string.series_order_current, order.selectedName()),
                onClick = onOpenSheet,
                trailingIcon = ListenUpIcons.ExpandMoreFilled,
            )
        },
    )
}

@Composable
private fun SeriesOrderOptionUi.toChoice(onOpenSheet: () -> Unit): ButtonGroupChoice<SeriesOrderChoiceUi> =
    ButtonGroupChoice(
        value = SeriesOrderChoiceUi.UserMade(orderId),
        label = name,
        menu =
            ButtonGroupMenu(
                label = stringResource(Res.string.series_order_all),
                actionLabel = stringResource(Res.string.series_order_choose_another_a11y),
                onOpen = onOpenSheet,
            ),
    )

@Composable
private fun SeriesOrderUi.selectedName(): String =
    when (selected) {
        is SeriesOrderChoiceUi.Series -> stringResource(Res.string.series_order_series)
        is SeriesOrderChoiceUi.Publication -> stringResource(Res.string.series_order_publication)
        is SeriesOrderChoiceUi.UserMade -> featured?.name.orEmpty()
    }
