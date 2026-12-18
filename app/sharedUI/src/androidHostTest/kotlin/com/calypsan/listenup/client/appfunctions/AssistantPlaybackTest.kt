package com.calypsan.listenup.client.appfunctions

import android.content.Context
import androidx.appfunctions.AppFunctionAppUnknownException
import androidx.appfunctions.AppFunctionPermissionRequiredException
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.assistant.AssistantSignIn
import com.calypsan.listenup.client.assistant.PlayerHold
import com.calypsan.listenup.core.BookId
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * `playAudiobook` and `resumeListening` in a process that may have started for the call: each decides the sign-in
 * and holds the connected player for exactly as long as the start it waits on.
 */
@RunWith(RobolectricTestRunner::class)
class AssistantPlaybackTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val events = mutableListOf<String>()
    private var signedIn: AppResult<UserId> = AppResult.Success(UserId("u1"))
    private var started: AppResult<BookId> = AppResult.Success(BookId("b1"))
    private var resumeTarget: AppResult<BookId?> = AppResult.Success(BookId("b1"))
    private var startFailure: Throwable? = null

    private var signInTakes = Duration.ZERO
    private var holdTakes = Duration.ZERO
    private val startBounds = mutableListOf<Duration>()

    private val signIn =
        object : AssistantSignIn {
            override suspend fun signedIn(): AppResult<UserId> {
                delay(signInTakes)
                events += "signed in"
                return this@AssistantPlaybackTest.signedIn
            }
        }

    private val starter =
        object : AssistantStarter {
            override suspend fun holdPlayer(): PlayerHold {
                delay(holdTakes)
                events += "hold"
                return PlayerHold { events += "release" }
            }

            /** As [com.calypsan.listenup.client.playback.PlaybackStarter.playAndAwait] waits: its whole bound, at worst. */
            override suspend fun play(
                bookId: BookId,
                within: Duration,
            ): AppResult<BookId> {
                events += "play ${bookId.value}"
                startBounds += within
                startFailure?.let { throw it }
                if (!within.isPositive()) return AppResult.Failure(PlaybackError.CouldNotStart())
                if (started is AppResult.Failure) delay(within)
                return started
            }

            override suspend fun resumeTarget(): AppResult<BookId?> {
                events += "resume target"
                return resumeTarget
            }

            override suspend fun titleOf(bookId: BookId): String = "Title ${bookId.value}"
        }

    private val playback = AssistantPlayback(signIn = signIn, starter = starter)

    private fun TestScope.timedPlayback() = AssistantPlayback(signIn, starter, testScheduler.timeSource)

    @Test
    fun `a start that never plays answers the fallback inside the assistant's bound, its wait shrunk by the sign-in's`() =
        runTest {
            started = AppResult.Failure(PlaybackError.CouldNotStart())
            signInTakes = 9.seconds

            val answer = timedPlayback().playAudiobook("b1") { openListenUpToPlay(context, it) }

            answer.isPlaying shouldBe false
            answer.openListenUpToPlay shouldNotBe null
            startBounds shouldBe [4.seconds]
            currentTime.milliseconds shouldBe ANSWERED_BY
        }

    @Test
    fun `a sign-in and a restore that take their whole bounds still answer the fallback inside the assistant's bound`() =
        runTest {
            started = AppResult.Failure(PlaybackError.CouldNotStart())
            signInTakes = 10.seconds
            holdTakes = 10.seconds

            val answer = timedPlayback().playAudiobook("b1") { openListenUpToPlay(context, it) }

            answer.isPlaying shouldBe false
            answer.openListenUpToPlay shouldNotBe null
            // The hold came too late to wait for, so nothing was held and the start, with no time left, began nothing.
            events shouldBe ["signed in", "play b1"]
            startBounds shouldBe [Duration.ZERO]
            currentTime.milliseconds shouldBeLessThanOrEqualTo ANSWERED_BY
        }

    @Test
    fun `a resume shares the call's one deadline with its sign-in and its hold`() =
        runTest {
            started = AppResult.Failure(PlaybackError.CouldNotStart())
            signInTakes = 5.seconds
            holdTakes = 5.seconds

            val answer = timedPlayback().resumeListening { openListenUpToPlay(context, it.value) }

            answer.isPlaying shouldBe false
            startBounds shouldBe [3.seconds]
            currentTime.milliseconds shouldBe ANSWERED_BY
        }

    @Test
    fun `a play holds the player from before the start until it is answered`() =
        runTest {
            playback.playAudiobook("b1") { openListenUpToPlay(context, it) }.isPlaying shouldBe true

            events shouldBe ["signed in", "hold", "play b1", "release"]
        }

    @Test
    fun `a start that fails still lets go of the player`() =
        runTest {
            started = AppResult.Failure(PlaybackError.UnsupportedFormat())

            shouldThrow<AppFunctionAppUnknownException> { playback.playAudiobook("b1") { openListenUpToPlay(context, it) } }
            events.last() shouldBe "release"
        }

    @Test
    fun `a call cancelled while it waits for the start lets go of the player`() =
        runTest {
            startFailure = CancellationException("the assistant went away")

            shouldThrow<CancellationException> { playback.playAudiobook("b1") { openListenUpToPlay(context, it) } }
            events.last() shouldBe "release"
        }

    @Test
    fun `with no one signed in nothing is held or played, and the assistant is told to sign in`() =
        runTest {
            signedIn = AppResult.Failure(AuthError.SessionNotFound())

            shouldThrow<AppFunctionPermissionRequiredException> {
                playback.playAudiobook("b1") { openListenUpToPlay(context, it) }
            }
            events shouldBe ["signed in"]
        }

    @Test
    fun `a resume holds the player across the start of the book it resumes`() =
        runTest {
            val answer = playback.resumeListening { openListenUpToPlay(context, it.value) }

            answer.bookId shouldBe "b1"
            answer.bookTitle shouldBe "Title b1"
            events shouldBe ["signed in", "hold", "resume target", "play b1", "release"]
        }

    @Test
    fun `with nothing to resume nothing is played, and the hold is let go`() =
        runTest {
            resumeTarget = AppResult.Success(null)

            playback.resumeListening { openListenUpToPlay(context, it.value) }.bookId shouldBe null
            events shouldBe ["signed in", "hold", "resume target", "release"]
        }

    @Test
    fun `with no one signed in a resume reads nothing`() =
        runTest {
            signedIn = AppResult.Failure(AuthError.SessionNotFound())

            shouldThrow<AppFunctionPermissionRequiredException> {
                playback.resumeListening { openListenUpToPlay(context, it.value) }
            }
            events shouldBe ["signed in"]
        }

    @Test
    fun `a blank book ID is refused before anything is asked`() =
        runTest {
            shouldThrow<androidx.appfunctions.AppFunctionInvalidArgumentException> {
                playback.playAudiobook(" ") { openListenUpToPlay(context, it) }
            }
            events.shouldBeEmpty()
        }

    private companion object {
        /** The start bound, less the margin an answer keeps for its way back to the assistant. */
        val ANSWERED_BY = 13.seconds
    }
}
