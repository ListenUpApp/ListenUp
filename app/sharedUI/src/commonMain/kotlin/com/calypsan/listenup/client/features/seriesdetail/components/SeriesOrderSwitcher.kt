package com.calypsan.listenup.client.features.seriesdetail.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
 * sheet instead.
 */
@Composable
internal fun SeriesOrderSwitcher(
    state: SeriesDetailUiState.Ready,
    onChoose: (SeriesOrderChoiceUi) -> Unit,
    onSeriesClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    var isSheetOpen by rememberSaveable { mutableStateOf(false) }
    val choose = { choice: SeriesOrderChoiceUi ->
        haptics.press()
        onChoose(choice)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        OrderButtonGroup(
            order = state.order,
            onChoose = choose,
            onOpenSheet = { isSheetOpen = true },
        )
        SeriesOrderSource(state = state, onSeriesClick = onSeriesClick)
    }

    if (isSheetOpen) {
        SeriesOrderSheet(
            state = state,
            onChoose = { choice ->
                isSheetOpen = false
                choose(choice)
            },
            onDismiss = { isSheetOpen = false },
        )
    }
}

@Composable
private fun OrderButtonGroup(
    order: SeriesOrderUi,
    onChoose: (SeriesOrderChoiceUi) -> Unit,
    onOpenSheet: () -> Unit,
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
