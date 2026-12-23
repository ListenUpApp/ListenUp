package com.calypsan.listenup.client.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.view.children
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.provideContent
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.presentation.nowlistening.NowListening
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Set to a folder to keep the pictures these tests draw. */
private val pictureFolder: File? = System.getenv("LISTENUP_WIDGET_PICTURES")?.let(::File)

private val sizes =
    mapOf(
        "2x1" to DpSize(169.dp, 107.dp),
        "4x1" to DpSize(350.dp, 107.dp),
        "2x2" to DpSize(169.dp, 227.dp),
        "4x2" to DpSize(350.dp, 227.dp),
        "4x2-short" to DpSize(373.dp, 210.dp),
        "4x3" to DpSize(350.dp, 346.dp),
        "4x4" to DpSize(350.dp, 465.dp),
        "2x1-narrow" to DpSize(130.dp, 102.dp),
        "4x1-narrow" to DpSize(276.dp, 102.dp),
        "2x2-narrow" to DpSize(130.dp, 220.dp),
        "4x2-narrow" to DpSize(276.dp, 220.dp),
        "smallest" to DpSize(110.dp, 50.dp),
    )

private val wayOfKings = widgetBook("The Way of Kings: Book One of the Archive", "Brandon Sanderson", 40.hours, 0.12f)

private val states: Map<String, WidgetModel?> =
    mapOf(
        "paused" to widgetModel(listening()),
        "playing" to widgetModel(listening(isPlaying = true)),
        "only-book" to widgetModel(listening().copy(upNext = [])),
        "long-title" to widgetModel(listening(book = wayOfKings)),
        "nothing-played" to widgetModel(NowListening.NothingPlayed),
        "signed-out" to widgetModel(NowListening.SignedOut),
        "loading" to null,
    )

