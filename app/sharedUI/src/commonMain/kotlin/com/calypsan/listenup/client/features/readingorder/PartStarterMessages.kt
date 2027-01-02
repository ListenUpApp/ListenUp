package com.calypsan.listenup.client.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.components.LocalStandingOffer
import com.calypsan.listenup.client.features.listeninghistory.offerJumpUndo
import com.calypsan.listenup.client.features.listeninghistory.placeMessage
import com.calypsan.listenup.client.presentation.readingorder.PartStarterEvent
import kotlinx.coroutines.flow.Flow
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.part_playing
import org.jetbrains.compose.resources.getString

/**
 * Says where the listener was when a part started somewhere else in its book, and offers to go back there: a book has one
 * saved place. A part that starts where they were says nothing, and takes down an offer from before. Draws nothing: the offer stands over the app, as a jump
 * from the listening history does.
 */
@Composable
internal fun PartStarterMessages(events: Flow<PartStarterEvent>) {
    val standing =
        checkNotNull(LocalStandingOffer.current) { "A start is offered back over the app, which is missing here" }
    val messages = LocalSnackbarHostState.current
    LaunchedEffect(events) {
        events.collect { event ->
            when (event) {
                is PartStarterEvent.Started -> {
                    val left = event.left
                    standing.offerJumpUndo(
                        message =
                            left?.let {
                                suspend { getString(Res.string.part_playing, event.name, placeMessage(it)) }
                            },
                        messages = messages,
                        awaitPlaying = event.undo::awaitPlaying,
                        canUndo = event.undo::canUndo,
                        awaitSpent = event.undo::awaitSpent,
                        letGo = event.undo::letGo,
                        undo = event.undo::undo,
                    )
                }

                // Asked for only by a client that warns before it plays. Here Undo is the answer.
                is PartStarterEvent.WouldLosePlace -> {}
            }
        }
    }
}
