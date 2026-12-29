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
import kotlinx.coroutines.flow.filter
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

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
    val playing = remember(player) { QuietPlayer({ player.uiState.value }, player::pause, player::playPause) }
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

/** Pauses the book in the player while somebody speaks, and plays it on after, unless somebody else saw to it. */
internal class QuietPlayer(
    private val state: () -> PlayerUiState,
    private val pause: () -> Unit,
    private val playPause: () -> Unit,
) : QuietWhileSpeaking {
    private var paused: String? = null

    override fun begin() {
        val book = state() as? PlayerUiState.Loaded ?: return
        if (book.phase != PlayerPhase.Playing) return
        paused = book.book.id
        pause()
    }

    override fun end() {
        val book = state() as? PlayerUiState.Loaded
        if (book != null && book.book.id == paused && book.phase == PlayerPhase.Paused) playPause()
        paused = null
    }
}
