package com.calypsan.listenup.client.features.tv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.playback.SpeedStep
import com.calypsan.listenup.client.presentation.player.PlayerOverlay
import com.calypsan.listenup.client.presentation.player.PlayingPartViewModel
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayerViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter

/** The television's player over whatever page is open, while [viewModel] says the player is. [parts] answers for one part of the book. */
@Composable
internal fun TvPlayerHost(
    viewModel: PlayerViewModel,
    parts: PlayingPartViewModel,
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
    val actions = remember(viewModel, parts, onHome) { viewModel.televisionActions(parts, onHome) }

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
            )
        }
    }
}

/**
 * What becomes of the page that a part ended on: [onLeft] however the player closes, and [onStopped] when the television
 * is switched off or shows something else, with the page still there underneath.
 */
@Composable
internal fun OnEndingOutOfSight(
    isOpen: Flow<Boolean>,
    onLeft: () -> Unit,
    onStopped: () -> Unit,
) {
    val leave by rememberUpdatedState(onLeft)
    LaunchedEffect(isOpen) {
        isOpen
            .dropWhile { !it }
            .filter { !it }
            .collect { leave() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onStopped() }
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
        part =
            TvPartActions(
                returnToIt = parts::returnToPart,
                playNext = parts::playNext,
                keepPlayingTheBook = parts::keepPlayingTheBook,
                listenAgain = parts::listenAgain,
                markBookFinished = parts::markBookFinished,
                undoMarkBookFinished = parts::undoMarkBookFinished,
            ),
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
