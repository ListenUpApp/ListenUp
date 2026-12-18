package com.calypsan.listenup.client.appfunctions

import android.content.Context
import androidx.appfunctions.AppFunctionAppUnknownException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.shortcuts.ShortcutActions
import com.calypsan.listenup.core.BookId
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** What `resumeListening` answers for each way resuming ends, and the "open ListenUp to play it" it hands back. */
@RunWith(RobolectricTestRunner::class)
class ListeningResumptionAnswerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val started = mutableListOf<BookId>()

    @Test
    fun `the book resuming plays answers playing, with its title and nothing to open`() =
        runTest {
            answer(target = AppResult.Success(BookId("b1")), start = AppResult.Success(BookId("b1"))) shouldBe
                ListeningResumption(bookId = "b1", bookTitle = "Dune", isPlaying = true, openListenUpToPlay = null)
            started shouldBe [BookId("b1")]
        }

    @Test
    fun `nothing to resume is an answer that says so, and nothing is started`() =
        runTest {
            answer(target = AppResult.Success(null)) shouldBe
                ListeningResumption(bookId = null, bookTitle = null, isPlaying = false, openListenUpToPlay = null)
            started.shouldBeEmpty()
        }

    @Test
    fun `a start too slow or refused in the background opens ListenUp to play that book`() =
        runTest {
            val answer =
                answer(target = AppResult.Success(BookId("b1")), start = AppResult.Failure(PlaybackError.CouldNotStart()))

            answer.bookId shouldBe "b1"
            answer.isPlaying shouldBe false
            answer.openListenUpToPlay shouldNotBe null
            shadowOf(answer.openListenUpToPlay).savedIntent.action shouldBe ShortcutActions.PLAY_BOOK
            shadowOf(answer.openListenUpToPlay).savedIntent.getStringExtra(ShortcutActions.EXTRA_BOOK_ID) shouldBe "b1"
        }

    @Test
    fun `a resumed book held for review is refused as an argument it can't take`() =
        runTest {
            shouldThrow<AppFunctionInvalidArgumentException> {
                answer(
                    target = AppResult.Success(BookId("b1")),
                    start = AppResult.Failure(BookError.HeldForReview()),
                )
            }
        }

    @Test
    fun `a failure finding what to resume is told through the one translation, and nothing is started`() =
        runTest {
            shouldThrow<AppFunctionAppUnknownException> {
                answer(target = AppResult.Failure(TransportError.NetworkUnavailable()))
            }
            started.shouldBeEmpty()
        }

    @Test
    fun `a cancelled start is cancelled, never answered`() =
        runTest {
            shouldThrow<CancellationException> {
                listeningResumptionAnswer(
                    target = AppResult.Success(BookId("b1")),
                    start = { throw CancellationException("the assistant went away") },
                    titleOf = { "Dune" },
                    openListenUp = { openListenUpToPlay(context, it.value) },
                )
            }
        }

    private suspend fun answer(
        target: AppResult<BookId?>,
        start: AppResult<BookId> = AppResult.Success(BookId("b1")),
    ): ListeningResumption =
        listeningResumptionAnswer(
            target = target,
            start = { bookId ->
                started += bookId
                start
            },
            titleOf = { "Dune" },
            openListenUp = { openListenUpToPlay(context, it.value) },
        )
}
