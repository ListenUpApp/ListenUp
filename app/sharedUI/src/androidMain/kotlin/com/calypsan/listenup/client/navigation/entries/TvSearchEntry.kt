package com.calypsan.listenup.client.navigation.entries

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.calypsan.listenup.client.domain.repository.Reachability
import com.calypsan.listenup.client.domain.repository.ServerReachability
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.tv.QuietWhileSpeaking
import com.calypsan.listenup.client.features.tv.TvSearchActions
import com.calypsan.listenup.client.features.tv.TvSearchScreen
import com.calypsan.listenup.client.features.tv.onTelevision
import com.calypsan.listenup.client.features.tv.rememberSpokenSearch
import com.calypsan.listenup.client.navigation.ContributorDetail
import com.calypsan.listenup.client.navigation.SeriesDetail
import com.calypsan.listenup.client.navigation.TvRoutes
import com.calypsan.listenup.client.navigation.TvSearch
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.search.SearchUiState
import com.calypsan.listenup.client.presentation.search.SearchViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import kotlin.time.Duration.Companion.seconds

/** Search on a television. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TvSearchEntry(
    routes: TvRoutes,
    page: TvSearch,
    search: SearchViewModel = koinViewModel(),
    reachability: ServerReachability = koinInject(),
) {
    val words = rememberTextFieldState(page.words)
    LaunchedEffect(words, search) { snapshotFlow { words.text.toString() }.collect(search::onQueryChanged) }
    // What was found stays until the next answer, so that nothing flickers with each letter.
    val answers = remember(search) { search.state.filter { it !is SearchUiState.Searching } }
    val state by answers.collectAsStateWithLifecycle(initialValue = search.state.value)
    val reach by reachability.state.collectAsStateWithLifecycle()
    val player = routes.player
    val playing =
        remember(player) {
            QuietPlayer(
                states = player.uiState,
                scope = player.viewModelScope,
                pause = player::pause,
                playPause = player::playPause,
            )
        }
    val voice = rememberSpokenSearch(playing, onWords = words::setTextAndPlaceCursorAtEnd)
    RoomTheme {
        TvSearchScreen(
            words = words,
            content = state.onTelevision(),
            // A television's keyboard floats: it is visible, and takes no height from the page.
            isKeyboardUp = WindowInsets.isImeVisible,
            canPlay = reach != Reachability.Unreachable,
            voice = voice,
            actions =
                TvSearchActions(
                    openBook = routes::openBook,
                    openSeries = { routes.backStack.add(SeriesDetail(it)) },
                    openPerson = { routes.backStack.add(ContributorDetail(it)) },
                    tryAgain = search::retry,
                ),
            frame = routes.frame(page),
        )
    }
}

/** How long a pause may take to arrive. One that takes longer isn't coming. */
private val PauseArrivesWithin = 5.seconds

/**
 * Pauses the book in the player while somebody speaks, and plays it on after, unless somebody else saw to it.
 *
 * @param pause Asks for a pause, which arrives in [states] a moment later: speech may be over before it does.
 */
internal class QuietPlayer(
    private val states: StateFlow<PlayerUiState>,
    private val scope: CoroutineScope,
    private val pause: () -> Unit,
    private val playPause: () -> Unit,
) : QuietWhileSpeaking {
    /** The pause that is ours to undo, as long as there is one. */
    private var quiet: Job? = null
    private val speaking = MutableStateFlow(false)

    override fun begin() {
        speaking.value = true
        if (quiet?.isActive == true) return
        val book = states.value as? PlayerUiState.Loaded ?: return
        if (book.phase != PlayerPhase.Playing) return
        pause()
        quiet = scope.launch { undoPause(book.book.id) }
    }

    override fun end() {
        speaking.value = false
    }

    private suspend fun undoPause(bookId: String) {
        val settled = withTimeoutOrNull(PauseArrivesWithin) { states.first { !it.stillSounds(bookId) } }
        if (settled?.rests(bookId) != true) return
        val spokenOrChanged =
            combine(states, speaking) { state, isSpeaking -> state.takeIf { !isSpeaking || !it.rests(bookId) } }
        if (spokenOrChanged.filterNotNull().first().rests(bookId)) playPause()
    }

    /** Whether the pause has yet to arrive. */
    private fun PlayerUiState.stillSounds(bookId: String): Boolean =
        this is PlayerUiState.Loaded && book.id == bookId &&
            (phase == PlayerPhase.Playing || phase == PlayerPhase.Buffering || phase == PlayerPhase.Reconnecting)

    private fun PlayerUiState.rests(bookId: String): Boolean =
        this is PlayerUiState.Loaded && book.id == bookId && phase == PlayerPhase.Paused
}
