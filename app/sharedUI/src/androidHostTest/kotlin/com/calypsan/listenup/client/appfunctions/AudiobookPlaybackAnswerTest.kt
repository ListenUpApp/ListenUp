package com.calypsan.listenup.client.appfunctions

import android.content.Context
import androidx.appfunctions.AppFunctionAppUnknownException
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.shortcuts.ShortcutActions
import com.calypsan.listenup.core.BookId
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** What `playAudiobook` answers for each way a start ends, and the "open ListenUp to play it" it hands back. */
@RunWith(RobolectricTestRunner::class)
class AudiobookPlaybackAnswerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var opened = 0

    @Test
    fun `a book that plays answers playing, with nothing to open`() {
        answer(AppResult.Success(BookId("b1"))) shouldBe
            AudiobookPlayback(bookId = "b1", isPlaying = true, openListenUpToPlay = null)
    }

    @Test
    fun `a start too slow to answer in time opens ListenUp to play it`() {
        val answer = answer(AppResult.Failure(PlaybackError.CouldNotStart()))

        answer.isPlaying shouldBe false
        answer.openListenUpToPlay shouldNotBe null
    }

    @Test
    fun `a start the system refused from the background opens ListenUp to play it`() {
        answer(AppResult.Failure(PlaybackError.BlockedInBackground())).openListenUpToPlay shouldNotBe null
    }

    @Test
    fun `a book the library does not have is reported as not found, with nothing to open`() {
        shouldThrow<AppFunctionElementNotFoundException> { answer(AppResult.Failure(BookError.NotFound())) }
        opened shouldBe 0
    }

    @Test
    fun `a book held for review is reported as an argument it can't take, with nothing to open`() {
        shouldThrow<AppFunctionInvalidArgumentException> { answer(AppResult.Failure(BookError.HeldForReview())) }
        opened shouldBe 0
    }

    @Test
    fun `any other failure is reported with its reason, since the app would fail the same way`() {
        val thrown =
            shouldThrow<AppFunctionAppUnknownException> {
                answer(AppResult.Failure(PlaybackError.UnsupportedFormat()))
            }
        thrown.errorMessage shouldBe PlaybackError.UnsupportedFormat().message
        opened shouldBe 0
    }

    @Test
    fun `each book's open-ListenUp intent is its own, so a later book's does not replace it`() {
        val first = openListenUpToPlay(context, "b1")
        val second = openListenUpToPlay(context, "b2")

        first shouldNotBe second
        shadowOf(first).savedIntent.getStringExtra(ShortcutActions.EXTRA_BOOK_ID) shouldBe "b1"
        shadowOf(second).savedIntent.getStringExtra(ShortcutActions.EXTRA_BOOK_ID) shouldBe "b2"
        shadowOf(first).savedIntent.action shouldBe ShortcutActions.PLAY_BOOK
    }

    private fun answer(result: AppResult<BookId>): AudiobookPlayback =
        audiobookPlaybackAnswer("b1", result) {
            opened++
            openListenUpToPlay(context, "b1")
        }
}
