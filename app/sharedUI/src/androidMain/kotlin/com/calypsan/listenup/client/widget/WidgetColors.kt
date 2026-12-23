package com.calypsan.listenup.client.widget

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.ImageProvider
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.unit.ColorProvider
import com.calypsan.listenup.client.composeapp.R
import com.calypsan.listenup.client.design.theme.DarkColorScheme
import com.calypsan.listenup.client.design.theme.LightColorScheme
import androidx.compose.material3.ColorScheme

/**
 * The widget's colour roles. Each holds its light and dark value, and the launcher picks by the phone's setting, so a
 * change of theme (and of wallpaper) shows without ListenUp drawing again. On Android 11 the pick is made when drawn.
 */
internal data class WidgetColors(
    /** The widget's surface, in the system's own widget corner. */
    val surface: GlanceModifier,
    val primary: ColorProvider,
    val onPrimary: ColorProvider,
    val secondaryContainer: ColorProvider,
    val onSecondaryContainer: ColorProvider,
    val onSurface: ColorProvider,
    val onSurfaceVariant: ColorProvider,
    val row: ColorProvider,
)

/** Wallpaper colours when the app's setting asks for them and the phone (Android 12 and later) has them, else ListenUp's own. */
@Composable
internal fun widgetColors(usesWallpaperColors: Boolean): WidgetColors =
    if (usesWallpaperColors && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        with(GlanceTheme.colors) {
            WidgetColors(
                surface = GlanceModifier.background(R.color.widget_wallpaper_surface).systemCorner(),
                primary = primary,
                onPrimary = onPrimary,
                secondaryContainer = secondaryContainer,
                onSecondaryContainer = onSecondaryContainer,
                onSurface = onSurface,
                onSurfaceVariant = onSurfaceVariant,
                row = surfaceVariant,
            )
        }
    } else {
        BrandColors
    }

private val BrandColors: WidgetColors by lazy {
    val surface = brand { surfaceContainer }
    WidgetColors(
        surface =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                GlanceModifier.background(surface).systemCorner()
            } else {
                GlanceModifier.background(
                    imageProvider = ImageProvider(R.drawable.widget_shape_surface),
                    colorFilter = ColorFilter.tint(surface),
                )
            },
        primary = brand { primary },
        onPrimary = brand { onPrimary },
        secondaryContainer = brand { secondaryContainer },
        onSecondaryContainer = brand { onSecondaryContainer },
        onSurface = brand { onSurface },
        onSurfaceVariant = brand { onSurfaceVariant },
        row = brand { surfaceContainerHighest },
    )
}

private fun brand(role: ColorScheme.() -> Color): ColorProvider =
    ColorProvider(day = LightColorScheme.role(), night = DarkColorScheme.role())

private fun GlanceModifier.systemCorner(): GlanceModifier =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        cornerRadius(android.R.dimen.system_app_widget_background_radius)
    } else {
        cornerRadius(16.dp)
    }
