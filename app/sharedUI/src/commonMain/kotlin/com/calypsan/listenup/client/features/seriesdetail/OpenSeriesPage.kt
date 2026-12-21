package com.calypsan.listenup.client.features.seriesdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach

/**
 * The look a series page was opened for: showing one of its orders without following it.
 *
 * A look that has ended stays ended, even on a page rebuilt after its process was killed: the route still names the
 * order, so the page's own saved state remembers. The route itself can't drop it, since a changed route is a new page,
 * with a new view model.
 */
@Stable
internal class SeriesPageLook(
    stage: MutableState<Stage>,
) {
    /** Where the look has got to. */
    enum class Stage { NotShownYet, Showing, Ended }

    private var stage by stage

    val hasEnded: Boolean get() = stage == Stage.Ended

    /** Takes in whether the page, once loaded, shows the order without following it. */
    fun update(isLooking: Boolean) {
        when {
            isLooking && stage == Stage.NotShownYet -> stage = Stage.Showing
            !isLooking && stage == Stage.Showing -> end()
        }
    }

    fun end() {
        stage = Stage.Ended
    }
}

/** The [SeriesPageLook] of the page opened on [seriesId] with [lookAtOrderId]. */
@Composable
internal fun rememberSeriesPageLook(
    seriesId: String,
    lookAtOrderId: String?,
): SeriesPageLook {
    val stage = rememberSaveable(seriesId, lookAtOrderId) { mutableStateOf(SeriesPageLook.Stage.NotShownYet) }
    return remember(stage) { SeriesPageLook(stage) }
}

/**
 * These events, ending [look] when the reader follows an order here. The page's state can't always say so: when they
 * already followed the order it was opened to look at, the look never showed.
 */
internal fun Flow<SeriesDetailEvent>.ending(look: SeriesPageLook): Flow<SeriesDetailEvent> =
    onEach { event -> if (event is SeriesDetailEvent.OrderFollowed) look.end() }

/**
 * Opens [seriesId] with [onLookAt] when the page is to show [lookAtOrderId] without following it, else with [onLoad];
 * then keeps [look] up with [state]. Only a loaded page ends a look: one that loads again is still looking.
 */
@Composable
internal fun OpenSeriesPage(
    seriesId: String,
    lookAtOrderId: String?,
    look: SeriesPageLook,
    state: SeriesDetailUiState,
    onLoad: (seriesId: String) -> Unit,
    onLookAt: (seriesId: String, orderId: String) -> Unit,
) {
    LaunchedEffect(seriesId, lookAtOrderId) {
        if (lookAtOrderId == null || look.hasEnded) onLoad(seriesId) else onLookAt(seriesId, lookAtOrderId)
    }

    val isLooking = (state as? SeriesDetailUiState.Ready)?.run { order.justLooking != null }
    LaunchedEffect(look, isLooking) { if (isLooking != null) look.update(isLooking) }
}
