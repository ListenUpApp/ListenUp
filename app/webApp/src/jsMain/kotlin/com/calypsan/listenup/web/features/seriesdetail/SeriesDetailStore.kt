package com.calypsan.listenup.web.features.seriesdetail

import com.calypsan.listenup.web.nav.RouteSession
import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.client.presentation.seriesdetail.OrderMade
import com.calypsan.listenup.client.presentation.seriesdetail.OrderUndoToken
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailEvent
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesEvent
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.Koin

/**
 * An open Series Detail state stream, plus the teardown for it.
 *
 * Mirrors [com.calypsan.listenup.web.features.contributordetail.ContributorDetailSession]: a
 * browser has no `ViewModelStore` to hand a ViewModel's lifetime to, so the page owns it — a
 * session opens when the browser starts showing a series and closes when it stops.
 */
class SeriesDetailSession(
    val state: StateFlow<SeriesDetailUiState>,
    /** An order was followed: confirm it, with Undo. */
    val events: Flow<SeriesDetailEvent>,
    /** An order was made here: open its editor. */
    val orderMade: Flow<OrderMade>,
    /** The "Add sub-series" dialog the page's tile opens (editors only). */
    val addSubSeries: StateFlow<AddSubSeriesUiState>,
    /** Fold or unfold one sub-series' group of books. */
    val onToggleSection: (seriesId: String) -> Unit,
    /** Show the order with this id without following it. Called as the page opens, when the route names one. */
    val onLookAtOrder: (orderId: String) -> Unit = {},
    /** Follow a reading order on this series. */
    val onChooseOrder: (SeriesOrderChoiceUi) -> Unit,
    /** Take back the pick a confirmation came with. */
    val onUndoChoice: (OrderUndoToken) -> Unit,
    /** Fold or unfold "Not in this order". */
    val onToggleNotInOrder: () -> Unit,
    /** Open the "New reading order" dialog. */
    val onOpenNewOrder: () -> Unit,
    /** Make an order by this name, follow it, and open its editor. */
    val onCreateOrder: (name: String) -> Unit,
    /** The name is being typed again: take its error away. */
    val onClearNewOrderError: () -> Unit,
    /** Close the "New reading order" dialog. */
    val onDismissNewOrder: () -> Unit,
    /** Every event of the "Add sub-series" dialog. */
    val onAddSubSeriesEvent: (AddSubSeriesEvent) -> Unit,
    override val close: () -> Unit,
) : RouteSession

/**
 * How the page gets its state. Production resolves the real ViewModel out of the client graph
 * ([graphSeriesDetail]); specs hand over a fixed state instead, so the hero,
 * the reading order and the resume target can be driven without a database behind them.
 */
typealias OpenSeriesDetail = (seriesId: String) -> SeriesDetailSession

/**
 * The production source: the shared [SeriesDetailViewModel], resolved from the started Koin graph
 * and pointed at [seriesId].
 *
 * The ViewModel goes into a [ViewModelStore] of its own, for the same reason
 * [com.calypsan.listenup.web.features.bookdetail.graphBookDetail] does: clearing the store is the
 * only sanctioned way to end a ViewModel's `viewModelScope`, and here that scope is one visited
 * series.
 */
fun graphSeriesDetail(koin: Koin): OpenSeriesDetail =
    { seriesId ->
        val viewModel = koin.get<SeriesDetailViewModel>()
        val store = ViewModelStore().apply { put(seriesId, viewModel) }
        viewModel.loadSeries(seriesId)
        SeriesDetailSession(
            state = viewModel.state,
            events = viewModel.events,
            orderMade = viewModel.orderMade,
            addSubSeries = viewModel.addSubSeries,
            onToggleSection = viewModel::toggleSection,
            onLookAtOrder = { orderId -> viewModel.lookAtOrder(seriesId, orderId) },
            onChooseOrder = viewModel::chooseOrder,
            onUndoChoice = viewModel::undoChoice,
            onToggleNotInOrder = viewModel::toggleNotInOrder,
            onOpenNewOrder = viewModel::openNewOrder,
            onCreateOrder = viewModel::createOrder,
            onClearNewOrderError = viewModel::clearNewOrderError,
            onDismissNewOrder = viewModel::dismissNewOrder,
            onAddSubSeriesEvent = viewModel::onAddSubSeriesEvent,
            close = store::clear,
        )
    }
