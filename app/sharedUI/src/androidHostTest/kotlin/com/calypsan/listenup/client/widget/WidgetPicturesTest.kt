package com.calypsan.listenup.client.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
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
import kotlin.time.Duration.Companion.seconds

/** Set to a folder to keep the pictures these tests draw. */
private val pictureFolder: File? = System.getenv("LISTENUP_WIDGET_PICTURES")?.let(::File)

private const val CHOOSE_PROFILE = "Open ListenUp to choose a profile"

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

private val smallHours = widgetBook("Small Hours", "Theo Brandt", 40.seconds, 0.99f)

private val states: Map<String, WidgetModel?> =
    mapOf(
        "paused" to widgetModel(listening()),
        "playing" to widgetModel(listening(isPlaying = true)),
        "only-book" to widgetModel(listening().copy(upNext = [])),
        "long-title" to widgetModel(listening(book = wayOfKings)),
        "nearly-finished" to widgetModel(listening(book = smallHours, chapter = null)),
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
            val pictures =
                buildMap {
                    for ([state, model] in states) {
                        for ([name, size] in sizes - "smallest") {
                            val lost = if (size.height < 170.dp) 5.dp else 10.dp
                            put("$state-$name", WidgetPicture(model, size, shownIn = size.copy(height = size.height - lost)))
                        }
                    }
                }
            val problems = mutableListOf<String>()
            drawWidgets(pictures) { name, view -> problems += view.problems().map { "$name: $it" } }
            problems.joinToString("\n") shouldBe ""
        }

    @Test
    fun talkBackReadsTheBookTheButtonAndEachRow(): Unit =
        runBlocking<Unit> {
            val spoken = drawWidget(widgetModel(listening(isPlaying = true)), sizes.getValue("4x3")).spokenLabels()
            spoken shouldContain "The Long Orbit, Mara Ellison, 5h 36m left"
            spoken shouldContain "Pause The Long Orbit"
            spoken shouldContain "Play Dusk"
        }

    @Test
    fun aSignedOutWidgetHoldsNothingOfTheLastBook(): Unit =
        runBlocking<Unit> {
            val view = drawWidget(widgetModel(NowListening.SignedOut), sizes.getValue("4x3"))
            val words = view.descendants().filterIsInstance<TextView>().map { it.text.toString() } + view.spokenLabels()
            words.toList() shouldNotContain orbit.title
            words.toList() shouldContain testStrings.signIn
        }

    @Test
    fun withNobodysProfileOpenItSaysOnlyToChooseOne(): Unit =
        runBlocking<Unit> {
            val view = drawWidget(WidgetPicture(null, sizes.getValue("4x3"), chooseProfile = CHOOSE_PROFILE))
            val words = view.descendants().filterIsInstance<TextView>().map { it.text.toString() }
            words.filter { it.isNotBlank() }.toList() shouldBe [CHOOSE_PROFILE]
            view.spokenLabels() shouldContain CHOOSE_PROFILE
        }

    @Test
    fun aBookWithoutAnAuthorOrChaptersIsStillOneSentenceAndDrawsNoGaps(): Unit =
        runBlocking<Unit> {
            val book = widgetBook("Dusk", "", 33.minutes)
            val view = drawWidget(widgetModel(listening(book = book, chapter = null)), sizes.getValue("4x2"))
            view.spokenLabels() shouldContain "Dusk, 33 min left"
            view
                .descendants()
                .filterIsInstance<TextView>()
                .map { it.text.toString() }
                .filter { it.isNotBlank() }
                .toList() shouldBe
                listOf("Dusk", "33 min left")
        }

    @Test
    fun aBookNearlyFinishedSaysSoInPlaceOfATime(): Unit =
        runBlocking<Unit> {
            val view = drawWidget(states.getValue("nearly-finished"), sizes.getValue("4x2"))
            view.spokenLabels() shouldContain "Small Hours, Theo Brandt, Almost done"
        }

    /** Before anything is known the listener's choice of colours is, and it must not flash the other set. */
    @Test
    fun loadingIsDrawnInTheListenersOwnChoiceOfColours(): Unit =
        runBlocking<Unit> {
            val size = sizes.getValue("4x2")
            val brand = drawWidget(null, size).surfaceColor()
            brand shouldBe drawWidget(widgetModel(listening()), size).surfaceColor()
            val wallpaper = widgetModel(listening(), usesWallpaperColors = true)
            drawWidget(null, size, loadingUsesWallpaper = true).surfaceColor() shouldBe drawWidget(wallpaper, size).surfaceColor()
        }

    private fun chooseProfilePictures(
        folder: String,
        isDark: Boolean,
        fontScale: Float,
    ): Map<String, WidgetPicture> =
        sizes.entries.associate { [name, size] ->
            "$folder/choose-profile-$name-${if (isDark) "dark" else "light"}" to
                WidgetPicture(null, size, isDark, fontScale, chooseProfile = CHOOSE_PROFILE)
        }

    private fun drawAll(
        folder: String,
        fontScale: Float = 1f,
        adjust: (WidgetModel?) -> WidgetModel? = { it },
    ) = runBlocking<Unit> {
        val pictures =
            buildMap {
                // Dark moves nothing, so it is drawn only for the pictures.
                for (isDark in if (pictureFolder == null) [false] else [false, true]) {
                    putAll(chooseProfilePictures(folder, isDark, fontScale))
                    for ([state, model] in states) {
                        for ([name, size] in sizes) {
                            put(
                                "$folder/$state-$name-${if (isDark) "dark" else "light"}",
                                WidgetPicture(adjust(model), size, isDark, fontScale, loadingUsesWallpaper = folder == "wallpaper"),
                            )
                        }
                    }
                }
            }
        val problems = mutableListOf<String>()
        drawWidgets(pictures) { name, view ->
            problems += view.problems().map { "$name: $it" }
            save(view, name)
        }
        problems.joinToString("\n") shouldBe ""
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

/** The colour near the widget's top edge, where nothing is ever drawn over its surface. */
private fun View.surfaceColor(): Int {
    val picture = createBitmap(width, height)
    draw(Canvas(picture))
    return picture[width / 2, 8]
}

private fun View.describe(): String = (this as? TextView)?.text?.toString() ?: contentDescription?.toString() ?: javaClass.simpleName
