package com.calypsan.listenup.client.widget

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.automotive.CoverFetcher
import com.calypsan.listenup.client.automotive.CoverFileLocator
import com.calypsan.listenup.client.design.components.coverFallbackPalette
import com.calypsan.listenup.client.presentation.nowlistening.NowListeningBook
import com.calypsan.listenup.core.BookId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Longest side, in pixels, a cover is kept decoded at: the largest slot (120dp) at 3x. A widget's pictures may use at
 * most one and a half screens of pixels between them, and four of these are a fraction of the smallest screen.
 */
internal const val WIDGET_COVER_PX = 360

/** How long a cover the server did not send is left alone: an offline phone must not ask at every minute of a book. */
private val ASK_AGAIN_AFTER = 10.minutes

/** How long sync may take to drop the old picture after storing a cover's new hash (BookMirrorApply.upsert). */
private val SYNC_DROPS_WITHIN = 2.seconds

/** The widget's covers from this device's copies. Keeps the shown books' decoded, so a minute's step decodes nothing. */
internal class WidgetCovers(
    private val locator: CoverFileLocator,
    private val fetcher: CoverFetcher,
    private val dispatcher: CoroutineDispatcher,
    private val clock: TimeSource = TimeSource.Monotonic,
) : CoverSource {
    private var held: Map<String, HeldCover> = emptyMap()
    private val asked = mutableMapOf<CoverKey, TimeMark>()

    override suspend fun load(books: List<NowListeningBook>): Map<String, Bitmap> =
        withContext(dispatcher) {
            held =
                buildMap {
                    for (book in books) {
                        val cover = current(book) ?: continue
                        put(book.bookId, cover)
                    }
                }
            held.mapValues { it.value.picture }
        }

    override suspend fun fetchMissing(books: List<NowListeningBook>): Boolean {
        val replaced = droppedBySync(books)
        val missing = books.filter { it.coverHash != null && (it.bookId !in held || it in replaced) && it.isDue() }
        val arrived =
            missing.map { book ->
                val answer = fetcher.download(BookId(book.bookId))
                // Only now: a download called off by the widget's next change was never answered.
                asked[book.key] = clock.markNow()
                answer is AppResult.Success && answer.data
            }
        return replaced.isNotEmpty() || arrived.any { it }
    }

    /** What is held for [book] while its file is the one it was read from, or the file as it is now. */
    private fun current(book: NowListeningBook): HeldCover? {
        val file = locator.coverFile(book.bookId)
        val stamp = file.stamp() ?: return null
        val known = held[book.bookId]
        if (known?.stamp == stamp) return known
        return decodeCover(file)?.let { HeldCover(it, stamp, book.coverHash) }
    }

    /**
     * The [books] whose cover changed on the server and whose old picture sync has dropped by now. The first drawing
     * after such a change can still find the old picture. One that sync leaves in place is the listener's own, not
     * uploaded yet, and is kept.
     */
    private suspend fun droppedBySync(books: List<NowListeningBook>): List<NowListeningBook> {
        val changed = books.filter { book -> held[book.bookId]?.let { it.coverHash != book.coverHash } == true }
        if (changed.isEmpty()) return []
        delay(SYNC_DROPS_WITHIN)
        val stamps = withContext(dispatcher) { changed.associate { it.bookId to locator.coverFile(it.bookId).stamp() } }
        val [kept, dropped] = changed.partition { held.getValue(it.bookId).stamp == stamps[it.bookId] }
        held = held + kept.associate { it.bookId to held.getValue(it.bookId).copy(coverHash = it.coverHash) }
        return dropped
    }

    private fun NowListeningBook.isDue(): Boolean = asked[key]?.let { it.elapsedNow() >= ASK_AGAIN_AFTER } != false
}

/** A decoded cover, the file it was read from, and the server's hash it was read under. */
private data class HeldCover(
    val picture: Bitmap,
    val stamp: FileStamp,
    val coverHash: String?,
)

/** Tells one file at a path from the next one put there. */
private data class FileStamp(
    val modifiedAt: Long,
    val size: Long,
)

private fun File.stamp(): FileStamp? = if (exists()) FileStamp(lastModified(), length()) else null

private data class CoverKey(
    val bookId: String,
    val coverHash: String?,
)

