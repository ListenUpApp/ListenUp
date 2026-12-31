package com.calypsan.listenup.client.features.rest

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.bitmapConfig
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import com.calypsan.listenup.client.domain.repository.LIBRARY_WALL_COLUMNS
import com.calypsan.listenup.client.domain.repository.LIBRARY_WALL_ROWS
import com.calypsan.listenup.client.widget.generatedCover
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private val logger = KotlinLogging.logger {}

/** The cover in front: this high, or for a wide one this wide. In dots of a screen 1920 wide, of which a dp has two. */
private const val COVER = 460.0
private const val WIDE_COVER = 620.0
private const val COVER_ROUNDING = 34f
private const val DOTS_TO_A_DP = 2

/** The most dots of the screen that one of the cover's may fill. */
private const val COARSEST = 1.8

/** A cover this close to square is cut to one. */
private const val ALMOST_SQUARE = 1.05

/** How long the screen waits for the cover in front, and for all of those behind it. */
private val CoverWaits = 5.seconds
private val WallWaits = 10.seconds

/** The wall is drawn this small and shown half as large again: it is dark, and a third of the memory. */
private const val WALL_PICTURE_WIDE = 1640
private const val WALL_PICTURE_TALL = 1093
private const val PLACE = 410f
private const val WALL_COVER = 380f
private const val WALL_ROUNDING = 26f

/** The clear edge round the cover in front. */
private const val CLEAR = 1

/**
 * Makes a resting screen's pictures with the covers on this device, or the server's. One at a time, each decoded no
 * larger than it is shown and let go before the next, and none of them into the app's own image cache.
 *
 * @param library The library that is open, if one is.
 */
internal class CoverPainter(
    private val context: Context,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
    private val library: () -> RestingLibrary?,
) : RestingPainter {
    override suspend fun paint(
        book: RestingBook,
        behind: Backdrop?,
    ): RestingPictures? = withContext(worker) { unlessOutOfMemory { pictures(book, behind) } }

    private suspend fun pictures(
        book: RestingBook,
        behind: Backdrop?,
    ): RestingPictures {
        val dot = context.resources.displayMetrics.density / DOTS_TO_A_DP
        val cover =
            coverOf(
                RestingCover(
                    bookId = book.id,
                    title = book.title,
                    coverPath = book.coverPath,
                    coverHash = book.coverHash,
                    author = book.author,
                ),
                side = (WIDE_COVER * dot).roundToInt(),
                waits = CoverWaits,
            )
        val cut = withoutBars(cover.dots())
        val wall =
            (behind as? Backdrop.Wall)?.takeIf { book.id !in it.bookIds }
                ?: unlessOutOfMemory { wallBehind(book.id) }
        return RestingPictures(
            bookId = book.id,
            cover = front(cover, cut, dot),
            behind = wall ?: Backdrop.Ground(ground(cover, cut)),
        )
    }

    /** [cover] as large as it may be shown, turned down, with its corners cut and a clear edge. */
    private fun front(
        cover: Bitmap,
        cut: Cut,
        dot: Float,
    ): CoverPicture {
        val shape = cut.width.toDouble() / cut.height
        val isSquare = shape in 1 / ALMOST_SQUARE..ALMOST_SQUARE
        val wide =
            when {
                isSquare -> COVER
                shape > 1 -> WIDE_COVER
                else -> COVER * shape
            }
        val tall = if (isSquare) COVER else wide / shape
        // Counted in the dots of the cover as it is, which was made no smaller than it is shown.
        val fits = minOf(1.0, COARSEST * minOf(cut.width, cut.height) / minOf(wide, tall))
        val across = (wide * fits * dot).roundToInt()
        val down = (tall * fits * dot).roundToInt()
        val picture = createBitmap(across + 2 * CLEAR, down + 2 * CLEAR)
        Canvas(picture).withTranslation(CLEAR.toFloat(), CLEAR.toFloat()) {
            val wideAsShown = across.toFloat()
            val tallAsShown = down.toFloat()
            val paint = cover.paint(cut = cut, wide = wideAsShown, tall = tallAsShown, dimming = Dimming.FRONT)
            drawRoundRect(0f, 0f, wideAsShown, tallAsShown, COVER_ROUNDING * dot, COVER_ROUNDING * dot, paint)
        }
        val density = context.resources.displayMetrics.density
        return CoverPicture(picture.ready(), width = (across / density).dp, height = (down / density).dp)
    }

    private suspend fun wallBehind(bookId: String): Backdrop.Wall? {
        val places = library()?.drawWall(bookId).orEmpty()
        if (places.size < LIBRARY_WALL_ROWS * LIBRARY_WALL_COLUMNS) return null
        val picture = createBitmap(WALL_PICTURE_WIDE, WALL_PICTURE_TALL)
        val canvas = Canvas(picture)
        canvas.drawColor(Color.BLACK)
        val side = (WALL_COVER * WALL_PICTURE_WIDE / WALL_WIDTH.toFloat()).roundToInt()
        val began = TimeSource.Monotonic.markNow()
        for ([cover, standsAt] in places.withIndex().groupBy({ it.value }, { it.index })) {
            val decoded = coverOf(cover, side, waits = WallWaits - began.elapsedNow())
            val paint =
                decoded
                    .paint(
                        cut = withoutBars(decoded.dots()),
                        wide = WALL_COVER,
                        tall = WALL_COVER,
                        dimming = Dimming.WALL,
                    )
            canvas.withScale(
                x = WALL_PICTURE_WIDE / WALL_WIDTH.toFloat(),
                y = WALL_PICTURE_TALL / WALL_HEIGHT.toFloat(),
            ) {
                standsAt.forEach { drawAt(place = it, paint) }
            }
            decoded.recycle()
        }
        return Backdrop.Wall(picture.ready(), places.mapTo(HashSet()) { it.bookId })
    }

    private fun Canvas.drawAt(
        place: Int,
        paint: Paint,
    ) {
        val row = place / LIBRARY_WALL_COLUMNS
        val left = place % LIBRARY_WALL_COLUMNS * PLACE + if (row % 2 == 1) PLACE / 2 else 0f
        // What reaches past the right edge comes in again at the left one.
        for (x in [left, left - WALL_WIDTH.toFloat()]) {
            withTranslation(x, row * PLACE) {
                drawRoundRect(0f, 0f, WALL_COVER, WALL_COVER, WALL_ROUNDING, WALL_ROUNDING, paint)
            }
        }
    }

    private fun ground(
        cover: Bitmap,
        cut: Cut,
    ): ImageBitmap {
        val whole = Bitmap.createBitmap(cover, cut.left, cut.top, cut.width, cut.height)
        val seed = whole.shrunkTo(SEED_SIDE).dots()
        return Bitmap
            .createBitmap(groundOf(seed), GROUND_DOTS_WIDE, GROUND_DOTS_TALL, Bitmap.Config.ARGB_8888)
            .ready()
    }

    /** The cover, its shorter side about [side] dots, or the one drawn for a book without, or whose own doesn't come in time. */
    private suspend fun coverOf(
        cover: RestingCover,
        side: Int,
        waits: Duration,
    ): Bitmap =
        withTimeoutOrNull(waits) { decode(cover, side) }
            ?: generatedCover(
                bookId = cover.bookId,
                title = cover.title,
                author = cover.author,
                sidePx = side,
                radiusPx = 0f,
            )

    private suspend fun decode(
        cover: RestingCover,
        side: Int,
    ): Bitmap? {
        val path = cover.coverPath ?: cover.coverHash?.let { library()?.fetchCover(cover.bookId) } ?: return null
        val request =
            ImageRequest
                .Builder(context)
                .data(path)
                .size(side, side)
                .scale(Scale.FILL)
                .precision(Precision.INEXACT)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .bitmapConfig(Bitmap.Config.ARGB_8888)
                .allowHardware(false)
                .build()
        val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
        return result.image.toBitmap()
    }
}

