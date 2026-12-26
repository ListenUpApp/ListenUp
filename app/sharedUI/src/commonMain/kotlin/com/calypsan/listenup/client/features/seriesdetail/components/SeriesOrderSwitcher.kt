package com.calypsan.listenup.client.features.seriesdetail.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.ButtonGroupChoice
import com.calypsan.listenup.client.design.components.ButtonGroupMenu
import com.calypsan.listenup.client.design.components.ConnectedSelectButtonGroup
import com.calypsan.listenup.client.design.components.ExplainedOption
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.components.UnavailableReason
import com.calypsan.listenup.client.design.components.reason
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.text.LayoutEnd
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
import listenup.composeapp.generated.resources.server_support_learn_more
import listenup.composeapp.generated.resources.server_support_option_order_editing
import org.jetbrains.compose.resources.stringResource

/**
 * Picks the order a series page lists its books in, and says where that order comes from.
 *
 * Series, Publication and one user-made order share a connected button group; the rest are in the sheet behind
 * that order's ▾. Where the three can't share a row — a large font — one full-width "Order: …" button opens the
 * sheet instead. Until someone has made an order, a reader who may has a + beside the two; from then on, making
 * one is in the sheet.
 *
 * An order the page only shows, without the reader following it, is outlined, not selected, and a note says so with
 * Follow beside it.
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
    val offersNew = state.canMakeOrders && state.order.groups.isEmpty()
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        // As wide as the buttons, so that the reason ends under the +, wherever that stands.
        Column(
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            horizontalAlignment = Alignment.End,
        ) {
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
                if (offersNew) {
                    ExplainedOption(
                        name = stringResource(Res.string.server_support_option_order_editing),
                        availability = state.makingOrders,
                    ) { explain ->
                        NewOrderButton(
                            label = state.newOrderLabel(),
                            whyGrayed = state.makingOrders.reason(),
                            onClick = explain ?: actions.onNewOrder,
                        )
                    }
                }
            }
            if (offersNew) {
                UnavailableReason(
                    availability = state.makingOrders,
                    // The + speaks it.
                    modifier = Modifier.semantics { hideFromAccessibility() },
                    textAlign = TextAlign.LayoutEnd,
                )
            }
        }
        state.order.justLooking?.let { look ->
            JustLookingNote(
                look = look,
                orderName = state.order.selectedName(),
                onFollow = { actions.onChooseOrder(state.order.selected) },
            )
        }
        SeriesOrderSource(state = state, onSeriesClick = actions.onSeriesClick, onEditOrder = actions.onEditOrder)
    }
}

/** @param whyGrayed what it waits for, while it only looks disabled: a tap then explains, and TalkBack says it. */
@Composable
private fun NewOrderButton(
    label: String,
    whyGrayed: String?,
    onClick: () -> Unit,
) {
    val haptics = LocalHaptics.current
    val colors = IconButtonDefaults.filledTonalIconButtonColors()
    val learnMore = stringResource(Res.string.server_support_learn_more)
    FilledTonalIconButton(
        onClick = {
            haptics.press()
            onClick()
        },
        modifier =
            Modifier.size(MinTouchTarget).semantics {
                if (whyGrayed != null) {
                    stateDescription = whyGrayed
                    onClick(label = learnMore, action = null)
                }
            },
        colors =
            if (whyGrayed != null) {
                colors.copy(
                    containerColor = colors.disabledContainerColor,
                    contentColor = colors.disabledContentColor,
                )
            } else {
                colors
            },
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
    val userMade = order.featured?.toChoice(isPreviewed = order.justLooking != null, onOpenSheet = openFromMenu)
    ConnectedSelectButtonGroup(
        choices = builtIn + listOfNotNull(userMade),
        selected = order.followed(),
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
private fun SeriesOrderOptionUi.toChoice(
    isPreviewed: Boolean,
    onOpenSheet: () -> Unit,
): ButtonGroupChoice<SeriesOrderChoiceUi> =
    ButtonGroupChoice(
        value = SeriesOrderChoiceUi.UserMade(orderId),
        label = name,
        menu =
            ButtonGroupMenu(
                label = stringResource(Res.string.series_order_all),
                actionLabel = stringResource(Res.string.series_order_choose_another_a11y),
                onOpen = onOpenSheet,
            ),
        isPreviewed = isPreviewed,
    )

@Composable
private fun SeriesOrderUi.selectedName(): String = selected.name(userMade = featured?.name)

/** What the choice is called: a built-in order's own name, or [userMade] for one that someone made. */
@Composable
internal fun SeriesOrderChoiceUi.name(userMade: String?): String =
    when (this) {
        is SeriesOrderChoiceUi.Series -> stringResource(Res.string.series_order_series)
        is SeriesOrderChoiceUi.Publication -> stringResource(Res.string.series_order_publication)
        is SeriesOrderChoiceUi.UserMade -> userMade.orEmpty()
    }
