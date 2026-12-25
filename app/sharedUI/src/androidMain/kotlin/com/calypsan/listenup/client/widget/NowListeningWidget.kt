package com.calypsan.listenup.client.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.action.Action
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.PreviewSizeMode
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import com.calypsan.listenup.client.MainActivity
import com.calypsan.listenup.client.di.openProfileGraph
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import com.calypsan.listenup.client.presentation.nowlistening.NowListeningBook
import com.calypsan.listenup.client.presentation.player.ChapterName
import com.calypsan.listenup.client.shortcuts.ShortcutActions
import com.calypsan.listenup.client.shortcuts.playBookIntent
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.profiles_outside_widget
import listenup.composeapp.generated.resources.profiles_outside_widget_short
import org.jetbrains.compose.resources.getString
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeoutOrNull

/** How long a new widget may take to know its content before it draws the loading shapes instead. */
private val CONTENT_WITHIN = 3.seconds

/**
 * The frames the picker may show the preview in. The system draws the largest that fits, so each shape needs one small
 * enough for a phone with short rows: a Pixel 7's 4×2 is 200dp high, and a 227dp preview fell back to the 2×1.
 */
internal val previewSizes: Set<DpSize> =
    setOf(
        DpSize(350.dp, 227.dp),
        DpSize(350.dp, 196.dp),
        DpSize(276.dp, 196.dp),
        DpSize(169.dp, 196.dp),
        DpSize(276.dp, 100.dp),
        DpSize(130.dp, 100.dp),
    )

/** Whose book the widget draws. */
internal sealed interface WidgetSource {
    /** The app has only just started, and has yet to say. */
    data object Starting : WidgetSource

    /** Nobody's profile is open on a phone people share. */
    data object Nobody : WidgetSource

    /** The person whose profile is open. */
    data class Listener(
        val feed: WidgetFeed,
    ) : WidgetSource
}

internal val widgetSource = MutableStateFlow<WidgetSource>(WidgetSource.Starting)

/** Takes the last listener's book off every placed widget, which then says to choose a profile. */
internal suspend fun clearWidgets(context: Context) {
    widgetSource.value = WidgetSource.Nobody
    NowListeningWidget().updateAll(context)
}

/**
 * The "Now listening" home-screen widget. Draws [WidgetFeed.model], which [WidgetFeed] keeps current.
 *
 * Glance keeps a drawing's composition alive for a while, longer than a change of profile takes, so it follows
 * [widgetSource] and never one person's feed.
 */
internal class NowListeningWidget : GlanceAppWidget() {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val openModel: Flow<WidgetModel?> = widgetSource.flatMapLatest { it.model }

    override val sizeMode: SizeMode = SizeMode.Exact

    override val previewSizeMode: PreviewSizeMode =
        SizeMode.Responsive(previewSizes)

    override suspend fun provideGlance(
        context: Context,
        id: GlanceId,
    ) {
        val chooseProfile = getString(Res.string.profiles_outside_widget)
        val chooseProfileShort = getString(Res.string.profiles_outside_widget_short)
        val source = withTimeoutOrNull(CONTENT_WITHIN) { widgetSource.first { it != WidgetSource.Starting } }
        val feed = (source as? WidgetSource.Listener)?.feed
        val usesWallpaper =
            feed != null && withTimeoutOrNull(CONTENT_WITHIN) { feed.usesWallpaperColors.first() } == true
        if (feed != null) withTimeoutOrNull(CONTENT_WITHIN) { val _ = feed.model.filterNotNull().first() }
        val actions = AppWidgetActions(context)
        provideContent {
            // Glance keeps one composition for a while after each drawing, and a later one must show here too.
            val now by widgetSource.collectAsState()
            val model by openModel
                .collectAsState((widgetSource.value as? WidgetSource.Listener)?.run { this.feed.model.value })
            if (now == WidgetSource.Nobody) {
                ChooseProfileContent(chooseProfile, chooseProfileShort, actions)
            } else {
                WidgetContent(model, actions, loadingUsesWallpaper = usesWallpaper)
            }
        }
    }

    /** The picker's preview: an example, never the listener's own book. */
    override suspend fun providePreview(
        context: Context,
        widgetCategory: Int,
    ) {
        val model = sampleWidgetModel(loadWidgetStrings())
        provideContent { WidgetContent(model, actions = null) }
    }
}

private val WidgetSource.model: Flow<WidgetModel?>
    get() = if (this is WidgetSource.Listener) feed.model else flowOf(null)

/** The system's end of [NowListeningWidget]. */
class NowListeningWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NowListeningWidget()

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        openProfileGraph()?.run { get<AndroidWidgetHost>().onWidgetsChanged() }
        super.onUpdate(context, appWidgetManager, appWidgetIds)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        openProfileGraph()?.run { get<AndroidWidgetHost>().onWidgetsChanged() }
    }
}

/** The taps, as intents to [MainActivity] and [WidgetCommandReceiver]. */
internal class AppWidgetActions(
    private val context: Context,
) : WidgetActions {
    override fun openApp(): Action = open { }

    override fun openPlayer(bookId: String): Action =
        open {
            action = ShortcutActions.OPEN_PLAYER
            putExtra(ShortcutActions.EXTRA_BOOK_ID, bookId)
        }

    override fun openLibrary(): Action = open { action = ShortcutActions.OPEN_LIBRARY }

    override fun playAndOpen(bookId: String): Action = actionStartActivity(playBookIntent(context, bookId))

    override fun play(bookId: String): Action = actionSendBroadcast(WidgetCommand.Play(bookId).toIntent(context))

    override fun pause(): Action = actionSendBroadcast(WidgetCommand.Pause.toIntent(context))

    private fun open(configure: Intent.() -> Unit): Action =
        actionStartActivity(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .apply(configure),
        )
}

/** An invented book, for the picker. */
internal fun sampleWidgetModel(strings: WidgetStrings): WidgetModel =
    WidgetModel(
        content =
            NowListening.Listening(
                book =
                    NowListeningBook(
                        bookId = "sample",
                        title = strings.sampleTitle,
                        authorNames = strings.sampleAuthor,
                        coverPath = null,
                        coverHash = null,
                        progress = 0.42f,
                        timeLeftMs = (5.hours + 36.minutes).inWholeMilliseconds,
                    ),
                chapter = ChapterName.Titled(strings.sampleChapter),
                isPlaying = false,
                upNext = [],
            ),
        covers = emptyMap(),
        strings = strings,
        usesWallpaperColors = true,
    )

/**
 * Gives the picker its live preview (Android 15 and later; before that it shows the provider's picture). Once is
 * enough: the system keeps it and limits how often it may be set.
 */
@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
internal suspend fun offerWidgetPreview(context: Context) {
    val provider = ComponentName(context, NowListeningWidgetReceiver::class.java)
    val info = AppWidgetManager.getInstance(context)?.installedProviders?.firstOrNull { it.provider == provider }
    if (info == null || info.hasPreview()) return
    val _ = GlanceAppWidgetManager(context).setWidgetPreviews(NowListeningWidgetReceiver::class)
}

@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
private fun AppWidgetProviderInfo.hasPreview(): Boolean =
    generatedPreviewCategories and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0
