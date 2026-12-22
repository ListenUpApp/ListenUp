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
    private const val DARK_FILL_ALPHA = 0.55f
    private const val HALO_ALPHA = 0.26f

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

    /** Quiet text on [fill]. */
    @Composable
    fun onFill(): Color = MaterialTheme.colorScheme.onPrimaryContainer

    /** The ring around a lit button or field, which keeps its own fill. */
    @Composable
    fun halo(): Color = MaterialTheme.colorScheme.primary.copy(alpha = HALO_ALPHA)
}