/** What [make] makes, or null where there is no memory for it: a television that rests must not end the app. */
private inline fun <T> unlessOutOfMemory(make: () -> T): T? =
    try {
        make()
    } catch (e: OutOfMemoryError) {
        logger.warn(e) { "No memory for a resting screen's pictures" }
        null
    }

/** Paints its [cut] over [wide] by [tall], filling them, with the light turned down. */
private fun Bitmap.paint(
    cut: Cut,
    wide: Float,
    tall: Float,
    dimming: Dimming,
): Paint {
    val scale = maxOf(wide / cut.width, tall / cut.height)
    val share = dimming.of(lightOf(dots(cut))).toFloat()
    val place =
        Matrix().apply {
            setTranslate(-(cut.left + cut.width / 2f), -(cut.top + cut.height / 2f))
            postScale(scale, scale)
            postTranslate(wide / 2, tall / 2)
        }
    val picture = BitmapShader(this, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    picture.setLocalMatrix(place)
    val turnedDown = ColorMatrix()
    turnedDown.setScale(share, share, share, 1f)
    return Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(turnedDown)
        shader = picture
    }
}

private fun Bitmap.dots(cut: Cut = Cut(left = 0, top = 0, right = width, bottom = height)): Dots {
    val colours = IntArray(cut.width * cut.height)
    getPixels(colours, 0, cut.width, cut.left, cut.top, cut.width, cut.height)
    return Dots(colours, cut.width, cut.height)
}

/** A square [side] wide. By halves first: a filter only sees the dots next to each other, and would skip most of them. */
private fun Bitmap.shrunkTo(side: Int): Bitmap {
    var small = this
    while (small.width >= 2 * side && small.height >= 2 * side) small = small.scale(small.width / 2, small.height / 2)
    return small.scale(side, side)
}

/** For the screen, and on its way to it already, so that the first frame doesn't wait. */
private fun Bitmap.ready() = apply { prepareToDraw() }.asImageBitmap()
