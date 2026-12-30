package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.features.listeninghistory.placeText
import com.calypsan.listenup.client.presentation.player.PlayerCardAction
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import com.calypsan.listenup.client.presentation.readingorder.PartStarterEvent
import kotlinx.coroutines.flow.Flow
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.common_play
import listenup.composeapp.generated.resources.part_play_message
import listenup.composeapp.generated.resources.part_play_title
import org.jetbrains.compose.resources.stringResource

/**
 * Starts the stories of a television, which offers no way back afterwards. So where a start would lose the listener's
 * place in a book it stands as a [question] first, for [TvLostPlacePanel] to ask.
 *
 * @param play Plays the story of an entry in a reading order, asking first or not.
 */
@Stable
internal class TvStoryStarter(
    private val play: (entryId: String, askFirst: Boolean) -> Unit,
) {
    /** What has to be answered before anything plays, or null. */
    var question by mutableStateOf<TvLostPlace?>(null)
        private set

    /** The start that may still turn into a question: looking the place up can take a moment. */
    private var pending: PendingStart? = null

    /** Plays the story [entryId], from the book [bookTitle]. */
    fun start(
        entryId: String,
        bookTitle: String,
    ) {
        pending = PendingStart(entryId = entryId, bookTitle = bookTitle)
        play(entryId, true)
    }

    /** They give up the place the question named. */
    fun playAnyway() {
        val answered = question ?: return
        question = null
        play(answered.warning.entryId, false)
    }

    /** They keep their place. A question still on its way is not asked any more. */
    fun keepPlace() {
        pending = null
        question = null
    }

    fun ask(warning: PartStarterEvent.WouldLosePlace) {
        val asked = pending?.takeIf { it.entryId == warning.entryId } ?: return
        pending = null
        question = TvLostPlace(warning, asked.bookTitle)
    }
}

private data class PendingStart(
    val entryId: String,
    val bookTitle: String,
)

/** A story that would play over the listener's place in the book it is from, [bookTitle]. */
internal data class TvLostPlace(
    val warning: PartStarterEvent.WouldLosePlace,
    val bookTitle: String,
)

/** A [TvStoryStarter] over a shared starter's [events] and [play]. [onStarted] is told of every story that starts. */
@Composable
internal fun rememberTvStoryStarter(
    events: Flow<PartStarterEvent>,
    play: (entryId: String, askFirst: Boolean) -> Unit,
    onStarted: () -> Unit = {},
): TvStoryStarter {
    val latestPlay by rememberUpdatedState(play)
    val latestOnStarted by rememberUpdatedState(onStarted)
    val starter = remember { TvStoryStarter { entryId, askFirst -> latestPlay(entryId, askFirst) } }
    LaunchedEffect(events) {
        events.collect { event ->
            when (event) {
                is PartStarterEvent.WouldLosePlace -> {
                    starter.ask(event)
                }

                is PartStarterEvent.Started -> {
                    // Nothing here offers the way back, so the next start mustn't go back past this one.
                    event.undo.letGo()
                    latestOnStarted()
                }
            }
        }
    }
    return starter
}

/**
 * These actions, with every story that is next in another book started by [starter]. One in the same book goes on
 * from the story that has just ended there, and there is no place to lose.
 */
internal fun TvPlayerActions.startingStoriesWith(
    starter: TvStoryStarter,
    player: () -> PlayerUiState.Loaded?,
    part: () -> PlayingPartUiState,
): TvPlayerActions =
    copy(
        card = { action ->
            val next = player()?.finished?.nextBook?.takeIf { action == PlayerCardAction.PlayNextBook }
            val story = next?.part
            if (story == null) card(action) else starter.start(entryId = story.entryId, bookTitle = next.title)
        },
        part =
            this.part.copy(
                playNext = {
                    val next = part().ending?.next?.takeIf { it.bookId != player()?.run { book.id } }
                    val entryId = next?.partEntryId
                    if (entryId == null) {
                        this.part.playNext()
                    } else {
                        starter.start(entryId = entryId.value, bookTitle = next.bookTitle)
                    }
                },
            ),
    )

/** "Play The Heron's Alibi?" Keeping their place has the focus, and so has Back. */
@Composable
internal fun TvLostPlacePanel(starter: TvStoryStarter) {
    val question = starter.question
    // The words stay while the panel slides away.
    var last by remember { mutableStateOf(question) }
    if (question != null) last = question
    val shown = last ?: return
    TvPanel(
        isOpen = question != null,
        title = stringResource(Res.string.part_play_title, shown.warning.name),
        onClose = starter::keepPlace,
    ) {
        val safe = remember { FocusRequester() }
        LaunchedEffect(Unit) { safe.requestFocus() }
        Text(
            text = stringResource(Res.string.part_play_message, placeText(shown.warning.lost), shown.bookTitle),
            style = TvText.body,
            modifier = Modifier.padding(start = 10.dp, bottom = 6.dp),
        )
        PadKey(
            text = stringResource(Res.string.common_play),
            onClick = starter::playAnyway,
            modifier = Modifier.fillMaxWidth(),
        )
        PadKey(
            text = stringResource(Res.string.common_cancel),
            onClick = starter::keepPlace,
            modifier = Modifier.fillMaxWidth().focusRequester(safe),
        )
    }
}
