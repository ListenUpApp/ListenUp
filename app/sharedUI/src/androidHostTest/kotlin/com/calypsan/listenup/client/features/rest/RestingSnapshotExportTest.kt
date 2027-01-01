package com.calypsan.listenup.client.features.rest

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import com.calypsan.listenup.client.design.image.decodePhotosWithBitmapFactory
import com.calypsan.listenup.client.design.image.restoreCoil
import com.calypsan.listenup.client.design.motion.LocalReduceMotion
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.features.serversupport.savePicture
import com.calypsan.listenup.client.presentation.player.ChapterName
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.time.Duration.Companion.minutes
import kotlin.time.measureTimedValue

/** Pictures of a resting television, to be looked at. Only with LU_SNAPSHOT_DIR set, so never in CI. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch-dpad")
@RunWith(RobolectricTestRunner::class)
class RestingSnapshotExportTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val dir = System.getenv("LU_SNAPSHOT_DIR")
    private var book by mutableStateOf(saltmarsh())
    private var isPausingSoon = false
    private var second = 0

    @Before
    fun onlyWhenAsked() {
        assumeTrue("Set LU_SNAPSHOT_DIR to export a resting television", !dir.isNullOrBlank())
        decodePhotosWithBitmapFactory()
    }

    @After
    fun restore() {
        restoreCoil()
    }

    private fun saltmarsh() =
        RestingBook(
            id = "saltmarsh",
            title = "The Saltmarsh Ledger",
            author = "Ines Marlowe",
            coverPath = null,
            coverHash = null,
            timeLeft = { 401.minutes },
            isPausingSoon = { isPausingSoon },
            chapter = ChapterName.Untitled(12),
        )

    @Test
    fun wall() {
        book = saltmarsh().copy(coverPath = coverFile(3, "The Saltmarsh Ledger"))
        rest(others = 24)
        for (moment in [4, 60, 600, 1_200, 1_800, 3_600]) picture("wall", moment)
        isPausingSoon = true
        picture("last-minute-begun", second + 30)
        picture("last-minute-over", second + 28)
    }

    @Test
    fun paused() {
        book = saltmarsh().copy(coverPath = coverFile(1, "The Saltmarsh Ledger"))
        rest(others = 24)
        until(300)
        book = book.copy(isPlaying = false)
        picture("paused", 303)
    }

    @Test
    fun ground() {
        book = saltmarsh().copy(coverPath = coverFile(2, "The Saltmarsh Ledger"))
        rest(others = 0)
        for (moment in [4, 600]) picture("few-books", moment)
    }

    @Test
    fun withoutACover() {
        rest(others = 24)
        picture("no-cover", 240)
    }

    @Test
    fun paleWideCoverAndLongTitle() {
        val title = "The Long and Winding History of the Ferries of the Northern Isles, as Told by Those Who Rowed Them"
        book = saltmarsh().copy(title = title, coverPath = coverFile(5, "Ferries", wide = 1600, tall = 900))
        rest(others = 24)
        picture("wide-cover-long-title", 420)
    }

    @Test
    fun longChapterName() {
        val chapter = ChapterName.Titled("The Lamplighter's Daughter: Chapter the Fourth")
        book = saltmarsh().copy(chapter = chapter, coverPath = coverFile(2, "The Saltmarsh Ledger"))
        rest(others = 24)
        picture("long-chapter", 240)
    }

    @Test
    fun rightToLeft() {
        book = saltmarsh().copy(coverPath = coverFile(4, "The Saltmarsh Ledger"))
        rest(others = 24, direction = LayoutDirection.Rtl)
        picture("right-to-left", 300)
    }

    @Test
    fun withoutMotion() {
        book = saltmarsh().copy(coverPath = coverFile(6, "The Saltmarsh Ledger"))
        rest(others = 24, reducesMotion = true)
        for (moment in [30, 63, 90]) picture("without-motion", moment)
    }

    private fun rest(
        others: Int,
        reducesMotion: Boolean = false,
        direction: LayoutDirection = LayoutDirection.Ltr,
    ) {
        val wall =
            List(others) { number ->
                val title = TITLES[number % TITLES.size]
                val path = coverFile(number, title).takeIf { number != 7 }
                RestingCover("b$number", title, path, coverHash = null, author = "Ida Fenwick")
            }
        val painter = CoverPainter(RuntimeEnvironment.getApplication()) { FakeRestingLibrary(wall) }
        val [pictures, took] = measureTimedValue { runBlocking { painter.paint(book, behind = null) } }
        File(dir, "times.txt").appendText("Painted over $others others in $took\n")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotion provides reducesMotion, LocalLayoutDirection provides direction) {
                ListenUpTheme(darkTheme = true, dynamicColor = false) {
                    RestingScreen(book = book, onWake = {}, painter = painter, pictures = pictures)
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
    }

    private fun until(moment: Int) {
        repeat(moment - second) { composeRule.mainClock.advanceTimeBy(1_000) }
        second = moment
    }

    private fun picture(
        name: String,
        moment: Int,
    ) {
        until(moment)
        composeRule.savePicture(File(dir, "$name-${moment}s.png"))
    }

    /** An invented cover: two colours, a shape and its title. */
    private fun coverFile(
        number: Int,
        title: String,
        wide: Int = 1200,
        tall: Int = 1200,
    ): String =
        File
            .createTempFile("cover", ".png")
            .apply {
                deleteOnExit()
                val cover = Bitmap.createBitmap(wide, tall, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(cover)
                val hue = number * 47f % 360
                val isPale = number % 5 == 0
                val top = Color.HSVToColor(floatArrayOf(hue, if (isPale) 0.12f else 0.7f, if (isPale) 0.96f else 0.75f))
                val bottom = Color.HSVToColor(floatArrayOf((hue + 40) % 360, if (isPale) 0.25f else 0.8f, if (isPale) 0.9f else 0.25f))
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                paint.shader = LinearGradient(0f, 0f, wide / 3f, tall.toFloat(), top, bottom, Shader.TileMode.CLAMP)
                canvas.drawRect(0f, 0f, wide.toFloat(), tall.toFloat(), paint)
                paint.shader = null
                paint.color = Color.HSVToColor(floatArrayOf((hue + 180) % 360, 0.55f, 0.9f))
                if (number % 2 == 0) {
                    canvas.drawCircle(wide * 0.62f, tall * 0.4f, tall * 0.24f, paint)
                } else {
                    canvas.drawRect(wide * 0.12f, tall * 0.2f, wide * 0.7f, tall * 0.32f, paint)
                }
                paint.color = if (isPale) Color.DKGRAY else Color.WHITE
                paint.textSize = tall * 0.1f
                title.split(" ").chunked(2).takeLast(3).forEachIndexed { line, words ->
                    canvas.drawText(words.joinToString(" "), wide * 0.08f, tall * (0.68f + line * 0.11f), paint)
                }
                outputStream().use { cover.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }.path

    private companion object {
        val TITLES =
            [
                "Tide Tables",
                "The Long Orbit",
                "Maps of the Interior",
                "A Lantern for Edda",
                "Nine Winters",
                "The Glass Orchard",
                "Salt and Signal",
                "Harbour Lights",
                "The Quiet Engine",
                "Under Fallow Hill",
                "Letters to the Keeper",
                "The Copper Fox",
            ]
    }
}
