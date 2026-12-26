package com.calypsan.listenup.client.features.tv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.tv_skipped_back
import listenup.composeapp.generated.resources.tv_skipped_forward
import org.jetbrains.compose.resources.stringResource

private val ShowsFor = 2.seconds

/**
 * A remote's own forward and back keys, on every page: they skip as far as the player's do, the focus stays where it
 * is, and a word at the top says what happened, because the page itself can't.
 */
@Composable
internal fun TvMediaKeys(
    book: PlayerUiState.Loaded?,
    onSkip: (forward: Boolean) -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    var presses by remember { mutableIntStateOf(0) }
    var wentForward by remember { mutableStateOf(true) }
    var isShown by remember { mutableStateOf(false) }
    LaunchedEffect(presses) {
        if (presses == 0) return@LaunchedEffect
        isShown = true
        delay(ShowsFor)
        isShown = false
    }
    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            val forward = event.key.skipsForward
            if (forward == null || book == null) {
                false
            } else {
                if (event.type == KeyEventType.KeyDown) {
                    wentForward = forward
                    presses++
                    onSkip(forward)
                }
                true
            }
        },
    ) {
        content()
        AnimatedVisibility(
            visible = isShown && book != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 28.dp),
        ) {
            val seconds = book?.run { if (wentForward) settings.skipForwardSec else settings.skipBackSec } ?: 0
            Text(
                text =
                    stringResource(
                        if (wentForward) Res.string.tv_skipped_forward else Res.string.tv_skipped_back,
                        seconds,
                    ),
                style = TvText.label,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                modifier =
                    Modifier
                        .background(MaterialTheme.colorScheme.inverseSurface, CircleShape)
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = TvGap, vertical = 12.dp),
            )
        }
    }
}

/** Null for a key that doesn't skip. */
private val Key.skipsForward: Boolean?
    get() =
        when (this) {
            Key.MediaFastForward, Key.MediaSkipForward, Key.MediaStepForward -> true
            Key.MediaRewind, Key.MediaSkipBackward, Key.MediaStepBackward -> false
            else -> null
        }
