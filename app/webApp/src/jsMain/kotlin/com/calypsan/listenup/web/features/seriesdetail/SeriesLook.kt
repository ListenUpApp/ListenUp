package com.calypsan.listenup.web.features.seriesdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.nav.Route
import com.calypsan.listenup.web.nav.Router
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.web.nav.editedOrderId
import com.calypsan.listenup.web.nav.lookedAtOrderId
import com.calypsan.listenup.web.nav.rememberSession
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.web.dom.B
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Text

/**
 * The order the address asks one series' page to show without following it (`?order=`), kept in step with the page.
 *
 * Going to the same series with another order, or with none, is a new visit and opens a new session. The end of a look
 * is not: [end] takes the order out of the address, and the session stays, with the Undo it has on offer.
 */
internal class SeriesLook(
    private var orderId: String?,
) {
    /** Which visit this is; the session belongs to one. */
    var visit = 0
        private set

    /** Whether the page has shown the order as one it doesn't follow. */
    var hasBegun = false

    /** Whether the reader has picked an order while looking. */
    var hasPicked = false

    /** The page's address now asks for [asked]. */
    fun onAddress(asked: String?) {
        if (asked == orderId) return
        orderId = asked
        hasBegun = false
        hasPicked = false
        visit++
    }

    /** The look is over: the address no longer names an order, and a reload shows what the reader follows. */
    fun end(
        router: Router,
        seriesId: String,
    ) {
        orderId = null
        hasBegun = false
        hasPicked = false
        router.replace(Routes.series(seriesId))
    }
}

/** What the address of [seriesId]'s page asks to look at. An order's editor is not that page, and changes nothing. */
@Composable
internal fun rememberSeriesLook(
    seriesId: String,
    route: Route,
): SeriesLook {
    val look = remember(seriesId) { SeriesLook(route.lookedAtOrderId()) }
    if (route.editedOrderId() == null) look.onAddress(route.lookedAtOrderId())
    return look
}

/** Opens [seriesId], showing the order the address asks for from the first frame, and collects it. */
@Composable
internal fun seriesDetailSession(
    seriesId: String,
    route: Route,
    look: SeriesLook,
    openSeriesDetail: OpenSeriesDetail,
): SeriesDetailSession =
    rememberSession(seriesId, look.visit) {
        openSeriesDetail(seriesId).also { session -> route.lookedAtOrderId()?.let(session.onLookAtOrder) }
    }

/**
 * Takes the order out of the address once the look is over: the reader picked an order, here or on another device, or
 * the one on show is gone. A page that is loading again is still looking.
 */
@Composable
internal fun EndLookOnceOver(
    look: SeriesLook,
    session: SeriesDetailSession,
    router: Router,
    onOver: () -> Unit,
) {
    val over by rememberUpdatedState(onOver)
    val isAsked = router.current.lookedAtOrderId() != null
    LaunchedEffect(session, isAsked) {
        if (!isAsked) return@LaunchedEffect
        session.state
            .filterIsInstance<SeriesDetailUiState.Ready>()
            .map { it.order.justLooking != null }
            .distinctUntilChanged()
            .collect { isLooking ->
                if (isLooking) {
                    look.hasBegun = true
                } else if (look.hasBegun) {
                    over()
                }
            }
    }
}

/**
 * "Just looking. You follow Ultimate Read Order here.", with Follow beside it: the page shows an order the reader
 * doesn't follow on it.
 */
@Composable
internal fun JustLookingNote(
    state: SeriesDetailUiState.Ready,
    actions: SeriesPageActions,
) {
    val looking = state.order.justLooking ?: return
    Div(attrs = { classes("sd-look") }) {
        P {
            val followed = looking.followed
            if (followed == null) {
                Text(JUST_LOOKING)
            } else {
                Text("$JUST_LOOKING You follow ")
                B { Text(orderName(followed, looking.followedName)) }
                Text(" here.")
            }
        }
        Button(
            kind = ButtonKind.Secondary,
            label = "Follow ${shownOrderName(state)}",
            onClick = { actions.onChooseOrder(state.order.selected) },
        ) { Text("Follow") }
    }
}

/** en.json's `series.order_just_looking`. */
private const val JUST_LOOKING = "Just looking."
