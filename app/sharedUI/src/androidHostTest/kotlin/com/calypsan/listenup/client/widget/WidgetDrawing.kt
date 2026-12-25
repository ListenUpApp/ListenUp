package com.calypsan.listenup.client.widget

import android.content.Context
import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.ui.unit.DpSize
import androidx.core.view.children
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** The real widget in one size and setting, as Glance hands it to the launcher. */
internal data class WidgetPicture(
    val model: WidgetModel?,
    val size: DpSize,
    val isDark: Boolean = false,
    val fontScale: Float = 1f,
    /** The space the launcher really gives a widget it promised [size]. */
    val shownIn: DpSize = size,
    val loadingUsesWallpaper: Boolean = false,
    /** What the widget says while nobody's profile is open; it then has no [model]. */
    val chooseProfile: String? = null,
) {
    private val context: Context by lazy {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val configuration =
            Configuration(base.resources.configuration).apply {
                this.fontScale = this@WidgetPicture.fontScale
                val night = if (isDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
            }
        base.createConfigurationContext(configuration)
    }

    suspend fun compose(): RemoteViews = StillWidget(this).compose(context, size = size)

    fun show(composed: RemoteViews): View {
        val density = context.resources.displayMetrics.density
        val width = (shownIn.width.value * density).toInt()
        val height = (shownIn.height.value * density).toInt()
        val frame = FrameLayout(context)
        frame.addView(composed.apply(context, frame), FrameLayout.LayoutParams(width, height))
        frame.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        frame.layout(0, 0, width, height)
        return frame
    }
}

internal suspend fun drawWidget(picture: WidgetPicture): View = picture.show(picture.compose())

internal suspend fun drawWidget(
    model: WidgetModel?,
    size: DpSize,
    loadingUsesWallpaper: Boolean = false,
): View = drawWidget(WidgetPicture(model, size, loadingUsesWallpaper = loadingUsesWallpaper))

/**
 * Draws each of [pictures] and hands it to [onDrawn], a few at a time: Glance spends most of a drawing waiting, so
 * composing side by side costs a fraction of the time, and small batches keep to this lane's small heap. All on the caller's
 * thread: Glance's compositions trip over each other on several.
 */
internal suspend fun drawWidgets(
    pictures: Map<String, WidgetPicture>,
    onDrawn: (name: String, View) -> Unit,
) {
    for (batch in pictures.entries.chunked(12)) {
        val composed =
            coroutineScope {
                batch.map { [_, picture] -> async { picture.compose() } }.awaitAll()
            }
        batch.forEachIndexed { index, [name, picture] -> onDrawn(name, picture.show(composed[index])) }
    }
}

private class StillWidget(
    private val picture: WidgetPicture,
) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(
        context: Context,
        id: GlanceId,
    ) = provideContent {
        val words = picture.chooseProfile
        if (words == null) {
            WidgetContent(picture.model, AppWidgetActions(context), picture.loadingUsesWallpaper)
        } else {
            ChooseProfileContent(words, "Choose a profile", AppWidgetActions(context))
        }
    }
}

internal fun View.descendants(): Sequence<View> =
    sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) children.forEach { yieldAll(it.descendants()) }
    }.filter { it.visibility == View.VISIBLE }

internal fun View.spokenLabels(): List<String> = descendants().mapNotNull { it.contentDescription?.toString() }.toList()
