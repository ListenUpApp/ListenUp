package com.calypsan.listenup.client.features.seriesdetail

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.presentation.seriesdetail.OrderUndoToken
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailEvent
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.match_undo
import listenup.composeapp.generated.resources.series_order_followed
import listenup.composeapp.generated.resources.series_order_publication
import listenup.composeapp.generated.resources.series_order_series
import org.jetbrains.compose.resources.getString

/**
 * Confirms each order the reader follows — "Following Ultimate Read Order for Cosmere" — with Undo. Draws nothing:
 * the snackbar is the app's own.
 *
 * A confirmation lasts only while it is about what is on screen. The next pick replaces it, and it goes when
 * [seriesId] changes or the page leaves.
 */
@Composable
internal fun SeriesOrderSnackbar(
    seriesId: String,
    events: Flow<SeriesDetailEvent>,
    onUndo: (OrderUndoToken) -> Unit,
) {
    val snackbarHostState = LocalSnackbarHostState.current
    val undo by rememberUpdatedState(onUndo)
    LaunchedEffect(seriesId, events) {
        // Cancelling showSnackbar takes its snackbar down, so collectLatest is what replaces an older one.
        events.collectLatest { event ->
            when (event) {
                is SeriesDetailEvent.OrderFollowed -> {
                    val result =
                        snackbarHostState.showSnackbar(
                            message =
                                getString(
                                    Res.string.series_order_followed,
                                    event.followedName(),
                                    event.seriesName,
                                ),
                            actionLabel = getString(Res.string.match_undo),
                            duration = SnackbarDuration.Long,
                        )
                    if (result == SnackbarResult.ActionPerformed) undo(event.undo)
                }
            }
        }
    }
}

private suspend fun SeriesDetailEvent.OrderFollowed.followedName(): String =
    when (choice) {
        is SeriesOrderChoiceUi.Series -> getString(Res.string.series_order_series)
        is SeriesOrderChoiceUi.Publication -> getString(Res.string.series_order_publication)
        is SeriesOrderChoiceUi.UserMade -> orderName.orEmpty()
    }
