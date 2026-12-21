package com.calypsan.listenup.web.features.seriesdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.nav.Route
import com.calypsan.listenup.web.nav.Router
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.web.nav.editedOrderId
import com.calypsan.listenup.web.nav.lookedAtOrderId
import com.calypsan.listenup.web.nav.rememberSession
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterIsInstance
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

    private var phase = LookPhase.NotShown

    /** What the reader picked while looking: the end it brings moves focus on, any other end leaves focus alone. */
    private var picked: SeriesOrderChoiceUi? = null

    /** The page's address now asks for [asked]. The same answer twice changes nothing, so it is safe to ask on every pass. */
    fun onAddress(asked: String?) {
        if (asked == orderId) return
        orderId = asked
        phase = LookPhase.NotShown
        picked = null
        visit++
    }

    /** The page shows the order as one only looked at, or no longer does: true when that ends the look. */
    fun onShown(isLooking: Boolean): Boolean {
        if (!isLooking) return phase == LookPhase.Showing
        if (phase == LookPhase.NotShown) phase = LookPhase.Showing
        return false
    }

    /** The reader picks [choice]: true when the look never showed, so the address is out of date already. */
    fun onPick(choice: SeriesOrderChoiceUi): Boolean {
        if (phase == LookPhase.Showing) picked = choice
        return phase == LookPhase.NotShown
    }

    /**
     * The look is over: the address no longer names an order, and a reload shows what the reader follows. True when
     * the reader picked [followed] here, so focus goes on to it. Ending twice does nothing the second time.
     */
    fun end(
        router: Router,
        seriesId: String,
        followed: SeriesOrderChoiceUi?,
    ): Boolean {
        if (phase == LookPhase.Over) return false
        val isOwnPick = picked != null && picked == followed
        orderId = null
        phase = LookPhase.Over
        picked = null
        router.replace(Routes.series(seriesId))
        return isOwnPick
    }
}

/** Where a look has got to. */
private enum class LookPhase {
    /** Asked for, not yet shown: the page may never be able to show it. */
    NotShown,

    /** On show as an order the reader doesn't follow. */
    Showing,

    /** Over, its order gone from the address. */
    Over,
}

/** What the address of [seriesId]'s page asks to look at. An order's editor is not that page, and changes nothing. */
@Composable
internal fun rememberSeriesLook(
    seriesId: String,
    route: Route,
): SeriesLook {
    val look = remember(seriesId) { SeriesLook(route.lookedAtOrderId()) }
    // Here, not in an effect: the session is keyed on the visit, and an effect would run a frame late, drawing the
    // previous visit's page under the new address for that frame.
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
    onOver: (followed: SeriesOrderChoiceUi) -> Unit,
) {
    val over by rememberUpdatedState(onOver)
    val isAsked = router.current.lookedAtOrderId() != null
    LaunchedEffect(session, isAsked) {
        if (!isAsked) return@LaunchedEffect
        session.state
            .filterIsInstance<SeriesDetailUiState.Ready>()
            .distinctUntilChangedBy { it.order.justLooking != null }
            .collect { page -> if (look.onShown(page.order.justLooking != null)) over(page.order.selected) }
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
