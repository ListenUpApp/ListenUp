package com.calypsan.listenup.client.design.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

/**
 * The colours of the row or button a listener was just taken to, while it is lit. Drawn from the scheme's own coral
 * roles, so they follow a dynamic scheme, with a quieter fill in the dark, where a full coral block would glare.
 */
object LandingInk {
    private const val LIGHT_STRENGTH = 1f
    private const val DARK_STRENGTH = 0.55f
    private const val LEAST_STRENGTH = 0.1f
    private const val STRENGTH_STEP = 0.05f

    /**
     * What a lit row leaves the ink of everything in it that keeps its resting colour, such as a field's label or an
     * icon. A little under WCAG's 4.5:1, for the second and a half it lasts, as our own light scheme is at 4.2:1.
     */
    private const val RESTING_INK_CONTRAST = 4.0

    private const val HALO_ALPHA = 0.26f

    /**
     * The fill of a lit row, over [ColorScheme.surfaceContainer]: as strong as [RESTING_INK_CONTRAST] allows. The
     * colours Android takes from a wallpaper have a mid-tone container, on which a resting label would drown.
     */
    fun fill(
        scheme: ColorScheme,
        dark: Boolean,
    ): Color =
        generateSequence(if (dark) DARK_STRENGTH else LIGHT_STRENGTH) { it - STRENGTH_STEP }
            .takeWhile { it > LEAST_STRENGTH }
            .map { scheme.litAt(it) }
            .firstOrNull { contrastRatio(scheme.onSurfaceVariant, it) >= RESTING_INK_CONTRAST }
            ?: scheme.litAt(LEAST_STRENGTH)

    private fun ColorScheme.litAt(strength: Float): Color =
        if (strength ==
            1f
        ) {
            primaryContainer
        } else {
            primaryContainer.copy(alpha = strength).compositeOver(surfaceContainer)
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
        val fill = fill(scheme, dark)
        val inks: List<Color> = [scheme.onPrimaryContainer, scheme.onSurface]
        return inks.maxBy { contrastRatio(it, fill) }
    }

    /** All text on [fill] in the current theme. */
    @Composable
    fun onFill(): Color = onFill(MaterialTheme.colorScheme, LocalDarkTheme.current)

    /** The ring around a lit button or field, which keeps its own fill. */
    @Composable
    fun halo(): Color = MaterialTheme.colorScheme.primary.copy(alpha = HALO_ALPHA)
}
