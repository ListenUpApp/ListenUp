package com.calypsan.listenup.client.features.rest

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DoubleState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.AbsoluteAlignment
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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.calypsan.listenup.client.design.components.BookCoverImage
import com.calypsan.listenup.client.design.components.ListenUpFullScreenDialog
import com.calypsan.listenup.client.design.motion.LocalReduceMotion
import kotlin.math.PI
import kotlin.math.sin
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.brand_mark
import org.jetbrains.compose.resources.vectorResource

/** The rest of the screen this is part of. Null where screens don't rest: everywhere but on a television. */
val LocalScreenRest = staticCompositionLocalOf<ScreenRest?> { null }

/**
 * Lets the screen under it rest when [rest] says so. In a window of its own, so that it covers open sheets too.
 *
 * @param painter Makes the pictures of a playing book, before the screen begins to rest over it.
 * @param lightOf How bright a cover is, from 0 to 1, or null when that can't be told.
 */
@Composable
internal fun ScreenRestHost(
    rest: ScreenRest,
    painter: RestingPainter,
    lightOf: suspend (coverPath: String) -> Float? = { null },
) {
    val isOnTop = LocalWindowInfo.current.isWindowFocused
    // The keys pressed in an open sheet don't get here. The longer wait keeps the rest from interrupting them.
    val after = if (rest.isListening && isOnTop) RestsWhileListening else RestsElsewhere
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var pictures by remember(rest) { mutableStateOf<RestingPictures?>(null) }
    val latestPainter by rememberUpdatedState(painter)
    LaunchedEffect(rest, after, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            rest.watch(after) {
                pictures = rest.book?.takeIf { it.isPlaying }?.let { latestPainter.paint(it, behind = null) }
            }
        }
    }
    // Whoever comes back to the app finds it as they left it.
    LifecycleStartEffect(rest) { onStopOrDispose { rest.wake() } }
    var isThere by remember(rest) { mutableStateOf(false) }
    if (rest.isResting) SideEffect { isThere = true }
    if (rest.isResting || isThere) {
        ListenUpFullScreenDialog(onDismissRequest = rest::wake) {
            RestingWindow(staysOn = rest.isResting && rest.isListening)
            RestingScreen(
                book = rest.book,
                onWake = rest::wake,
                painter = painter,
                pictures = pictures,
                isWaking = !rest.isResting,
                onGone = {
                    isThere = false
                    pictures = null
                },
                covers = rest.covers,
                lightOf = lightOf,
            )
        }
    }
}

/** How long the page under it takes to melt away, and to come back. */
private const val COMES_IN = 2.5
private const val GOES_IN = 0.25

/** How long one picture takes to go dark, and the next to come out of the dark. */
private const val CLOSES_IN = 0.7
private const val OPENS_IN = 0.9

/**
 * @param pictures Those of [book], if they are made already.
 * @param isWaking Whether somebody pressed a key: then it goes, and says so with [onGone].
 */
@Composable
internal fun RestingScreen(
    book: RestingBook?,
    onWake: () -> Unit,
    painter: RestingPainter,
    pictures: RestingPictures? = null,
    isWaking: Boolean = false,
    onGone: () -> Unit = {},
    covers: List<RestingCover> = [],
    lightOf: suspend (coverPath: String) -> Float? = { null },
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val seconds = rememberSeconds()
    var presence by remember { mutableStateOf(Fade(from = 0.0, to = 1.0, lasts = COMES_IN)) }
    LaunchedEffect(isWaking) {
        if (!isWaking) return@LaunchedEffect
        presence = presence.turnedTo(0.0, seconds.doubleValue, GOES_IN)
        seconds.reach(presence.ends)
        onGone()
    }
    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                val key = RestKey.of(event.key)
                // Once it is let go: what is left of the press must not reach the screen underneath.
                if (key.wakes && event.type == KeyEventType.KeyUp) onWake()
                !key.acts
            }.focusRequester(focus)
            .focusable()
            .clearAndSetSemantics { if (book != null) contentDescription = book.part ?: book.title }
            .graphicsLayer { alpha = presence.at(seconds.doubleValue).toFloat() }
            .background(Color.Black),
        contentAlignment = AbsoluteAlignment.TopLeft,
    ) {
        Stage(book = book, painter = painter, pictures = pictures, seconds = seconds) {
            Library(covers, lightOf, seconds)
        }
    }
}

/** What a resting screen shows. */
private enum class Shows { BOOK, DARK, LIBRARY }

/** How long a book that was paused from elsewhere stays, before the screen shows what it does when nothing plays. */
private val PausedStays = 5.minutes

@Composable
private fun shows(
    book: RestingBook?,
    isPausingSoon: Boolean,
): Shows {
    val isListening = book?.isPlaying == true
    // Once the sleep timer has paused the book, somebody is asleep: nothing shows until they are awake again.
    var isAsleep by remember { mutableStateOf(false) }
    if (isListening) SideEffect { isAsleep = isPausingSoon }
    var stays by remember { mutableStateOf(isListening) }
    LaunchedEffect(isListening) {
        if (!isListening) delay(PausedStays)
        stays = isListening
    }
    return when {
        isListening -> Shows.BOOK
        isAsleep -> Shows.DARK
        book != null && stays -> Shows.BOOK
        else -> Shows.LIBRARY
    }
}

