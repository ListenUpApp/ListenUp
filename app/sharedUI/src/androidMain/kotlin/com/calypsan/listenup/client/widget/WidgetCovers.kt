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
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Longest side, in pixels, a cover is kept decoded at: the largest slot (120dp) at 3x. A widget's pictures may use at
 * most one and a half screens of pixels between them, and four of these are a fraction of the smallest screen.
 */
internal const val WIDGET_COVER_PX = 360

/** The widget's covers from this device's copies. Keeps the shown books' decoded, so a minute's step reads no files. */
internal class WidgetCovers(
    private val locator: CoverFileLocator,
    private val fetcher: CoverFetcher,
    private val dispatcher: CoroutineDispatcher,
) : CoverSource {
    private var held: Map<CoverKey, Bitmap> = emptyMap()
    private val asked = mutableSetOf<CoverKey>()

    override suspend fun load(books: List<NowListeningBook>): Map<String, Bitmap> =
        withContext(dispatcher) {
            held =
                buildMap {
                    for (book in books) {
                        val cover = held[book.key] ?: decode(book) ?: continue
                        put(book.key, cover)
                    }
                }
            held.mapKeys { [key, _] -> key.bookId }
        }

    /** Asks for each cover once: a phone that is offline must not try again every minute of a book. */
    override suspend fun fetchMissing(books: List<NowListeningBook>): Boolean =
        books
            .filter { it.coverHash != null && it.key !in held && asked.add(it.key) }
            .map { fetcher.download(BookId(it.bookId)) }
            .any { it is AppResult.Success && it.data }

    private fun decode(book: NowListeningBook): Bitmap? = decodeCover(locator.coverFile(book.bookId))
}

private data class CoverKey(
    val bookId: String,
    val coverHash: String?,
)

private val NowListeningBook.key: CoverKey get() = CoverKey(bookId, coverHash)

/** [file] decoded no smaller than it will be drawn and then scaled to [WIDGET_COVER_PX], or null if it is no picture. */
private fun decodeCover(file: File): Bitmap? {
    if (!file.exists()) return null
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
