package com.calypsan.listenup.client.features.rest

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.calypsan.listenup.client.design.components.BookCoverImage
import com.calypsan.listenup.client.design.components.ListenUpFullScreenDialog
import com.calypsan.listenup.client.design.motion.LocalReduceMotion
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_time_left
import listenup.composeapp.generated.resources.brand_mark
import listenup.composeapp.generated.resources.tv_sleep_pausing_soon
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource

/** The rest of the screen this is part of. Null where screens don't rest: everywhere but on a television. */
val LocalScreenRest = staticCompositionLocalOf<ScreenRest?> { null }

/**
 * Lets the screen under it rest when [rest] says so. In a window of its own, so that it covers open sheets too.
 *
 * @param lightOf How bright a cover is, from 0 to 1, or null when that can't be told.
 */
@Composable
fun ScreenRestHost(
    rest: ScreenRest,
    lightOf: suspend (coverPath: String) -> Float? = { null },
) {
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
            RestingScreen(book = rest.book, onWake = rest::wake, covers = rest.covers, lightOf = lightOf)
        }
    }
}

@Composable
internal fun RestingScreen(
    book: RestingBook?,
    onWake: () -> Unit,
    covers: List<RestingCover> = [],
    lightOf: suspend (coverPath: String) -> Float? = { null },
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val fadeIn = remember { Animatable(0f) }
    LaunchedEffect(Unit) { fadeIn.animateTo(1f, tween(FADE_MS)) }
    val isPausingSoon = book != null && everySecond(book) { it.isPausingSoon() }
    // Once the sleep timer has paused the book, somebody is asleep: nothing shows until they are awake again.
    var isAsleep by remember { mutableStateOf(false) }
    if (book != null) SideEffect { isAsleep = isPausingSoon }
    Box(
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
            .graphicsLayer { alpha = fadeIn.value },
    ) {
        when {
            book != null -> {
                Wandering { DimBook(book, isPausingSoon, lightOf) }
            }

            isAsleep -> {}

            covers.isNotEmpty() -> {
                PassingCovers(covers, lightOf)
            }

            else -> {
                Wandering { BreathingMark(Modifier.size(width = 80.dp, height = 75.dp)) }
            }
        }
    }
}

private const val FADE_MS = 3_000
private val StaysFor = 24.seconds

/** What [read] says about the [book], looked at again every second: a tick of the player changes nothing here. */
@Composable
private fun <T> everySecond(
    book: RestingBook,
    read: (RestingBook) -> T,
): T {
    val now by produceState(read(book), book) {
        while (true) {
            value = read(book)
            delay(1.seconds)
        }
    }
    return now
}

/** Seconds since this came on the screen, frame by frame. */
@Composable
private fun rememberSeconds(): State<Float> =
    produceState(0f) {
        val start = withInfiniteAnimationFrameMillis { it }
        while (true) withInfiniteAnimationFrameMillis { value = (it - start) / 1_000f }
    }

/** Moves [content] about the whole screen, or, for those who want things to hold still, fades it from place to place. */
@Composable
private fun Wandering(content: @Composable () -> Unit) {
    if (LocalReduceMotion.current) {
        FromPlaceToPlace { content() }
        return
    }
    val seconds = rememberSeconds()
    Box(
        Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
            layout(constraints.maxWidth, constraints.maxHeight) {
                fun place(
                    pace: Float,
                    room: Int,
                    start: Float,
                ) = driftedTo(seconds.value * pace.dp.toPx(), room.toFloat(), start).roundToInt()
                placeable.place(
                    x = place(DRIFT_ACROSS, constraints.maxWidth - placeable.width, START_ACROSS),
                    y = place(DRIFT_DOWN, constraints.maxHeight - placeable.height, START_DOWN),
                )
            }
        },
    ) { content() }
}

private const val START_ACROSS = 0.13f
private const val START_DOWN = 0.37f

@Composable
private fun FromPlaceToPlace(content: @Composable (turn: Int) -> Unit) {
    var turn by remember { mutableIntStateOf(0) }
    val shown = remember { Animatable(0f) }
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
        modifier = Modifier.fillMaxSize(),
        contentAlignment = BiasAlignment(horizontalBias = across * 2 - 1, verticalBias = down * 2 - 1),
    ) {
        Box(Modifier.graphicsLayer { alpha = shown.value }) { content(turn) }
    }
}

private val DimTitle = Color(0xFF84786F)
private val DimText = Color(0xFF7C7068)
private val DimMark = Color(0xFF544F4C)
private const val LAST_MINUTE_MS = 57_000

