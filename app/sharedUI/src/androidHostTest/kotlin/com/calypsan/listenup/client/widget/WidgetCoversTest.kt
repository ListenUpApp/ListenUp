package com.calypsan.listenup.client.widget

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

@OptIn(ExperimentalCoroutinesApi::class) // runCurrent
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetCoversTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val asked = mutableListOf<BookId>()
    private var answer: suspend () -> AppResult<Boolean> = { AppResult.Success(true) }
    private val clock = TestTimeSource()
    private val covers by lazy {
        WidgetCovers(
            locator = { File(folder.root, it) },
            fetcher = { id ->
                asked += id
                answer()
            },
            dispatcher = Dispatchers.Unconfined,
            clock = clock,
        )
    }
    private val withCover = orbit.copy(coverHash = "hash")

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
    fun aCoverIsReadOnceUntilItsFileChanges() =
        runTest {
            save(orbit.bookId, createBitmap(400, 400))
            val first = covers.load([orbit]).getValue(orbit.bookId)
            covers.load([orbit]).getValue(orbit.bookId) shouldBeSameInstanceAs first
            save(orbit.bookId, createBitmap(500, 500).apply { eraseColor(Color.RED) })
            val second = covers.load([orbit]).getValue(orbit.bookId)
            second[180, 180] shouldBe Color.RED
        }

    /** Sync stores the new hash first and deletes the old picture just after, so the first look finds the old one. */
    @Test
    fun aCoverReplacedOnTheServerIsFetchedOnceSyncHasDroppedTheOldOne() =
        runTest {
            save(orbit.bookId, createBitmap(400, 400))
            val _ = covers.load([withCover])
            val replaced = withCover.copy(coverHash = "new")
            val _ = covers.load([replaced])
            val fetching = async { covers.fetchMissing([replaced]) }
            runCurrent()
            File(folder.root, orbit.bookId).delete()
            answer = {
                save(orbit.bookId, createBitmap(400, 400).apply { eraseColor(Color.RED) })
                AppResult.Success(true)
            }
            fetching.await() shouldBe true
            covers.load([replaced]).getValue(orbit.bookId)[180, 180] shouldBe Color.RED
        }

    /** The listener's own new cover stays on the device until it is uploaded. */
    @Test
    fun aPictureSyncKeepsUnderANewHashIsKeptAndNotFetched() =
        runTest {
            save(orbit.bookId, createBitmap(400, 400))
            val first = covers.load([withCover]).getValue(orbit.bookId)
            val replaced = withCover.copy(coverHash = "new")
            val _ = covers.load([replaced])
            covers.fetchMissing([replaced]) shouldBe false
            covers.load([replaced]).getValue(orbit.bookId) shouldBeSameInstanceAs first
            asked.shouldBeEmpty()
        }

    @Test
    fun aMissingCoverIsAskedForOnlyWhenTheServerHasOne() =
        runTest {
            covers.fetchMissing([withCover] + upNextBooks) shouldBe true
            asked shouldBe [BookId(orbit.bookId)]
        }

    /** Pressing Play while a cover downloads calls the download off. */
    @Test
    fun aCoverWhoseDownloadWasCalledOffIsAskedForAgainAtOnce() =
        runTest {
            answer = { awaitCancellation() }
            val fetching = launch { val _ = covers.fetchMissing([withCover]) }
            runCurrent()
            fetching.cancelAndJoin()
            answer = { AppResult.Success(true) }
            covers.fetchMissing([withCover]) shouldBe true
            asked.size shouldBe 2
        }

    @Test
    fun aCoverThatFailedIsAskedForAgainOnlyAfterAWhile() =
        runTest {
            answer = { AppResult.Failure(TransportError.NetworkUnavailable()) }
            covers.fetchMissing([withCover]) shouldBe false
            clock += 1.minutes
            covers.fetchMissing([withCover]) shouldBe false
            asked.size shouldBe 1
            clock += 10.minutes
            answer = { AppResult.Success(true) }
            covers.fetchMissing([withCover]) shouldBe true
            asked.size shouldBe 2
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
