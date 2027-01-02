package com.calypsan.listenup.client.features.rest

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.design.motion.LocalReduceMotion
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.features.nowplaying.text
import com.calypsan.listenup.client.presentation.player.ChapterName
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_time_left
import listenup.composeapp.generated.resources.player_mini_paused
import listenup.composeapp.generated.resources.tv_sleep_pausing_soon
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** A television's screen is 1920 of these wide, and 960 dp. */
private const val DOTS_TO_A_DP = 2

private fun Density.px(dots: Double): Float = (dots / DOTS_TO_A_DP).toFloat() * density

private fun Density.dots(px: Float): Double = px / density.toDouble() * DOTS_TO_A_DP

/** The front is as wide as a line of its words, whichever shape its cover has. */
private const val FRONT_WIDE = 620.0
private val FrontWidth = 310.dp
private val WordsBelowCover = 15.dp
private val BetweenLines = 3.dp
private val TitleLine = 25.sp
private val OtherLine = 20.sp
private const val TITLE_LINES = 2

/** Around the words in the layer they are drawn to, so that it doesn't cut their shadow. */
private val ShadowRoom = 14.dp
private val ShadowBlur = 8.dp

/**
 * The book that plays: its cover and words, slowly crossing the screen, over covers of other books or over its own
 * colours. Nothing here composes, measures or draws again as it moves: each frame only moves layers.
 *
 * @param clock Read only where layers are placed.
 */
@Composable
internal fun RestingPlayer(
    book: RestingBook,
    pictures: RestingPictures,
    light: State<RestingLight>,
    clock: RestingClock,
) {
    val standing =
        ifOrNull(LocalReduceMotion.current) {
            remember(clock) {
                derivedStateOf { stillAt(clock.seconds) }
            }
        }
    val tall = frontHeight(pictures.cover.height)
    Moves(clock) { seconds ->
        if (standing == null) seconds else minOf(meltsFrom(seconds), light.value.movesFrom(seconds))
    }

    fun still(): StandingStill? = standing?.value

    fun frontPlace(): Place =
        still()?.let { frontStillAt(it.turn, FRONT_WIDE, tall) }
            ?: frontAt(clock.seconds, FRONT_WIDE, tall)

    fun frontShows(): Double = still()?.frontShows ?: 1.0

    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = AbsoluteAlignment.TopLeft) {
        Behind(pictures.behind, at = { still()?.behind ?: clock.seconds })
        if (standing != null) {
            Behind(pictures.behind, at = { standing.value.over }, shows = { standing.value.overShows })
        }
        FrontCover(
            cover = pictures.cover,
            hasShade = pictures.behind is Backdrop.Wall,
            modifier =
                Modifier.graphicsLayer {
                    // The cover lies on its shade alone, so each may fade by itself: no picture of both is needed.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = frontShows().toFloat()
                    moveTo(frontPlace())
                },
        )
        // Over the picture instead of fading it, which would take a second picture as large as the screen.
        Spacer(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = light.value.sheetAt(clock.seconds).toFloat() }
                .background(Color.Black),
        )
        Words(
            book = book,
            mood = light.value.mood,
            modifier =
                Modifier
                    .graphicsLayer {
                        // Letters in a layer of their own move with it, by parts of a pixel. Otherwise they may snap to whole ones.
                        compositingStrategy = CompositingStrategy.Offscreen
                        alpha = (frontShows() * light.value.wordsAt(clock.seconds)).toFloat()
                        moveTo(frontPlace())
                        translationX -= ShadowRoom.toPx()
                        translationY += (pictures.cover.height + WordsBelowCover - ShadowRoom).toPx()
                    }.padding(ShadowRoom)
                    .width(FrontWidth),
        )
    }
}

private fun GraphicsLayerScope.moveTo(place: Place) {
    translationX = px(place.x)
    translationY = px(place.y)
}

/**
 * How tall cover and words are, with a title of two lines. It holds for as long as the book is there: by another height
 * they would be elsewhere on their way at once, and jump.
 */
@Composable
private fun frontHeight(cover: Dp): Double =
    with(LocalDensity.current) {
        val words = TitleLine.toPx() * TITLE_LINES + 2 * OtherLine.toPx() + 2 * BetweenLines.toPx()
        dots((cover + WordsBelowCover).toPx() + words)
    }

@Composable
private fun Behind(
    backdrop: Backdrop,
    at: () -> Double,
    shows: () -> Double = { 1.0 },
) {
    val wall = remember(backdrop) { (backdrop as? Backdrop.Wall)?.let { repeated(it.picture) } }
    Spacer(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                compositingStrategy = CompositingStrategy.ModulateAlpha
                alpha = shows().toFloat()
                if (wall == null) {
                    moveTo(groundAt(at()))
                } else {
                    moveTo(wallAt(at()))
                    rotationZ = WALL_TILT_DEGREES.toFloat()
                }
            }.drawBehind { if (wall == null) drawGround(backdrop.picture) else drawWall(wall, backdrop.picture) },
    )
}

private fun repeated(picture: ImageBitmap) =
    ShaderBrush(ImageShader(picture, tileModeX = TileMode.Repeated, tileModeY = TileMode.Repeated))

private fun DrawScope.drawWall(
    wall: Brush,
    picture: ImageBitmap,
) {
    val across = px(WALL_WIDTH) / picture.width
    val down = px(WALL_HEIGHT) / picture.height
    scale(across, down, pivot = Offset.Zero) {
        drawRect(wall, size = Size(px(WALL_SHOWN_WIDTH) / across, px(WALL_SHOWN_HEIGHT) / down))
    }
}