private val NowListeningBook.key: CoverKey get() = CoverKey(bookId, coverHash)

/** [file] decoded no smaller than it will be drawn and then scaled to [WIDGET_COVER_PX], or null if it is no picture. */
private fun decodeCover(file: File): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val side = minOf(bounds.outWidth, bounds.outHeight)
    if (side <= 0) return null
    var sample = 1
    while (side / (sample * 2) >= WIDGET_COVER_PX) sample *= 2
    val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    return decoded?.let { squareCover(it, minOf(WIDGET_COVER_PX, side), radiusPx = 0f) }
}

/** [source]'s centre square drawn [sidePx] wide with rounded corners. In the bitmap, as Android 11 can't clip a view. */
internal fun squareCover(
    source: Bitmap,
    sidePx: Int,
    radiusPx: Float,
): Bitmap =
    drawSquare(sidePx) { canvas ->
        val scale = sidePx.toFloat() / minOf(source.width, source.height)
        val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        shader.setLocalMatrix(
            Matrix().apply {
                setScale(scale, scale)
                postTranslate((sidePx - source.width * scale) / 2, (sidePx - source.height * scale) / 2)
            },
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
        canvas.drawRoundRect(0f, 0f, sidePx.toFloat(), sidePx.toFloat(), radiusPx, radiusPx, paint)
    }

/**
 * The app's generated cover ([com.calypsan.listenup.client.design.components.BookCoverFallback]) as a picture, since a
 * widget can't compose one: the same colours, frame, title and author at the same proportions.
 */
internal fun generatedCover(
    bookId: String,
    title: String,
    author: String,
    sidePx: Int,
    radiusPx: Float,
): Bitmap =
    drawSquare(sidePx) { canvas ->
        val [top, bottom, ink] = coverFallbackPalette(seed = bookId)
        val side = sidePx.toFloat()
        val paper =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, side, side, top.toArgb(), bottom.toArgb(), Shader.TileMode.CLAMP)
            }
        canvas.drawRoundRect(0f, 0f, side, side, radiusPx, radiusPx, paper)
        val frame =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = maxOf(1f, side * 0.011f)
                color = ink.copy(alpha = 0.18f).toArgb()
            }
        val inset = side * 0.06f
        val frameRadius = radiusPx * 0.66f
        canvas.drawRoundRect(inset, inset, side - inset, side - inset, frameRadius, frameRadius, frame)

        val titleText = coverText(text = title, side = side, sizeFraction = 0.135f, color = ink, maxLines = 3)
        val authorText =
            coverText(
                text = author.uppercase(),
                side = side,
                sizeFraction = 0.052f,
                color = ink.copy(alpha = 0.78f),
                maxLines = 1,
            )
        val ruleGap = side * 0.045f
        val authorHeight = if (author.isBlank()) 0f else ruleGap * 2 + authorText.height
        canvas.translate((side - titleText.width) / 2, (side - titleText.height - authorHeight) / 2)
        titleText.draw(canvas)
        if (author.isNotBlank()) {
            canvas.translate(0f, titleText.height + ruleGap)
            val rule = Paint().apply { color = ink.copy(alpha = 0.45f).toArgb() }
            val middle = titleText.width / 2f
            val halfRule = side * 0.08f
            val ruleHeight = maxOf(1f, side * 0.012f)
            canvas.drawRect(middle - halfRule, 0f, middle + halfRule, ruleHeight, rule)
            canvas.translate(0f, ruleGap)
            authorText.draw(canvas)
        }
    }

private fun coverText(
    text: String,
    side: Float,
    sizeFraction: Float,
    color: Color,
    maxLines: Int,
): StaticLayout {
    val paint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = side * sizeFraction
            typeface = Typeface.DEFAULT_BOLD
            this.color = color.toArgb()
        }
    val lineWidth = side * 0.72f
    return StaticLayout.Builder
        .obtain(text, 0, text.length, paint, lineWidth.toInt())
        .setAlignment(Layout.Alignment.ALIGN_CENTER)
        .setIncludePad(false)
        .setMaxLines(maxLines)
        .setEllipsize(TextUtils.TruncateAt.END)
        .build()
}

private inline fun drawSquare(
    sidePx: Int,
    draw: (Canvas) -> Unit,
): Bitmap = createBitmap(sidePx, sidePx).also { draw(Canvas(it)) }
