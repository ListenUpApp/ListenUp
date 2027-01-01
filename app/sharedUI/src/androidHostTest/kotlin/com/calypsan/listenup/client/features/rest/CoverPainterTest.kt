package com.calypsan.listenup.client.features.rest

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.imageDecoderEnabled
import coil3.intercept.Interceptor
import coil3.size.Dimension
import com.calypsan.listenup.client.design.image.restoreCoil
import com.calypsan.listenup.client.features.nowplaying.NO_COVER
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.floats.shouldBeBetween
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.minutes

private const val STRIPES = 50

/** What a resting screen's pictures are made of, and at what cost. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch-dpad")
class CoverPainterTest {
    private val asked = mutableListOf<Pair<Any, Dimension>>()
    private val atOnce = AtomicInteger()
    private var mostAtOnce = 0

    @OptIn(DelicateCoilApi::class)
    @Before
    fun watchCoil() {
        val watch =
            Interceptor { chain ->
                synchronized(asked) {
                    asked += chain.request.data to chain.size.width
                    mostAtOnce = maxOf(mostAtOnce, atOnce.incrementAndGet())
                }
                chain.proceed().also { atOnce.decrementAndGet() }
            }
        SingletonImageLoader.setUnsafe(
            ImageLoader
                .Builder(RuntimeEnvironment.getApplication())
                // Robolectric's native graphics can't run ImageDecoder over a file.
                .imageDecoderEnabled(false)
                .components { add(watch) }
                .build(),
        )
    }

    @After
    fun restore() {
        restoreCoil()
    }

    private fun coverFile(
        colour: Int,
        wide: Int = 1200,
        tall: Int = 1200,
        bars: Int = 0,
    ): String =
        File
            .createTempFile("cover", ".png")
            .apply {
                deleteOnExit()
                val cover = Bitmap.createBitmap(wide, tall, Bitmap.Config.ARGB_8888)
                for (y in 0 until tall) {
                    // Never even across, as no picture is, and too narrow at the sides to pass for bars.
                    val row =
                        IntArray(wide) { column ->
                            if (y < bars || y >= tall - bars) {
                                Color.BLACK
                            } else if (column * STRIPES / wide % 2 == 0) {
                                colour
                            } else {
                                Color.GRAY
                            }
                        }
                    cover.setPixels(row, 0, wide, 0, y, wide, 1)
                }
                outputStream().use { cover.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }.path

    private fun book(coverPath: String?) =
        RestingBook(
            id = "saltmarsh",
            title = "Low Water and Other Stories",
            author = "Ines Marlowe",
            coverPath = coverPath,
            coverHash = null,
            timeLeft = { 99.minutes },
        )

    private fun other(
        number: Int,
        coverPath: String?,
    ) = RestingCover("b$number", "Tide Table $number", coverPath, coverHash = null, author = "Ida Fenwick")

    private fun painter(library: RestingLibrary = FakeRestingLibrary()) = CoverPainter(RuntimeEnvironment.getApplication()) { library }

    private suspend fun CoverPainter.pictures(
        book: RestingBook,
        behind: Backdrop?,
    ) = paint(book, behind).shouldNotBeNull()

    private fun painter(wall: List<RestingCover>) = painter(FakeRestingLibrary(wall))

    @Test
    fun `the wall is one picture, its covers asked for once each, one by one, no larger than they are shown`() =
        runTest {
            val red = coverFile(Color.RED)
            val twelve = List(12) { other(it, red.takeIf { _ -> it != 5 }) }
            val pictures = painter(twelve + twelve.drop(3) + twelve.take(3)).pictures(book(coverFile(Color.BLUE)), behind = null)

            val wall = pictures.behind.shouldBeInstanceOf<Backdrop.Wall>()
            wall.picture.width shouldBe 1640
            wall.picture.height shouldBe 1093
            wall.bookIds shouldHaveSize 12
            // One in front, and eleven behind: the twelfth has none and is drawn.
            asked shouldHaveSize 12
            asked.drop(1).map { it.second }.toSet() shouldBe setOf(Dimension.Pixels(253))
            mostAtOnce shouldBe 1

            val dots = wall.picture.asAndroidBitmap()
            // Dark between the covers, and dimly red on one.
            dots.getPixel(263, 100) shouldBe Color.BLACK
            Color.red(dots.getPixel(3, 100)).shouldBeInRange(20..110)
            // The second row goes on at the left where it ends at the right.
            Color.red(dots.getPixel(1, 400)).shouldBeInRange(20..110)
            Color.red(dots.getPixel(1638, 400)).shouldBeInRange(20..110)
        }

    @Test
    fun `a cover that isn't on the device is fetched through the library, and one that can't be had is drawn`() =
        runTest {
            val file = coverFile(Color.RED)
            val library = FakeRestingLibrary { bookId -> file.takeIf { bookId == "saltmarsh" } }
            val away = book(coverPath = null).copy(coverHash = "h1")
            painter(library).pictures(away, behind = null).bookId shouldBe "saltmarsh"
            asked.single().first shouldBe file
            painter(library).pictures(away.copy(id = "orbit"), behind = null).bookId shouldBe "orbit"
            asked shouldHaveSize 1
            library.fetched shouldBe ["saltmarsh", "orbit"]
        }

    @Test
    fun `without enough others the ground is made of the cover's colours`() =
        runTest {
            val pictures = painter().pictures(book(coverFile(Color.BLUE)), behind = null)
            pictures.behind.shouldBeInstanceOf<Backdrop.Ground>()
            val middle =
                pictures.behind.picture
                    .asAndroidBitmap()
                    .getPixel(480, 270)
            (Color.blue(middle) > Color.red(middle)) shouldBe true
        }

    @Test
    fun `where there is no memory for a wall the ground takes its place`() =
        runTest {
            val library =
                object : RestingLibrary {
                    override suspend fun drawWall(playingBookId: String) = throw OutOfMemoryError("invented")

                    override suspend fun fetchCover(bookId: String): String? = null
                }
            painter(library).pictures(book(null), behind = null).behind.shouldBeInstanceOf<Backdrop.Ground>()
        }

    @Test
    fun `where there is no memory at all there are no pictures, and the app goes on`() =
        runTest {
            val library =
                object : RestingLibrary {
                    override suspend fun drawWall(playingBookId: String): List<RestingCover> = []

                    override suspend fun fetchCover(bookId: String) = throw OutOfMemoryError("invented")
                }
            painter(library).paint(book(null).copy(coverHash = "h1"), behind = null) shouldBe null
        }

    @Test
    fun `the wall stays for the next book, unless that one is on it`() =
        runTest {
            val wall = List(24) { other(it, coverPath = null) }
            val first = painter(wall).pictures(book(null), behind = null)
            painter(wall).pictures(book(null).copy(id = "orbit"), first.behind).behind shouldBeSameInstanceAs first.behind
            val without = List(24) { other(it + 1, coverPath = null) }
            val next = painter(without).pictures(book(null).copy(id = "b0"), first.behind)
            ("b0" in next.behind.shouldBeInstanceOf<Backdrop.Wall>().bookIds) shouldBe false
            asked.shouldBeEmpty()
        }

    @Test
    fun `a square cover, a wide one in bars, a small one and none each have their size`() =
        runTest {
            suspend fun sizeOf(path: String?) =
                painter().pictures(book(path), behind = null).cover.let { it.width.value to it.height.value }
            sizeOf(coverFile(Color.RED)) shouldBe (230f to 230f)
            val [wide, tall] = sizeOf(coverFile(Color.RED, bars = 260))
            wide shouldBe 310f
            tall.shouldBeBetween(174f, 178f, 0f)
            sizeOf(coverFile(Color.RED, wide = 800, tall = 1200)) shouldBe (153.5f to 230f)
            sizeOf(coverFile(Color.RED, wide = 100, tall = 100)) shouldBe (90f to 90f)
            sizeOf(null) shouldBe (230f to 230f)
            sizeOf(NO_COVER) shouldBe (230f to 230f)
        }
}