/** One picture at a time, and the dark between two. The next is made in that dark, so that only one is ever kept. */
@Composable
private fun Stage(
    book: RestingBook?,
    painter: RestingPainter,
    pictures: RestingPictures?,
    seconds: DoubleState,
    library: @Composable () -> Unit,
) {
    val isPausingSoon = book != null && everySecond(book) { it.isPausingSoon() }
    val shows = shows(book, isPausingSoon)
    val next = shows to if (shows == Shows.BOOK) book?.id else null
    var onStage by remember { mutableStateOf(next) }
    var painted by remember { mutableStateOf(pictures) }
    var curtain by remember { mutableStateOf(Fade(from = 0.0, to = 0.0)) }
    val latest by rememberUpdatedState(book)
    LaunchedEffect(next) {
        val [show, bookId] = next
        if (next != onStage || painted?.bookId != bookId) {
            curtain = curtain.turnedTo(1.0, seconds.doubleValue, CLOSES_IN)
            seconds.reach(curtain.ends)
            val behind = painted?.behind
            painted = null
            onStage = next
            if (show == Shows.BOOK) painted = latest?.let { painter.paint(it, behind) }
        }
        if (show != Shows.DARK) curtain = curtain.turnedTo(0.0, seconds.doubleValue, OPENS_IN)
    }
    // The book on the stage goes with its own words, not with those of the one that comes after it.
    var staged by remember { mutableStateOf(book) }
    if (book != null && book.id == onStage.second) SideEffect { staged = book }
    val mood =
        when {
            book?.isPlaying != true -> RestingMood.PAUSED
            isPausingSoon -> RestingMood.LAST_MINUTE
            else -> RestingMood.PLAYING
        }
    val light = remember { mutableStateOf(RestingLight(mood)) }
    LaunchedEffect(mood, shows) {
        if (shows == Shows.BOOK) light.value = light.value.turned(mood, seconds.doubleValue)
    }

    val here = staged
    val drawn = painted
    when (onStage.first) {
        Shows.BOOK -> {
            if (here != null &&
                drawn?.bookId == here.id
            ) {
                RestingPlayer(book = here, pictures = drawn, light = light, seconds = seconds)
            }
        }

        Shows.DARK -> {}

        Shows.LIBRARY -> {
            library()
        }
    }
    Spacer(
        Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = curtain.at(seconds.doubleValue).toFloat() }
            .background(Color.Black),
    )
}

/** What shows while nothing plays. */
@Composable
private fun Library(
    covers: List<RestingCover>,
    lightOf: suspend (coverPath: String) -> Float?,
    seconds: DoubleState,
) {
    if (covers.isNotEmpty()) {
        PassingCovers(covers, lightOf, seconds)
    } else if (LocalReduceMotion.current) {
        FromPlaceToPlace { BreathingMark(null, Modifier.size(MarkWidth, MarkHeight)) }
    } else {
        BreathingMark(
            seconds,
            Modifier
                .graphicsLayer {
                    val dot = density / 2
                    val [x, y] = frontAt(seconds.doubleValue, size.width / dot.toDouble(), size.height / dot.toDouble())
                    translationX = x.toFloat() * dot
                    translationY = y.toFloat() * dot
                }.size(MarkWidth, MarkHeight),
        )
    }
}

private val MarkWidth = 80.dp
private val MarkHeight = 75.dp
private const val FADE_MS = 3_000
private val StaysFor = 24.seconds

/** What [read] says about the [book], looked at again every second: a tick of the player changes nothing here. */
@Composable
internal fun <T> everySecond(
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

private const val NANOS = 1e9

/** Seconds since this came on the screen, frame by frame. */
@Composable
private fun rememberSeconds(): DoubleState {
    val seconds = remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(seconds) {
        val start = withInfiniteAnimationFrameNanos { it }
        while (true) withInfiniteAnimationFrameNanos { seconds.doubleValue = (it - start) / NANOS }
    }
    return seconds
}

private suspend fun DoubleState.reach(moment: Double) {
    snapshotFlow { doubleValue }.first { it >= moment }
}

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

private val DimMark = Color(0xFF544F4C)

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
    seconds: DoubleState,
) {
    if (LocalReduceMotion.current) {
        FromPlaceToPlace { turn -> DimCover(covers[turn % covers.size], PassingSize, lightOf) }
        return
    }
    // Which covers there are changes four times a minute; where they are, every frame, and only where it is drawn.
    val numbers by remember(seconds) {
        derivedStateOf { passingCovers(seconds.doubleValue.toFloat()).map { it.number } }
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
        val roomAcross = maxWidth - PassingSize
        val roomDown = maxHeight - PassingSize - Slide
        for (number in numbers) {
            key(number) {
                Box(
                    Modifier.graphicsLayer {
                        val cover = passingCovers(seconds.doubleValue.toFloat()).firstOrNull { it.number == number }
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

/** The mark, its bars rising and falling with the [seconds], or still without them. */
@Composable
private fun BreathingMark(
    seconds: DoubleState?,
    modifier: Modifier,
) {
    val mark = vectorResource(Res.drawable.brand_mark)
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
                val height = if (index < BARS && seconds != null) barHeight(index, seconds.doubleValue) else 1f
                scale(1f, height, pivot = path.getBounds().topCenter) { drawPath(path, DimMark) }
            }
        }
    }
}

private const val BARS = 3
private const val LOWEST_BAR = 0.55f

private fun barHeight(
    bar: Int,
    seconds: Double,
): Float {
    val period = 2.6 + bar * 0.7
    val rise = ((1 + sin(2 * PI * (seconds / period + bar * 0.3))) / 2).toFloat()
    return LOWEST_BAR + (1 - LOWEST_BAR) * rise
}