private fun DrawScope.drawGround(picture: ImageBitmap) =
    drawImage(
        picture,
        dstOffset = IntOffset.Zero,
        dstSize = IntSize(px(GROUND_WIDTH).roundToInt(), px(GROUND_HEIGHT).roundToInt()),
    )

@Composable
private fun FrontCover(
    cover: CoverPicture,
    hasShade: Boolean,
    modifier: Modifier,
) {
    val isRightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        modifier
            .width(FrontWidth)
            .drawBehind { if (hasShade) drawShade(isRightToLeft, belowTop = cover.height) },
        contentAlignment = Alignment.TopStart,
    ) {
        val pixel = with(LocalDensity.current) { 1.toDp() }
        Box(Modifier.size(cover.width, cover.height), contentAlignment = Alignment.Center) {
            Image(
                bitmap = cover.picture,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.requiredSize(cover.width + pixel * 2, cover.height + pixel * 2),
            )
        }
    }
}

private const val SHADE_WIDE = 1500.0
private const val SHADE_TALL = 1010.0
private const val SHADE = 0.93

/** Where its middle is: a little beside the cover's, and as far below its foot as makes room for the words. */
private const val SHADE_ACROSS = 290.0
private const val SHADE_BELOW_COVER = 85.0
private const val SHADE_STEPS = 10

/** How far down the bell the shade ends. */
private const val BELL_ENDS = 2.97

/** From the middle out, as a bell curve that ends at nothing: there is no edge to see. */
private val shadeStops =
    Array(SHADE_STEPS + 1) { step ->
        val share = step.toDouble() / SHADE_STEPS
        val dark = (bell(share * BELL_ENDS) - bell(BELL_ENDS)) / (1 - bell(BELL_ENDS))
        share.toFloat() to Color.Black.copy(alpha = (SHADE * dark).toFloat())
    }

/** Keeps the covers behind from distracting from the one in front, and its words readable. */
private fun DrawScope.drawShade(
    isRightToLeft: Boolean,
    belowTop: Dp,
) {
    val radius = px(SHADE_WIDE / 2)
    val across = px(if (isRightToLeft) FRONT_WIDE - SHADE_ACROSS else SHADE_ACROSS)
    val down = belowTop.toPx() + px(SHADE_BELOW_COVER)
    withTransform({
        translate(across, down)
        scale(1f, (SHADE_TALL / SHADE_WIDE).toFloat(), pivot = Offset.Zero)
    }) {
        drawCircle(
            Brush.radialGradient(colorStops = shadeStops, center = Offset.Zero, radius = radius),
            radius = radius,
            center = Offset.Zero,
        )
    }
}

private const val TITLE_SHOWS = 0.66f
private const val OTHERS_SHOW = 0.52f
private const val WORDS_CHANGE_MS = 1_000

@Composable
private fun Words(
    book: RestingBook,
    mood: RestingMood,
    modifier: Modifier,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val shadow = with(LocalDensity.current) { Shadow(Color.Black, blurRadius = ShadowBlur.toPx()) }
    val title =
        MaterialTheme.typography.titleLarge.copy(
            fontSize = 21.sp,
            lineHeight = TitleLine,
            fontWeight = FontWeight.SemiBold,
            color = ink.copy(alpha = TITLE_SHOWS),
            shadow = shadow,
        )
    val others =
        MaterialTheme.typography.titleMedium.copy(
            fontSize = 16.sp,
            lineHeight = OtherLine,
            fontWeight = FontWeight.Normal,
            color = ink.copy(alpha = OTHERS_SHOW),
            shadow = shadow,
        )
    Crossfade((book.part ?: book.title) to book.author, modifier, tween(WORDS_CHANGE_MS)) { [name, author] ->
        Column(verticalArrangement = Arrangement.spacedBy(BetweenLines)) {
            Line(name, title, maxLines = TITLE_LINES)
            if (author.isNotBlank()) Line(author, others)
            Crossfade(whereItIs(book, mood), animationSpec = tween(WORDS_CHANGE_MS)) { PlaceLine(it, others) }
        }
    }
}

@Composable
private fun Line(
    text: String,
    style: TextStyle,
    maxLines: Int = 1,
    modifier: Modifier = Modifier.width(FrontWidth),
) = Text(
    text = text,
    style = style,
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier,
)

/** With spaces that count as part of its width, also at the end of a text. */
private const val BETWEEN = "\u00A0·\u00A0"

/** [place] on one line. Where there is too little room for it, what comes before the time gives way. */
@Composable
private fun PlaceLine(
    place: RestingPlace,
    style: TextStyle,
) {
    Row(Modifier.width(FrontWidth)) {
        if (place.before != null) {
            Line(place.before, style, modifier = Modifier.weight(1f, fill = false))
            Line(BETWEEN, style, modifier = Modifier)
        }
        Line(place.left, style, modifier = Modifier)
    }
}

/** "Chapter 12 · 6h 41m left": what is [left], and what stands [before] it. */
private data class RestingPlace(
    val before: String?,
    val left: String,
)

@Composable
private fun whereItIs(
    book: RestingBook,
    mood: RestingMood,
): RestingPlace {
    val left = everySecond(book) { it.timeLeft() }
    val timeLeft = stringResource(Res.string.book_time_left, shortDuration(left.inWholeMilliseconds))
    return when (mood) {
        RestingMood.LAST_MINUTE -> {
            RestingPlace(before = null, left = stringResource(Res.string.tv_sleep_pausing_soon))
        }

        RestingMood.PAUSED -> {
            RestingPlace(before = stringResource(Res.string.player_mini_paused), left = timeLeft)
        }

        RestingMood.PLAYING -> {
            RestingPlace(before = book.chapter?.takeIf { it != ChapterName.WholeBook }?.text(), left = timeLeft)
        }
    }
}
