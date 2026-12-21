package com.calypsan.listenup.client.features.seriesdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState

/** Where the look a series page was opened for has got to. */
private enum class Look { NotShownYet, Showing, Ended }

/**
 * Opens [seriesId] with [onLookAt] when the page is to show [lookAtOrderId] without following it, else with [onLoad].
 *
 * A look that has ended stays ended, even on a page rebuilt after its process was killed: the route still names the
 * order, so the page's own saved state remembers. The route itself can't drop it, since a changed route is a new page,
 * with a new view model. Only a loaded page ends a look: one that loads again is still looking.
 */
@Composable
internal fun OpenSeriesPage(
    seriesId: String,
    lookAtOrderId: String?,
    state: SeriesDetailUiState,
    onLoad: (seriesId: String) -> Unit,
    onLookAt: (seriesId: String, orderId: String) -> Unit,
) {
    var look by rememberSaveable(seriesId, lookAtOrderId) { mutableStateOf(Look.NotShownYet) }
    LaunchedEffect(seriesId, lookAtOrderId) {
        if (lookAtOrderId == null || look == Look.Ended) onLoad(seriesId) else onLookAt(seriesId, lookAtOrderId)
    }

    val isLooking = (state as? SeriesDetailUiState.Ready)?.run { order.justLooking != null }
    LaunchedEffect(isLooking) {
        when {
            isLooking == true && look == Look.NotShownYet -> look = Look.Showing
            isLooking == false && look == Look.Showing -> look = Look.Ended
        }
    }
}
