package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.components.showInstead
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.presentation.history.ListeningHistoryEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.history_playing_from
import listenup.composeapp.generated.resources.history_undo
import org.jetbrains.compose.resources.getString

/**
 * Says where each jump landed once it plays from there, and offers to take it back. A jump that never plays says
 * nothing: the player says why. Draws nothing: the snackbar is the app's own.
 *
 * @param messageScope where the snackbar runs. It outlives the screen, and so does the offer: a listener who jumps and
 *   leaves can still take it back.
 */
@Composable
internal fun HistoryJumpSnackbar(
    events: Flow<ListeningHistoryEvent>,
    messageScope: CoroutineScope,
) {
    val snackbars = LocalSnackbarHostState.current
    LaunchedEffect(events) {
        events.collect { event ->
            when (event) {
                is ListeningHistoryEvent.Jumped -> {
                    messageScope.launch {
                        snackbars.offerJumpUndo(
                            place = event.place,
                            awaitPlaying = event.undo::awaitPlaying,
                            canUndo = event.undo::canUndo,
                            undo = event.undo::undo,
                        )
                    }
                }

                // Asked for only by a client that warns before it jumps. Here Undo is the answer.
                is ListeningHistoryEvent.WouldLosePlace -> {}
            }
        }
    }
}

/** "Playing from Ch 14 · 0:31", once [awaitPlaying] says so. With Undo, which runs [undo], if it then [canUndo]. */
internal suspend fun SnackbarHostState.offerJumpUndo(
    place: HistoryPlace,
    awaitPlaying: suspend () -> Boolean,
    canUndo: () -> Boolean,
    undo: () -> Unit,
) {
    if (!awaitPlaying()) return
    val message = getString(Res.string.history_playing_from, placeMessage(place))
    if (!canUndo()) {
        val _ = showInstead(message)
        return
    }
    val answer =
        showInstead(
            message = message,
            actionLabel = getString(Res.string.history_undo),
            duration = SnackbarDuration.Long,
        )
    if (answer == SnackbarResult.ActionPerformed) undo()
}
