package com.calypsan.listenup.web.features.seriesdetail

import com.calypsan.listenup.client.presentation.seriesdetail.OrderMade
import com.calypsan.listenup.client.presentation.seriesdetail.OrderUndoToken
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailEvent
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesEvent
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesUiState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow

/** A session over a state that never changes — the shape specs use in place of the graph. */
fun fixedSeriesDetail(
    state: SeriesDetailUiState,
    addSubSeries: AddSubSeriesUiState = AddSubSeriesUiState.Closed(),
    events: Flow<SeriesDetailEvent> = emptyFlow(),
    orderMade: Flow<OrderMade> = emptyFlow(),
    onToggleSection: (String) -> Unit = {},
    onChooseOrder: (SeriesOrderChoiceUi) -> Unit = {},
    onUndoChoice: (OrderUndoToken) -> Unit = {},
    onToggleNotInOrder: () -> Unit = {},
    onAddSubSeriesEvent: (AddSubSeriesEvent) -> Unit = {},
): OpenSeriesDetail =
    {
        SeriesDetailSession(
            state = MutableStateFlow(state),
            events = events,
            orderMade = orderMade,
            addSubSeries = MutableStateFlow(addSubSeries),
            onToggleSection = onToggleSection,
            onLookAtOrder = {},
            onChooseOrder = onChooseOrder,
            onUndoChoice = onUndoChoice,
            onToggleNotInOrder = onToggleNotInOrder,
            onOpenNewOrder = {},
            onCreateOrder = {},
            onClearNewOrderError = {},
            onDismissNewOrder = {},
            onAddSubSeriesEvent = onAddSubSeriesEvent,
            close = {},
        )
    }
