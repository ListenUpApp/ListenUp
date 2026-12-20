package com.calypsan.listenup.client.features.seriesdetail

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.components.showInstead
import com.calypsan.listenup.client.presentation.seriesdetail.OrderMade
import com.calypsan.listenup.client.presentation.seriesdetail.OrderUndoToken
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailEvent
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.match_undo
import listenup.composeapp.generated.resources.series_order_followed
import listenup.composeapp.generated.resources.series_order_publication
import listenup.composeapp.generated.resources.series_order_series
import org.jetbrains.compose.resources.getString

/**
 * The page's confirmations, and the editor of an order made here, which [onOrderMade] opens over the page: its
 * confirmation stays up there, Undo and all.
 *
 * @param undoLifetime how long Undo can still do anything: the page's view model, cleared once the page has gone for
 *   good. Its confirmation goes then too.
 */
@Composable
internal fun SeriesOrderMessages(
    seriesId: String,
    events: Flow<SeriesDetailEvent>,
    orderMade: Flow<OrderMade>,
    onUndo: (OrderUndoToken) -> Unit,
    onOrderMade: (orderId: String) -> Unit,
    messageScope: CoroutineScope,
    undoLifetime: Job,
) {
    var isOpeningNewOrder by remember { mutableStateOf(false) }
    SeriesOrderSnackbar(
        seriesId = seriesId,
        events = events,
        onUndo = onUndo,
        messageScope = messageScope,
        outlivesPage = { isOpeningNewOrder },
        undoLifetime = undoLifetime,
    )
    val open by rememberUpdatedState(onOrderMade)
    LaunchedEffect(orderMade) {
        orderMade.collect { made ->
            isOpeningNewOrder = true
            open(made.orderId)
        }
    }
}

/**
 * Confirms each order the reader follows — "Following Ultimate Read Order for Cosmere" — with Undo. Draws nothing:
 * the snackbar is the app's own.
 *
 * A confirmation lasts only while it is about what is on screen. The next pick replaces it, and it goes when
 * [seriesId] changes or the page leaves, unless it [outlivesPage].
 *
 * @param messageScope where the snackbar runs. To outlive the page, it has to be one that does.
 * @param outlivesPage whether the page is leaving for the editor of the order just made, where the confirmation and
 *   its Undo stay within reach.
 * @param undoLifetime once this ends, Undo can do nothing, so a confirmation still up goes.
 */
@Composable
internal fun SeriesOrderSnackbar(
    seriesId: String,
    events: Flow<SeriesDetailEvent>,
    onUndo: (OrderUndoToken) -> Unit,
    messageScope: CoroutineScope = rememberCoroutineScope(),
    outlivesPage: () -> Boolean = { false },
    undoLifetime: Job? = null,
) {
    val snackbarHostState = LocalSnackbarHostState.current
    val undo by rememberUpdatedState(onUndo)
    val staysUp by rememberUpdatedState(outlivesPage)
    LaunchedEffect(seriesId, events) {
        // Cancelling the job takes its snackbar down.
        var showing: Job? = null
        try {
            events.collect { event ->
                when (event) {
                    is SeriesDetailEvent.OrderFollowed -> {
                        showing?.cancel()
                        showing =
                            messageScope
                                .launch { if (snackbarHostState.confirmFollowing(event)) undo(event.undo) }
                                .alsoEndingWith(undoLifetime)
                    }
                }
            }
        } finally {
            if (!staysUp()) showing?.cancel()
        }
    }
}

/** Says which order is followed now. True when the reader takes it back. */
private suspend fun SnackbarHostState.confirmFollowing(event: SeriesDetailEvent.OrderFollowed): Boolean =
    showInstead(
        message = getString(Res.string.series_order_followed, event.followedName(), event.seriesName),
        actionLabel = getString(Res.string.match_undo),
        duration = SnackbarDuration.Long,
    ) == SnackbarResult.ActionPerformed

private suspend fun SeriesDetailEvent.OrderFollowed.followedName(): String =
    when (choice) {
        is SeriesOrderChoiceUi.Series -> getString(Res.string.series_order_series)
        is SeriesOrderChoiceUi.Publication -> getString(Res.string.series_order_publication)
        is SeriesOrderChoiceUi.UserMade -> orderName.orEmpty()
    }

/** This job, ended when [lifetime] ends, if it ends first. */
private fun Job.alsoEndingWith(lifetime: Job?): Job {
    val ending = lifetime?.invokeOnCompletion { cancel() } ?: return this
    invokeOnCompletion { ending.dispose() }
    return this
}
