package com.calypsan.listenup.client.design.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeTonalSpot
import io.kotest.assertions.withClue
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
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
            for (dark in [false, true]) {
                for (contrast in [0.0, 0.5, 1.0]) {
                    withClue("hue $hue, dark $dark, contrast $contrast") {
                        assertReadable(wallpaperScheme(hue.toDouble(), dark, contrast), dark)
                    }
                }
            }
        }
    }

    /**
     * A light and a dark scheme as Android 15 itself gives them, whose primary container is a strong mid-tone in both
     * and not the pale one the tests above make.
     */
    private val systemLight =
        LightColorScheme.copy(
            primaryContainer = Color(0xFF5E73A9),
            onPrimaryContainer = Color.White,
            surfaceContainer = Color(0xFFEEEDF4),
            onSurface = Color(0xFF1A1B20),
            onSurfaceVariant = Color(0xFF40434B),
        )
    private val systemDark =
        DarkColorScheme.copy(
            primaryContainer = Color(0xFF7A90C8),
            onPrimaryContainer = Color.Black,
            surfaceContainer = Color(0xFF1E1F25),
            onSurface = Color(0xFFFCFAFF),
            onSurfaceVariant = Color(0xFFC9CAD4),
        )

    @Test
    fun `it clears AA in the colours Android 15 gives an app`() {
        assertReadable(systemLight, dark = false)
        assertReadable(systemDark, dark = true)
    }

    @Test
    fun `what keeps its resting colour, like the label of a field, stays readable on a lit row`() {
        for ([scheme, dark] in [
            LightColorScheme to false,
            DarkColorScheme to true,
            systemLight to false,
            systemDark to true,
        ]) {
            contrastRatio(scheme.onSurfaceVariant, LandingInk.fill(scheme, dark)) shouldBeGreaterThanOrEqual 4.0
        }
    }

    @Test
    fun `our own colours are lit as they were drawn`() {
        LandingInk.fill(LightColorScheme, dark = false) shouldBe LightColorScheme.primaryContainer
        LandingInk.fill(DarkColorScheme, dark = true) shouldBe
            DarkColorScheme.primaryContainer.copy(alpha = 0.55f).compositeOver(DarkColorScheme.surfaceContainer)
    }

    @Test
    fun `a lit row still stands out in the system's colours`() {
        contrastRatio(LandingInk.fill(systemLight, dark = false), systemLight.surfaceContainer) shouldBeGreaterThanOrEqual 1.5
        contrastRatio(LandingInk.fill(systemDark, dark = true), systemDark.surfaceContainer) shouldBeGreaterThanOrEqual 1.5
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
