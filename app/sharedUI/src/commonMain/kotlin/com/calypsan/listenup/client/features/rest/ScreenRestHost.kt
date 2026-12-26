package com.calypsan.listenup.client.features.rest

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.calypsan.listenup.client.design.components.BookCoverImage
import com.calypsan.listenup.client.design.components.ListenUpFullScreenDialog
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import kotlinx.coroutines.delay
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_time_left
import listenup.composeapp.generated.resources.common_listenup
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

/** The rest of the screen this is part of. Null where screens don't rest: everywhere but on a television. */
val LocalScreenRest = staticCompositionLocalOf<ScreenRest?> { null }

/** Lets the screen under it rest when [rest] says so. In a window of its own, so that it covers open sheets too. */
@Composable
fun ScreenRestHost(rest: ScreenRest) {
    val isOnTop = LocalWindowInfo.current.isWindowFocused
    // The keys pressed in an open sheet don't get here. The longer wait keeps the rest from interrupting them.
    val after = if (rest.book != null && isOnTop) RestsWhileListening else RestsElsewhere
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(rest, after, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { rest.watch(after) }
    }
    // Whoever comes back to the app finds it as they left it.
    LifecycleStartEffect(rest) { onStopOrDispose { rest.wake() } }
    if (rest.isResting) {
        ListenUpFullScreenDialog(onDismissRequest = rest::wake) {
            RestingScreen(rest.book, onWake = rest::wake)
        }
    }
}

private val StaysFor = 25.seconds
private const val FADE_MS = 2_000

private val Dim = Color(0xFF8A7F7B)
private const val COVER_ALPHA = 0.45f

@Composable
internal fun RestingScreen(
    book: RestingBook?,
    onWake: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    var turn by remember { mutableIntStateOf(0) }
    val shown = remember { Animatable(0f) }
    // It fades from place to place and never travels, which also suits those who want things to hold still.
    LaunchedEffect(Unit) {
        while (true) {
            shown.animateTo(1f, tween(FADE_MS))
            delay(StaysFor)
            shown.animateTo(0f, tween(FADE_MS))
            turn++
        }
    }
    val [across, down] = restingPlace(turn)
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .onPreviewKeyEvent { event ->
                    val key = RestKey.of(event.key)
                    // Once it is let go: what is left of the press must not reach the screen underneath.
                    if (key.wakes && event.type == KeyEventType.KeyUp) onWake()
                    !key.acts
                }.focusRequester(focus)
                .focusable()
                .clearAndSetSemantics {}
                .padding(28.dp),
        contentAlignment = BiasAlignment(horizontalBias = across * 2 - 1, verticalBias = down * 2 - 1),
    ) {
        Box(Modifier.graphicsLayer { alpha = shown.value }) {
            if (book == null) {
                Text(
                    text = stringResource(Res.string.common_listenup),
                    style = MaterialTheme.typography.headlineSmall,
                    color = Dim,
                )
            } else {
                // Read anew at every place, so its time left changes while nobody can see it.
                key(turn) { DimBook(book) }
            }
        }
    }
}

@Composable
private fun DimBook(book: RestingBook) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookCoverImage(
            bookId = book.id,
            coverPath = book.coverPath,
            coverHash = book.coverHash,
            contentDescription = null,
            title = book.title,
            modifier = Modifier.size(120.dp).clip(RoundedCornerShape(12.dp)).alpha(COVER_ALPHA),
        )
        Column(Modifier.widthIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = Dim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(Res.string.book_time_left, shortDuration(book.timeLeft().inWholeMilliseconds)),
                style = MaterialTheme.typography.titleMedium,
                color = Dim,
            )
        }
    }
}
