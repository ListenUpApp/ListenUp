package com.calypsan.listenup.client.design.qr

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import kotlin.math.floor

/** What the standard asks to be left light around a code, in modules. */
internal const val QR_MARGIN = 4

/**
 * [link] as a QR code with the light margin readers need, in black on whatever light surface it stands on.
 *
 * Every module is a whole number of pixels, as large as fits, so no edge is blurred.
 */
@Composable
internal fun QrImage(
    link: String,
    modifier: Modifier = Modifier,
) {
    val code = remember(link) { QrCode.of(link) }
    Canvas(modifier) {
        val module = wholeModule(size.minDimension, code)
        val left = floor((size.width - module * code.size) / 2)
        val top = floor((size.height - module * code.size) / 2)
        code.forEachDark { x, y ->
            drawRect(Color.Black, Offset(left + x * module, top + y * module), Size(module, module))
        }
    }
}

/** The size in pixels of one module of [code] when it and its margin fill [box]. */
internal fun wholeModule(
    box: Float,
    code: QrCode,
): Float = floor(box / (code.size + 2 * QR_MARGIN)).coerceAtLeast(1f)

internal inline fun QrCode.forEachDark(action: (x: Int, y: Int) -> Unit) {
    for (y in 0 until size) {
        for (x in 0 until size) if (isDark(x, y)) action(x, y)
    }
}
