package com.calypsan.listenup.client.design.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeTonalSpot
import io.kotest.assertions.withClue
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import org.junit.Test

/** The words of a row are as readable while it is lit as they are at rest. */
class LandingInkContrastTest {
    private fun assertReadable(
        scheme: ColorScheme,
        dark: Boolean,
    ) {
        contrastRatio(LandingInk.onFill(scheme, dark), LandingInk.fill(scheme, dark)) shouldBeGreaterThanOrEqual AA_TEXT
    }

    @Test
    fun `text on a lit row clears AA in light and dark`() {
        assertReadable(LightColorScheme, dark = false)
        assertReadable(DarkColorScheme, dark = true)
    }

    @Test
    fun `it clears AA in a wallpaper's colours too, at every contrast Android offers`() {
        for (hue in 0 until 360 step 15) {
            for (dark in listOf(false, true)) {
                for (contrast in listOf(0.0, 0.5, 1.0)) {
                    withClue("hue $hue, dark $dark, contrast $contrast") {
                        assertReadable(wallpaperScheme(hue.toDouble(), dark, contrast), dark)
                    }
                }
            }
        }
    }

    /** The roles a lit row uses, as Android 14 and later make them from a wallpaper and its contrast setting. */
    private fun wallpaperScheme(
        hue: Double,
        dark: Boolean,
        contrast: Double,
    ): ColorScheme {
        val scheme = SchemeTonalSpot(Hct.from(hue, 48.0, 40.0), dark, contrast)
        val base = if (dark) DarkColorScheme else LightColorScheme
        return base.copy(
            primaryContainer = Color(scheme.primaryContainer),
            onPrimaryContainer = Color(scheme.onPrimaryContainer),
            onSurface = Color(scheme.onSurface),
            surfaceContainer = Color(scheme.surfaceContainer),
        )
    }
}
