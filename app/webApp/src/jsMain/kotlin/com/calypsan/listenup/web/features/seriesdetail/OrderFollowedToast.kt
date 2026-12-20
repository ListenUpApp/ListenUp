package com.calypsan.listenup.web.features.seriesdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.calypsan.listenup.client.presentation.seriesdetail.OrderUndoToken
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailEvent
import com.calypsan.listenup.web.design.DismissToast
import com.calypsan.listenup.web.design.ShowActionToast
import com.calypsan.listenup.web.design.ToastAction
import com.calypsan.listenup.web.design.ToastTone
import kotlinx.coroutines.flow.Flow

/**
 * Confirms each order the reader follows — "Following Ultimate Read Order for Cosmere" — with Undo. Draws nothing: the
 * toast is the app's own.
 *
 * A confirmation lasts only while it is about what is on screen: the next pick replaces it, and it goes when the page
 * closes or shows another series, whose [events] are another flow.
 */
@Composable
internal fun OrderFollowedToast(
    events: Flow<SeriesDetailEvent>,
    onActionToast: ShowActionToast,
    onUndo: (OrderUndoToken) -> Unit,
) {
    val showToast by rememberUpdatedState(onActionToast)
    val undo by rememberUpdatedState(onUndo)
    LaunchedEffect(events) {
        var dismiss: DismissToast = {}
        try {
            events.collect { event ->
                when (event) {
                    is SeriesDetailEvent.OrderFollowed -> {
                        // Before the new one shows: the queue folds a toast into one that already says the same words,
                        // and the older one's Undo no longer works.
                        dismiss()
                        dismiss =
                            showToast(
                                text = followedLine(event),
                                tone = ToastTone.Notice,
                                action = ToastAction("Undo") { undo(event.undo) },
                            )
                    }
                }
            }
        } finally {
            dismiss()
        }
    }
}