/** Draws the real widget at every size and state as a launcher would, and checks that everything fits and can be hit. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "xhdpi")
class WidgetPicturesTest {
    @Test
    fun everySizeAndStateFitsInLightAndDark() {
        drawAll("api35")
    }

    @Test
    @Config(sdk = [30])
    fun everySizeAndStateFitsOnAndroid11() {
        drawAll("api30")
    }

    @Test
    fun theLargestTextFits() {
        drawAll("large-text", fontScale = 2f)
    }

    @Test
    fun wallpaperColoursFit() {
        assumeTrue("colours move nothing, so these are only pictures", pictureFolder != null)
        drawAll("wallpaper") { it?.copy(usesWallpaperColors = true) }
    }

    /** As the Pixel launcher does when a widget is placed: it reported 210dp for a widget it showed 200dp high. */
    @Test
    fun aLauncherThatOverstatesTheHeightCutsNothing(): Unit =
        runBlocking<Unit> {
            val problems = mutableListOf<String>()
            for ([state, model] in states) {
                for ([name, size] in sizes - "smallest") {
                    val shown = size.copy(height = size.height - if (size.height < 170.dp) 5.dp else 10.dp)
                    problems += draw(model, size, shownIn = shown).problems().map { "$state-$name: $it" }
                }
            }
            problems.joinToString("\n") shouldBe ""
        }

    @Test
    fun talkBackReadsTheBookTheButtonAndEachRow(): Unit =
        runBlocking<Unit> {
            val spoken = draw(widgetModel(listening(isPlaying = true)), sizes.getValue("4x3")).spokenLabels()
            spoken shouldContain "The Long Orbit, Mara Ellison, 5h 36m left"
            spoken shouldContain "Pause The Long Orbit"
            spoken shouldContain "Play Dusk"
        }

    @Test
    fun aSignedOutWidgetHoldsNothingOfTheLastBook(): Unit =
        runBlocking<Unit> {
            val view = draw(widgetModel(NowListening.SignedOut), sizes.getValue("4x3"))
            val words = view.descendants().filterIsInstance<TextView>().map { it.text.toString() } + view.spokenLabels()
            words.toList() shouldNotContain orbit.title
            words.toList() shouldContain testStrings.signIn
        }

    @Test
    fun aBookWithoutAnAuthorOrChaptersIsStillOneSentenceAndDrawsNoGaps(): Unit =
        runBlocking<Unit> {
            val book = widgetBook("Dusk", "", 33.minutes)
            val view = draw(widgetModel(listening(book = book, chapter = null)), sizes.getValue("4x2"))
            view.spokenLabels() shouldContain "Dusk, 33 min left"
            view
                .descendants()
                .filterIsInstance<TextView>()
                .map { it.text.toString() }
                .filter { it.isNotBlank() }
                .toList() shouldBe
                listOf("Dusk", "33 min left")
        }

    private fun drawAll(
        folder: String,
        fontScale: Float = 1f,
        adjust: (WidgetModel?) -> WidgetModel? = { it },
    ) = runBlocking<Unit> {
        val problems = mutableListOf<String>()
        // Dark moves nothing, so it is drawn only for the pictures: the whole module's tests share one small heap.
        for (isDark in if (pictureFolder == null) [false] else [false, true]) {
            for ([state, model] in states) {
                for ([name, size] in sizes) {
                    val view = draw(adjust(model), size, isDark, fontScale)
                    val label = "$folder/$state-$name-${if (isDark) "dark" else "light"}"
                    problems += view.problems().map { "$label: $it" }
                    save(view, label)
                }
            }
        }
        problems.joinToString("\n") shouldBe ""
    }

    private suspend fun draw(
        model: WidgetModel?,
        size: DpSize,
        isDark: Boolean = false,
        fontScale: Float = 1f,
        shownIn: DpSize = size,
    ): View {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val configuration =
            Configuration(base.resources.configuration).apply {
                this.fontScale = fontScale
                val night = if (isDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
            }
        val context = base.createConfigurationContext(configuration)
        val drawn = StillWidget(model).compose(context, size = size)
        val density = context.resources.displayMetrics.density
        val width = (shownIn.width.value * density).toInt()
        val height = (shownIn.height.value * density).toInt()
        val frame = FrameLayout(context)
        frame.addView(drawn.apply(context, frame), FrameLayout.LayoutParams(width, height))
        frame.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        frame.layout(0, 0, width, height)
        return frame
    }

    private fun save(
        view: View,
        name: String,
    ) {
        val file = File(pictureFolder ?: return, "$name.png")
        file.parentFile?.mkdirs()
        val picture = createBitmap(view.width, view.height)
        val canvas = Canvas(picture)
        // Android 12 and later round the widget on the screen, which a drawing to a bitmap skips.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val corner = 28 * view.resources.displayMetrics.density
            val outline = Path()
            outline.addRoundRect(0f, 0f, view.width.toFloat(), view.height.toFloat(), corner, corner, Path.Direction.CW)
            canvas.clipPath(outline)
        }
        view.draw(canvas)
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

private class StillWidget(
    private val model: WidgetModel?,
) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(
        context: Context,
        id: GlanceId,
    ) = provideContent { WidgetContent(model, AppWidgetActions(context)) }
}

private fun View.descendants(): Sequence<View> =
    sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) children.forEach { yieldAll(it.descendants()) }
    }.filter { it.visibility == View.VISIBLE }

private fun View.spokenLabels(): List<String> = descendants().mapNotNull { it.contentDescription?.toString() }.toList()

/** What a person would notice: text cut through, anything sticking out of its parent, a target too small to hit. */
private fun View.problems(): List<String> {
    val density = resources.displayMetrics.density
    return descendants()
        .flatMap { view ->
            val parent = view.parent as? ViewGroup
            sequence {
                if (parent != null && (view.right > parent.width || view.bottom > parent.height)) {
                    yield("${view.describe()} is ${view.right}x${view.bottom} in ${parent.width}x${parent.height}")
                }
                if (view is TextView && view.text.isNotBlank() && view.layout != null && view.layout.height > view.height) {
                    yield("\"${view.text}\" is cut: ${view.layout.height} in ${view.height}")
                }
                if (view.hasOnClickListeners() && minOf(view.width, view.height) < (48 * density).toInt()) {
                    yield("${view.describe()} is too small to hit: ${view.width}x${view.height}")
                }
            }
        }.toList()
}

private fun View.describe(): String = (this as? TextView)?.text?.toString() ?: contentDescription?.toString() ?: javaClass.simpleName
