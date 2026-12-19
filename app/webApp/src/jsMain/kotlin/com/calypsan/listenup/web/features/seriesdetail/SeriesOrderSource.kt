package com.calypsan.listenup.web.features.seriesdetail

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.web.design.AppLink
import com.calypsan.listenup.web.nav.Routes
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Text

/**
 * What the order button can't say: who made the order and how much of the page it covers; or, for one made for a
 * series above, how much of it is here and the way to the whole of it. When the choice itself comes from a series
 * above, it says that too, unless the order's own line already names that series.
 */
@Composable
internal fun SeriesOrderSource(
    state: SeriesDetailUiState.Ready,
    onOpenSeries: (String) -> Unit,
) {
    val list = state.order.list as? SeriesOrderList.Numbered
    val fullOrderOn = list?.fullOrderOn
    val followedOn = state.order.inheritedFrom?.takeIf { it != fullOrderOn }
    if (list == null && followedOn == null) return

    Div(attrs = { classes("sd-ord-src") }) {
        followedOn?.let { series -> P { Text(followingOn(series.name)) } }
        when {
            list == null -> {}

            fullOrderOn == null -> {
                P { Text(ownOrderLine(state, list)) }
            }

            else -> {
                P { Text(shareOfFullOrder(list, state.seriesName)) }
                AppLink(
                    href = Routes.series(fullOrderOn.id).toUrl(),
                    onOpen = { onOpenSeries(fullOrderOn.id) },
                    attrs = { classes("sd-ord-full") },
                ) { Text("See the full order on ${fullOrderOn.name}") }
            }
        }
    }
}
