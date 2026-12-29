package com.calypsan.listenup.client.features.tv

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.design.components.BookCoverImage
import com.calypsan.listenup.client.design.motion.rememberAmbientLoop
import com.calypsan.listenup.client.features.devicesignin.focusRing
import com.calypsan.listenup.client.features.devicesignin.roomText

/*
 * What a television's screens are built of. Everything here is read from a sofa and worked with a remote, so whatever
 * has the focus is unmistakable, and nothing stands where a television may cut it off.
 */

/** Clear of what a television may cut off at the sides. */
internal val TvEdge = 58.dp

/** The space between the covers of a row. */
internal val TvGap = 24.dp

/** A cover in a row: six stand across a television. */
internal val TvRowCover = 118.dp

private const val CORNER_OF_COVER = 0.075f
private const val FOCUSED_COVER_SCALE = 1.03f
private const val QUIET = 0.72f

/** The sizes of words on a television. */
internal object TvText {
    val hero: TextStyle @Composable get() = roomText(38.sp, 44.sp, FontWeight.Bold)
    val title: TextStyle @Composable get() = roomText(28.sp, 34.sp, FontWeight.Bold)
    val section: TextStyle @Composable get() = roomText(24.sp, 29.sp, FontWeight.Bold)
    val head: TextStyle @Composable get() = roomText(20.sp, 25.sp, FontWeight.SemiBold)
    val lead: TextStyle @Composable get() = roomText(20.sp, 26.sp)
    val body: TextStyle @Composable get() = roomText(18.sp, 25.sp)
    val label: TextStyle @Composable get() = roomText(16.sp, 20.sp, FontWeight.SemiBold)
    val small: TextStyle @Composable get() = roomText(14.sp, 19.sp)
}

/** Words that matter less than the ones beside them. */
@Composable
internal fun quietColor(): Color = LocalContentColor.current.copy(alpha = QUIET)

@Composable
internal fun TvHeading(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, style = TvText.head, modifier = modifier.semantics { heading() })
}

/** The corner of a cover this large. */
internal fun coverCorner(size: Dp): Dp = size * CORNER_OF_COVER

/** A book's cover, which grows a little and gets a ring with the focus. It says nothing: what holds it does. */
@Composable
internal fun TvCover(
    book: TvBook,
    size: Dp,
    isFocused: Boolean,
    modifier: Modifier = Modifier,
    over: @Composable BoxScope.() -> Unit = {},
) {
    val corner = coverCorner(size)
    Box(modifier.size(size).focusLift(isFocused).focusRing(isFocused, corner)) {
        BookCoverImage(
            bookId = book.id,
            coverPath = book.coverPath,
            contentDescription = null,
            title = book.title,
            author = book.authors,
            coverHash = book.coverHash,
            modifier =
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(corner))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        )
        over()
    }
}

/** Grows a little with the focus. */
@Composable
internal fun Modifier.focusLift(
    isFocused: Boolean,
    lifted: Float = FOCUSED_COVER_SCALE,
): Modifier {
    val scale by animateFloatAsState(
        targetValue = if (isFocused) lifted else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** How far through something is. */
@Composable
internal fun TvLine(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    track: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    fill: Color = MaterialTheme.colorScheme.primary,
) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        val round = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = round)
        val done = progress().coerceIn(0f, 1f) * size.width
        // Never narrower than it is high: a sliver would not read as a line.
        if (done >
            0f
        ) {
            drawRoundRect(fill, size = Size(done.coerceAtLeast(size.height), size.height), cornerRadius = round)
        }
    }
}

/** What a list or a button stands on: light under the focus. Its content takes [focusedContent] then. */
@Composable
internal fun focusContainer(
    isFocused: Boolean,
    resting: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
): Color {
    val color by animateColorAsState(
        targetValue = if (isFocused) MaterialTheme.colorScheme.onSurface else resting,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
    )
    return color
}

@Composable
internal fun focusedContent(isFocused: Boolean): Color =
    if (isFocused) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface

private const val BARS_MS = 1_100

/** How high each of the three bars stands, at the start and halfway. */
private val BarHeights = [0.45f to 0.9f, 1f to 0.5f, 0.6f to 1f]

/** Three small bars that rise and fall while a book plays, and stand still where motion is reduced. */
@Composable
internal fun PlayingBars(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val at by rememberAmbientLoop(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(BARS_MS, easing = LinearEasing), RepeatMode.Reverse),
        restValue = 0f,
        label = "playing",
    )
    Canvas(modifier.size(width = 14.dp, height = 14.dp)) {
        val bar = size.width / 4
        BarHeights.forEachIndexed { index, [low, high] ->
            val height = size.height * (low + (high - low) * at)
            drawRoundRect(
                color = color,
                topLeft = Offset(index * bar * 3 / 2, size.height - height),
                size = Size(bar, height),
                cornerRadius = CornerRadius(bar / 2),
            )
        }
    }
}

/** A quiet shape where something will be. */
@Composable
internal fun TvPlaceholder(
    modifier: Modifier = Modifier,
    corner: Dp = 0.dp,
) {
    val shape = if (corner == 0.dp) CircleShape else RoundedCornerShape(corner)
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerLow, shape))
}
