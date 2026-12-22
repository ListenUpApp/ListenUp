package com.calypsan.listenup.client.design.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance

/**
 * The colours of the row or button a listener was just taken to, while it is lit. Drawn from the scheme's own coral
 * roles, so they follow a dynamic scheme, with a quieter fill in the dark, where a full coral block would glare.
 */
object LandingInk {
    private const val DARK_FILL_ALPHA = 0.55f
    private const val HALO_ALPHA = 0.26f

    /** Added to both luminances in a contrast ratio (WCAG 2.2, "contrast ratio"). */
    private const val CONTRAST_FLARE = 0.05f

    /** The fill of a lit row, over [ColorScheme.surfaceContainer]. */
    fun fill(
        scheme: ColorScheme,
        dark: Boolean,
    ): Color =
        if (dark) {
            scheme.primaryContainer.copy(alpha = DARK_FILL_ALPHA).compositeOver(scheme.surfaceContainer)
        } else {
            scheme.primaryContainer
        }

    /** The fill of a lit row in the current theme. */
    @Composable
    fun fill(): Color = fill(MaterialTheme.colorScheme, LocalDarkTheme.current)

    /**
     * All text on [fill]: whichever of the scheme's two inks is easier to read there. That isn't always the container's
     * own: with Android's contrast setting raised, the container turns dark in a light scheme, and in a dark one its
     * ink is made for a brighter fill than this one.
     */
    fun onFill(
        scheme: ColorScheme,
        dark: Boolean,
    ): Color {
        val fill = fill(scheme, dark).luminance()
        val inks: List<Color> = [scheme.onPrimaryContainer, scheme.onSurface]
        return inks.maxBy { ink ->
            val [darker, lighter] = [fill, ink.luminance()].sorted()
            (lighter + CONTRAST_FLARE) / (darker + CONTRAST_FLARE)
        }
    }

    /** All text on [fill] in the current theme. */
    @Composable
    fun onFill(): Color = onFill(MaterialTheme.colorScheme, LocalDarkTheme.current)

    /** The ring around a lit button or field, which keeps its own fill. */
    @Composable
    fun halo(): Color = MaterialTheme.colorScheme.primary.copy(alpha = HALO_ALPHA)
}
