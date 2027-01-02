package com.calypsan.listenup.client.features.tv

import com.calypsan.listenup.client.presentation.readingorder.PartStarterViewModel
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.nowplaying.OnEndingOutOfSight
import com.calypsan.listenup.client.features.nowplaying.actions
import com.calypsan.listenup.client.features.nowplaying.inBook
import com.calypsan.listenup.client.playback.SpeedStep
import com.calypsan.listenup.client.presentation.player.PlayerOverlay
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import com.calypsan.listenup.client.presentation.player.PlayingPartViewModel

/** The television's player over whatever page is open, while [viewModel] says the player is. [parts] answers for one part of the book, and [partStarter] starts the one after it. */
@Composable
internal fun TvPlayerHost(
    viewModel: PlayerViewModel,
    parts: PlayingPartViewModel,
    partStarter: PartStarterViewModel,
    onHome: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isOpen by viewModel.expanded.collectAsStateWithLifecycle()
    val overlay by viewModel.overlay.collectAsStateWithLifecycle()
    val placeLeft by viewModel.placeLeftMs.collectAsStateWithLifecycle()
    val progress = viewModel.progress.collectAsStateWithLifecycle()
    val part by parts.uiState.collectAsStateWithLifecycle()
    val loaded = state as? PlayerUiState.Loaded
    // A book that is closed still shows while the player fades away.
    var last by remember { mutableStateOf(loaded) }
    if (loaded != null) last = loaded
    val isShown = isOpen && loaded != null
    val stories = rememberTvStoryStarter(events = partStarter.events, play = partStarter::play)
    val actions =
        remember(viewModel, parts, stories, onHome) {
            viewModel.televisionActions(parts, onHome).startingStoriesWith(
                starter = stories,
                player = { viewModel.uiState.value as? PlayerUiState.Loaded },
                part = { parts.uiState.value },
            )
        }

    // Whoever closes the player has kept their place.
    LaunchedEffect(isShown) { if (!isShown) stories.keepPlace() }
    OnEndingOutOfSight(isOpen = viewModel.expanded, onLeft = parts::leaveEnding, onStopped = parts::keepMark)

    AnimatedVisibility(visible = isShown, enter = fadeIn(), exit = fadeOut()) {
        val book = last ?: return@AnimatedVisibility
        RoomTheme(
            // The page underneath is still there, and must not get the focus.
            Modifier.focusProperties { onExit = { if (isShown) cancelFocusChange() } }.focusGroup(),
        ) {
            TvPlayerScreen(
                state = book,
                part = part.inBook(book),
                progress = { progress.value },
                placeLeftMs = placeLeft,
                overlay = overlay,
                actions = actions,
                isCovered = stories.question != null,
            )
            TvLostPlacePanel(stories)
        }
    }
}

private fun PlayerViewModel.televisionActions(
    parts: PlayingPartViewModel,
    onHome: () -> Unit,
): TvPlayerActions =
    TvPlayerActions(
        playPause = ::onPrimary,
        skipBack = { skipBack() },
        skipForward = { skipForward() },
        seekTo = ::seekTo,
        previousChapter = ::previousChapter,
        nextChapter = ::nextChapter,
        chapter = { index ->
            parts.goToChapter(index)
            hideOverlay()
        },
        returnToPlaceLeft = ::returnToPlaceLeft,
        part = parts.actions(),
        speed = ::setSpeed,
        stepSpeed = { faster -> stepSpeed(if (faster) SpeedStep.Faster else SpeedStep.Slower) },
        sleep = SleepActions(set = ::setSleepTimer, extend = ::extendSleepTimer, cancel = ::cancelSleepTimer),
        open = { panel ->
            when (panel) {
                PlayerOverlay.ChapterPicker -> showChapterPicker()
                PlayerOverlay.SpeedPicker -> showSpeedPicker()
                PlayerOverlay.SleepTimer -> showSleepTimer()
                PlayerOverlay.None, PlayerOverlay.BoostPicker, is PlayerOverlay.ContributorPicker -> hideOverlay()
            }
        },
        closePanel = ::hideOverlay,
        book = ::goToBook,
        retry = ::retry,
        card = ::onCardAction,
        rate = ::rate,
        close = ::collapse,
        home = {
            collapse()
            onHome()
        },
    )