@Composable
private fun DimBook(
    book: RestingBook,
    isPausingSoon: Boolean,
    lightOf: suspend (coverPath: String) -> Float?,
) {
    val left = everySecond(book) { it.timeLeft() }
    val shown = remember { Animatable(1f) }
    LaunchedEffect(isPausingSoon) {
        if (isPausingSoon) {
            shown.snapTo(0.8f)
            shown.animateTo(0.5f, tween(LAST_MINUTE_MS, easing = LinearEasing))
            shown.animateTo(0f, tween(FADE_MS))
        } else {
            shown.snapTo(1f)
        }
    }
    Column(Modifier.graphicsLayer { alpha = shown.value }.widthIn(max = 210.dp)) {
        DimCover(
            RestingCover(
                bookId = book.id,
                title = book.title,
                coverPath = book.coverPath,
                coverHash = book.coverHash,
            ),
            130.dp,
            lightOf,
        )
        Text(
            text = book.part ?: book.title,
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
            color = DimTitle,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 12.dp),
        )
        Text(
            text =
                if (isPausingSoon) {
                    stringResource(Res.string.tv_sleep_pausing_soon)
                } else {
                    stringResource(Res.string.book_time_left, shortDuration(left.inWholeMilliseconds))
                },
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.Normal),
            color = DimText,
        )
    }
}

/** [cover], no brighter than any other. */
@Composable
private fun DimCover(
    cover: RestingCover,
    size: Dp,
    lightOf: suspend (coverPath: String) -> Float?,
) {
    val alpha by produceState(dimmed(light = null), cover.coverPath) {
        cover.coverPath?.let { value = dimmed(lightOf(it)) }
    }
    BookCoverImage(
        bookId = cover.bookId,
        coverPath = cover.coverPath,
        coverHash = cover.coverHash,
        contentDescription = null,
        title = cover.title,
        modifier = Modifier.size(size).clip(RoundedCornerShape(size * COVER_CORNER)).alpha(alpha),
    )
}

private const val COVER_CORNER = 0.075f
private const val COVER_STEP = 5
private val PassingSize = 115.dp
private val Slide = 45.dp

/** The library's covers, coming and going. */
@Composable
private fun PassingCovers(
    covers: List<RestingCover>,
    lightOf: suspend (coverPath: String) -> Float?,
) {
    if (LocalReduceMotion.current) {
        FromPlaceToPlace { turn -> DimCover(covers[turn % covers.size], PassingSize, lightOf) }
        return
    }
    val seconds = rememberSeconds()
    // Which covers there are changes four times a minute; where they are, every frame, and only where it is drawn.
    val numbers by remember(seconds) { derivedStateOf { passingCovers(seconds.value).map { it.number } } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val roomAcross = maxWidth - PassingSize
        val roomDown = maxHeight - PassingSize - Slide
        for (number in numbers) {
            key(number) {
                Box(
                    Modifier.graphicsLayer {
                        val cover = passingCovers(seconds.value).firstOrNull { it.number == number }
                        alpha = cover?.alpha ?: 0f
                        if (cover != null) {
                            translationX = (roomAcross * cover.across).toPx()
                            translationY = (roomDown * cover.down + Slide * cover.slide).toPx()
                        }
                    },
                ) {
                    // Not in the order they stand on Home, where neighbours are often of one series.
                    DimCover(covers[number * COVER_STEP % covers.size], PassingSize, lightOf)
                }
            }
        }
    }
}

/** The mark, its bars rising and falling. */
@Composable
private fun BreathingMark(modifier: Modifier) {
    val mark = vectorResource(Res.drawable.brand_mark)
    val seconds = if (LocalReduceMotion.current) null else rememberSeconds()
    val paths =
        remember(mark) {
            (mark.root.first() as VectorGroup).filterIsInstance<VectorPath>().map { it.pathData.toPath() }
        }
    val bounds =
        remember(paths) {
            val all = paths.map { it.getBounds() }
            Rect(
                left = all.minOf { it.left },
                top = all.minOf { it.top },
                right = all.maxOf { it.right },
                bottom = all.maxOf { it.bottom },
            )
        }
    Canvas(modifier) {
        val scale = minOf(size.width / bounds.width, size.height / bounds.height)
        withTransform({
            scale(scale, scale, pivot = Offset.Zero)
            translate(-bounds.left, -bounds.top)
        }) {
            paths.forEachIndexed { index, path ->
                // The bars come first in the drawing.
                val height = if (index < BARS && seconds != null) barHeight(index, seconds.value) else 1f
                scale(1f, height, pivot = path.getBounds().topCenter) { drawPath(path, DimMark) }
            }
        }
    }
}

private const val BARS = 3
private const val LOWEST_BAR = 0.55f

private fun barHeight(
    bar: Int,
    seconds: Float,
): Float {
    val period = 2.6f + bar * 0.7f
    val rise = (1 + sin(2 * PI.toFloat() * (seconds / period + bar * 0.3f))) / 2
    return LOWEST_BAR + (1 - LOWEST_BAR) * rise
}
