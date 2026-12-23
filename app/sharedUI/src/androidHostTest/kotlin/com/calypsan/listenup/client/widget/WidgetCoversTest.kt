package com.calypsan.listenup.client.widget

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetCoversTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val asked = mutableListOf<BookId>()
    private val covers by lazy {
        WidgetCovers(
            locator = { File(folder.root, it) },
            fetcher = { id ->
                asked += id
                AppResult.Success(true)
            },
            dispatcher = Dispatchers.Unconfined,
        )
    }

    @Test
    fun aLargeCoverIsKeptSmallAndSquare() =
        runTest {
            save(orbit.bookId, createBitmap(3000, 2000))
            val cover = covers.load([orbit]).getValue(orbit.bookId)
            [cover.width, cover.height] shouldBe [WIDGET_COVER_PX, WIDGET_COVER_PX]
        }

    @Test
    fun aMissingOrBrokenCoverIsLeftToTheGeneratedOne() =
        runTest {
            File(folder.root, orbit.bookId).writeText("not a picture")
            covers.load([orbit] + upNextBooks).shouldBeEmpty()
        }

    @Test
    fun aCoverIsReadOnceUntilItChanges() =
        runTest {
            save(orbit.bookId, createBitmap(400, 400))
            val first = covers.load([orbit]).getValue(orbit.bookId)
            covers.load([orbit]).getValue(orbit.bookId) shouldBeSameInstanceAs first
            covers.load([orbit.copy(coverHash = "new")]).getValue(orbit.bookId) shouldNotBeSameInstanceAs first
        }

    @Test
    fun aMissingCoverIsAskedForOnceAndOnlyWhenTheServerHasOne() =
        runTest {
            val withCover = orbit.copy(coverHash = "hash")
            covers.fetchMissing([withCover] + upNextBooks) shouldBe true
            covers.fetchMissing([withCover]) shouldBe false
            asked shouldBe [BookId(orbit.bookId)]
        }

    @Test
    fun roundedCornersAreInThePicture() {
        val red = createBitmap(100, 100).apply { eraseColor(Color.RED) }
        val rounded = squareCover(red, sidePx = 50, radiusPx = 12f)
        rounded[0, 0] shouldBe Color.TRANSPARENT
        rounded[25, 25] shouldBe Color.RED
    }

    private fun save(
        name: String,
        picture: Bitmap,
    ) = File(folder.root, name).outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
