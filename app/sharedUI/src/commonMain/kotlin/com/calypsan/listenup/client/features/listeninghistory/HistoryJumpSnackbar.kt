package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.components.LocalStandingOffer
import com.calypsan.listenup.client.design.components.StandingOffer
import com.calypsan.listenup.client.design.components.showInstead
import com.calypsan.listenup.client.presentation.history.ListeningHistoryEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.history_playing_from
import listenup.composeapp.generated.resources.history_undo
import org.jetbrains.compose.resources.getString

/**
 * Says where each jump landed once it plays from there, and offers to take it back. A jump that never plays says
 * nothing: the player says why. Draws nothing: the snackbars are the app's own.
 *
 * The offer stands after this screen has gone, until the listener takes it or closes it, until the next jump, or until
 * Undo can do nothing any more.
 */
@Composable
internal fun HistoryJumpSnackbar(events: Flow<ListeningHistoryEvent>) {
    val standing =
        checkNotNull(LocalStandingOffer.current) { "A jump is offered back over the app, which is missing here" }
    val messages = LocalSnackbarHostState.current
    LaunchedEffect(events) {
        events.collect { event ->
            when (event) {
                is ListeningHistoryEvent.Jumped -> {
                    standing.offerJumpUndo(
                        message = { getString(Res.string.history_playing_from, placeMessage(event.place)) },
                        messages = messages,
                        awaitPlaying = event.undo::awaitPlaying,
                        canUndo = event.undo::canUndo,
                        awaitSpent = event.undo::awaitSpent,
                        letGo = event.undo::letGo,
                        undo = event.undo::undo,
                    )
                }

                // Asked for only by a client that warns before it jumps. Here Undo is the answer.
                is ListeningHistoryEvent.WouldLosePlace -> {}
            }
        }
    }
}

/**
 * Says [message], "Playing from Ch 14 · 0:31", once [awaitPlaying] says so. With Undo, which runs [undo], if it then [canUndo]: up
 * until that is pressed, or [awaitSpent] answers, or ✕ or closing the app takes it away, which runs [letGo]. Otherwise
 * one of the [messages], which leaves by itself.
 *
 * A null [message] is a jump that left no place behind: it is let go of, and only takes down the offer from before,
 * whose Undo would go back to a place from before this one.
 */
internal fun StandingOffer.offerJumpUndo(
    message: (suspend () -> String)?,
    messages: SnackbarHostState,
    awaitPlaying: suspend () -> Boolean,
    canUndo: () -> Boolean,
    awaitSpent: suspend () -> Unit,
    letGo: () -> Unit,
    undo: () -> Unit,
) = replaceWith(onAppClosed = letGo) {
    if (message == null) {
        letGo()
        return@replaceWith
    }
    if (!awaitPlaying()) return@replaceWith
    val said = message()
    if (!canUndo()) {
        val _ = messages.showInstead(said)
        return@replaceWith
    }
    val label = getString(Res.string.history_undo)
    val given =
        merge(
            flow {
                val answer =
                    showSnackbar(
                        message = said,
                        actionLabel = label,
                        withDismissAction = true,
                        duration = SnackbarDuration.Indefinite,
                    )
                emit(answer)
            },
            flow {
                awaitSpent()
                emit(SnackbarResult.Dismissed)
            },
        ).first()
    when (given) {
        SnackbarResult.ActionPerformed -> undo()
        SnackbarResult.Dismissed -> letGo()
    }
}
