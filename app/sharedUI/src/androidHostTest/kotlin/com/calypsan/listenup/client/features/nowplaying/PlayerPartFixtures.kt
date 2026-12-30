package com.calypsan.listenup.client.features.nowplaying

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.calypsan.listenup.client.features.tv.collection
import com.calypsan.listenup.client.features.tv.twelveMinutesIn
import com.calypsan.listenup.client.playback.PlayerPhase
import com.calypsan.listenup.client.presentation.player.PlayerProgress
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState

/** What was asked of the part that plays, by name. */
internal class PartLog {
    val asked = mutableListOf<String>()
    val actions =
        PartActions(
            goToChapter = { asked += "chapter $it" },
            returnToIt = { asked += "back" },
            playNext = { asked += "next" },
            keepPlayingTheBook = { asked += "keep playing" },
            listenAgain = { asked += "again" },
            markBookFinished = { asked += "mark" },
            undoMarkBookFinished = { asked += "undo" },
        )
}

/** Now Playing in the layout its window calls for, while [part] is what the player knows of a part. */
@Composable
internal fun NowPlayingWithPart(
    part: PlayingPartUiState,
    state: PlayerUiState.Loaded = collection(),
    actions: PartActions = PartLog().actions,
) {
    CompositionLocalProvider(LocalPlayerPart provides PlayerPart(part, actions)) {
        NowPlayingScreen(
            state = state,
            progress = { if (state.phase == PlayerPhase.Finished) state.atItsEnd() else state.twelveMinutesIn() },
            onCollapse = {},
            onPrimary = {},
            onSeek = {},
            onSkipBack = {},
            onSkipForward = {},
            onPreviousChapter = {},
            onNextChapter = {},
            onSpeedClick = {},
            onChaptersClick = {},
            onSeekToChapter = actions.goToChapter,
            onSleepTimerClick = {},
            onGoToContributor = {},
            onShowAuthorPicker = {},
            onShowNarratorPicker = {},
            onMenuItem = {},
            onCardAction = {},
            onRate = {},
        )
    }
}

private fun PlayerUiState.Loaded.atItsEnd(): PlayerProgress =
    twelveMinutesIn().copy(
        chapterPositionMs = chapter.durationMs,
        bookPositionMs = chapter.startMs + chapter.durationMs,
    )
