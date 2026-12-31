package com.calypsan.listenup.client.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import android.os.Process
import android.service.media.MediaBrowserService.BrowserRoot
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.client.appfunctions.book
import com.calypsan.listenup.client.automotive.BrowseTree
import com.calypsan.listenup.client.automotive.CarSignIn
import com.calypsan.listenup.client.automotive.BrowseTreeProvider
import com.calypsan.listenup.client.automotive.CoverUri
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.InternalError
import com.calypsan.listenup.client.automotive.CustomActions
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.map
import com.calypsan.listenup.client.automotive.OpenContinueListening
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.model.LoadedBook
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.SearchHit
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.ContributorRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPreferences
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.domain.repository.SeriesRepository
import com.calypsan.listenup.client.localization.SystemStringsHolder
import com.calypsan.listenup.client.testing.testFailedStartReasons
import com.calypsan.listenup.client.voice.VoiceIntentResolver
import com.calypsan.listenup.core.BookId
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.Uninterruptibles
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlin.time.measureTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Pins the transport-command behaviour of [ListenUpSessionCallback], extracted from
 * `PlaybackService` in #1249 as a pure move with no tests of its own.
 *
 * ## What is actually at risk here
 *
 * Every seek in `onCustomCommand` crosses between two coordinate spaces:
 *
 * - **book-relative** — a position in the whole audiobook, which is what
 *   [PlaybackTransport.bookRelativePositionMs] reports and what
 *   [PlaybackTimeline.resolve] consumes.
 * - **file-relative** — a position within the current media item, which is what
 *   `Player.currentPosition` reports and what the single-argument `seekTo` consumes.
 *
 * Confusing the two is the #1241 bug class: the numbers stay plausible, nothing throws,
 * and playback simply lands somewhere wrong. So these tests deliberately keep the fake's
 * book position and file position far apart — a test where both are 5_000 would pass on
 * exactly the defect it exists to catch.
 *
 * The `timeline == null` branch is the sharpest edge: it is the *only* path that legitimately
 * seeks file-relatively, so it is asserted through [FakeExoPlayer.fileRelativeSeekCalls]
 * rather than [FakeExoPlayer.seekCalls], and each case checks that the *other* list stayed
 * empty.
 */
@RunWith(RobolectricTestRunner::class)
class ListenUpSessionCallbackTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    /**
     * The player the [MediaSession] is built over — deliberately a separate instance from the
     * one under assertion, so a seek accidentally routed to the session player instead of the
     * transport player shows up as a missing call rather than passing unnoticed.
     */
    private val sessionPlayer = FakeExoPlayer(canAdvertiseSession = true)

    // ── Resumption plays the loaded book (spec §4.4) ──────────────────────────

    @Test
    fun `resumption plays the loaded book, not the last-played one`() {
        val prepared = mutableListOf<BookId>()
        val callback = startCallback(loadedBookId = BookId("loaded"), prepared = prepared)

        // The fake refuses every prepare, so the future fails; what matters is which book it asked for.
        val _ = runCatching { callback.resume() }

        prepared shouldBe [BookId("loaded")]
    }

    @Test
    fun `with nothing loaded, resumption refuses, so Close book is not undone after a reboot`() {
        val prepared = mutableListOf<BookId>()
        val callback = startCallback(loadedBookId = null, prepared = prepared)

        val outcome = runCatching { callback.resume() }

        outcome.isFailure shouldBe true
        prepared.shouldBeEmpty()
    }

    // Offline or signed out, prepare is refused with a typed failure. A headset press that cold-starts
    // the service must then get a failed future, never one that hangs past the foreground deadline.
    @Test
    fun `when the loaded book cannot be prepared, resumption fails instead of hanging`() {
        val callback = startCallback(loadedBookId = BookId("loaded"), prepared = mutableListOf())

        val outcome = runCatching { callback.resume() }

        (outcome.exceptionOrNull() is ExecutionException) shouldBe true
    }

    // Do not answer this with the book. Told once that a book can be resumed, Android's media controls keep its title,
    // author and cover on the lock screen after our notification goes, and no call takes them back: the book would
    // still be there after sign-out, for whoever picks up the phone. Nor may the question load the book: the app
    // would believe the player holds it, and the next Play would play an empty playlist.
    @Test
    fun `asked what could be resumed, it names no book and loads none`() {
        val prepared = mutableListOf<BookId>()
        val callback =
            startCallback(
                loadedBookId = BookId("loaded"),
                prepared = prepared,
                browseTreeProvider = browseTreeWith(book("loaded")),
            )

        val outcome = runCatching { callback.resume(isForPlayback = false) }

        (outcome.exceptionOrNull() is ExecutionException) shouldBe true
        prepared.shouldBeEmpty()
    }

    // Android 11 takes a mere connection for "this can be resumed" and never reads the answer, so the same promise
    // needs the connection itself refused. Only that one: the system's other connections drive the media controls.
    @Test
    fun `the system may connect to control playback, but not to ask what could be resumed`() {
        val callback = callbackWith(player = null, bookPositionMs = 0L, timeline = null)
        val asksWhatToResume = Bundle().apply { putBoolean(BrowserRoot.EXTRA_RECENT, true) }

        callback.accepts("com.android.systemui", asksWhatToResume) shouldBe false
        callback.accepts("com.android.systemui", Bundle.EMPTY) shouldBe true
        callback.accepts("com.google.android.projection.gearhead", asksWhatToResume) shouldBe true
    }

    // While our notification is up, Media3 answers the system's connections itself, with whatever our notification's
    // own controller was given. The library's root there is what let Android 11 connect and keep the last book.
    @Test
    fun `the notification controls playback and opens no library`() {
        val callback = callbackWith(player = null, bookPositionMs = 0L, timeline = null)
        val session = MediaSession.Builder(context, sessionPlayer).build()
        val hints = Bundle().apply { putBoolean(MediaController.KEY_MEDIA_NOTIFICATION_CONTROLLER_FLAG, true) }
        val notification = testControllerInfo(context.packageName, hints, uid = Process.myUid(), libraryVersion = 1)

        session.isMediaNotificationController(notification) shouldBe true
        val commands = callback.onConnect(session, notification).availableSessionCommands
        session.release()

        commands.contains(SessionCommand.COMMAND_CODE_LIBRARY_GET_LIBRARY_ROOT) shouldBe false
        commands.contains(CustomActions.cycleSpeedCommand()) shouldBe true
    }

    // ── A start from the car, the Assistant or the resume card switches books cleanly ──
    //
    // The in-app switch pauses the outgoing book before preparing the next. These paths prepare
    // without a screen, and the outgoing book's pause, arriving after the switch, was filed under
    // the new book at the new book's place.

    @Test
    fun `resuming another book pauses the one still playing before preparing it`() {
        val player = FakeExoPlayer(playWhenReady = true)
        val pausesAtPrepare = mutableListOf<Int>()
        val callback =
            startCallback(
                loadedBookId = BookId("next"),
                prepared = mutableListOf(),
                playingBookId = BookId("outgoing"),
                player = player,
                onPrepare = { pausesAtPrepare += player.pauseCount },
            )

        val _ = runCatching { callback.resume() }

        pausesAtPrepare shouldBe [1]
    }

    @Test
    fun `resuming the book already playing pauses nothing`() {
        val player = FakeExoPlayer(playWhenReady = true)
        val callback =
            startCallback(
                loadedBookId = BookId("same"),
                prepared = mutableListOf(),
                playingBookId = BookId("same"),
                player = player,
            )

        val _ = runCatching { callback.resume() }

        player.pauseCount shouldBe 0
    }

    @Test
    fun `resuming another book while the player is already paused pauses nothing`() {
        val player = FakeExoPlayer(playWhenReady = false)
        val callback =
            startCallback(
                loadedBookId = BookId("next"),
                prepared = mutableListOf(),
                playingBookId = BookId("outgoing"),
                player = player,
            )

        val _ = runCatching { callback.resume() }

        player.pauseCount shouldBe 0
    }

    // ── A start that can't happen leaves the loaded book alone, and says why ──
    //
    // Media3 takes a successful answer as the new queue, an empty one included: a book that couldn't
    // be prepared emptied the player, and the car lost the old book with no reason given. Only a
    // failed future leaves the player as it was. Two real controllers on one real session show that
    // the reason reaches the one that asked, and no other.

    @Test
    fun `a tapped book that can't be prepared is refused, and the controller that asked is told why`() {
        StartRequest.entries.forEach { request ->
            val activated = mutableListOf<BookId>()
            withControllers(startCallback(activated = activated)) {
                request.isRefused([tapOn("book1")]) shouldBe true

                asking.awaitErrors() shouldBe [SessionError.ERROR_IO to COULD_NOT_START]
                bystander.errors.shouldBeEmpty()
            }
            activated.shouldBeEmpty()
        }
    }

    @Test
    fun `a tapped book that can't be prepared leaves the player's queue as it was`() {
        val player = queuePlayer()
        withControllers(startCallback(player = player), player) {
            asking.controller.setMediaItem(tapOn("book1"))
            asking.awaitErrors()

            player.queueCalls.shouldBeEmpty()
            asking.errors shouldBe [SessionError.ERROR_IO to COULD_NOT_START]
        }
    }

    @Test
    fun `a book held for review is refused as not allowed, not as a failure to load`() {
        val held = BookError.HeldForReview()
        withControllers(startCallback(answer = AppResult.Failure(held))) {
            StartRequest.SET.isRefused([tapOn("book1")]) shouldBe true

            asking.awaitErrors() shouldBe [SessionError.ERROR_PERMISSION_DENIED to held.message]
        }
    }

    // The player on the phone names what is in the way of the book it couldn't load. A driver who is offline
    // heard only that the book couldn't be started, which says nothing about what to do.
    @Test
    fun `a book that can't be started is refused for what stands in its way`() {
        val lapsed = AuthState.SessionLapsed(UserId("u1"))
        [
            testFailedStartReasons(isOnline = false) to (SessionError.ERROR_IO to OFFLINE),
            testFailedStartReasons(isServerReachable = false) to (SessionError.ERROR_IO to SERVER_UNREACHABLE),
            testFailedStartReasons(authState = lapsed) to
                (SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED to SESSION_EXPIRED),
        ].forEach { [reasons, told] ->
            withControllers(startCallback(failedStartReasons = reasons)) {
                StartRequest.SET.isRefused([tapOn("book1")]) shouldBe true

                asking.awaitErrors() shouldBe [told]
            }
        }
    }

    @Test
    fun `a start with nothing standing in its way that fails anyway is refused with its own error`() {
        val unreachable = AppResult.Failure(PlaybackError.ServerUnreachable())
        withControllers(startCallback(answer = unreachable)) {
            StartRequest.SET.isRefused([tapOn("book1")]) shouldBe true

            asking.awaitErrors() shouldBe [SessionError.ERROR_IO to SERVER_UNREACHABLE]
        }
    }

    @Test
    fun `a reason that never comes doesn't hold up the refusal`() {
        val never = testFailedStartReasons(held = flow { awaitCancellation() }, isOnline = false)
        withControllers(startCallback(failedStartReasons = never)) {
            val refused = measureTime { StartRequest.SET.isRefused([tapOn("book1")]) shouldBe true }

            refused shouldBeLessThan 2.seconds
            asking.awaitErrors() shouldBe [SessionError.ERROR_IO to COULD_NOT_START]
        }
    }

    @Test
    fun `a voice query that matches nothing is refused and leaves the playing book playing`() {
        StartRequest.entries.forEach { request ->
            val player = FakeExoPlayer(playWhenReady = true)
            val prepared = mutableListOf<BookId>()
            val callback =
                startCallback(prepared = prepared, playingBookId = BookId("outgoing"), player = player, hits = [])
            withControllers(callback) {
                request.isRefused([voiceQuery("the hobbit")]) shouldBe true

                asking.awaitErrors() shouldBe [SessionError.ERROR_BAD_VALUE to NOTHING_MATCHED]
                bystander.errors.shouldBeEmpty()
            }
            player.pauseCount shouldBe 0
            prepared.shouldBeEmpty()
        }
    }

    // "Nothing matches" would be untrue: the listener's books are there, and couldn't be read.
    @Test
    fun `asking by voice to go on listening, when the books in progress can't be read, gives that error as the reason`() {
        val home = mock<HomeRepository>()
        everySuspend { home.getContinueListening(any()) } returns AppResult.Failure(InternalError())
        withControllers(startCallback(homeRepository = home)) {
            StartRequest.SET.isRefused([voiceQuery("continue listening")]) shouldBe true

            asking.awaitErrors() shouldBe [SessionError.ERROR_UNKNOWN to InternalError().message]
        }
    }

    @Test
    fun `a voice query whose book can't be prepared is refused, with the outgoing book paused once`() {
        StartRequest.entries.forEach { request ->
            val player = FakeExoPlayer(playWhenReady = true)
            val callback =
                startCallback(playingBookId = BookId("outgoing"), player = player, hits = [theHobbit()])
            withControllers(callback) {
                request.isRefused([voiceQuery("the hobbit")]) shouldBe true

                asking.awaitErrors() shouldBe [SessionError.ERROR_IO to COULD_NOT_START]
                bystander.errors.shouldBeEmpty()
            }
            player.pauseCount shouldBe 1
            player.playCount shouldBe 0
        }
    }

    // After a reboot the system also asks only to draw its resume card; nobody is waiting for an answer.
    @Test
    fun `a refused resumption says why only when someone pressed play`() {
        withControllers(startCallback(loadedBookId = BookId("loaded"))) {
            isResumptionRefused(isForPlayback = false) shouldBe true
            isResumptionRefused(isForPlayback = true) shouldBe true

            // Two refusals, one message: the first request's would have arrived first.
            asking.awaitErrors() shouldBe [SessionError.ERROR_IO to COULD_NOT_START]
            settle()
            asking.errors.size shouldBe 1
            bystander.errors.shouldBeEmpty()
        }
    }

    @Test
    fun `pressing play with nothing loaded is refused without a message`() {
        withControllers(startCallback(loadedBookId = null)) {
            isResumptionRefused(isForPlayback = true) shouldBe true

            settle()
            asking.errors.shouldBeEmpty()
        }
    }

    // ── A start that can happen ───────────────────────────────────────────────

    @Test
    fun `a book started by voice plays at its own saved speed, from its saved place`() {
        val transport = FakePlaybackTransport(null, 0L)
        val callback =
            startCallback(hits = [theHobbit()], answer = AppResult.Success(preparedBook()), transport = transport)
        withControllers(callback) {
            val start = set([voiceQuery("the hobbit")])

            transport.appliedSpeeds shouldBe [1.5f]
            start.startIndex to start.startPositionMs shouldBe (1 to 10_000L)
        }
    }

    @Test
    fun `when several books fit what was said, a screen that can show them does, and nothing plays`() {
        val shown = mutableListOf<String>()
        val prepared = mutableListOf<BookId>()
        val callback =
            startCallback(
                hits = twoHobbits(),
                answer = AppResult.Success(preparedBook()),
                prepared = prepared,
                showMatches = { shown.add(it) },
            )
        withControllers(callback) {
            StartRequest.SET.isRefused([voiceQuery("hobbit")]) shouldBe true
            asking.errors.shouldBeEmpty()
        }
        shown shouldBe ["hobbit"]
        prepared.shouldBeEmpty()
    }

    @Test
    fun `when several books fit what was said and nothing can show them, the best guess plays`() {
        val prepared = mutableListOf<BookId>()
        val callback =
            startCallback(hits = twoHobbits(), answer = AppResult.Success(preparedBook()), prepared = prepared)
        withControllers(callback) { val _ = set([voiceQuery("hobbit")]) }
        prepared shouldBe [BookId("book1")]
    }

    @Test
    fun `a tapped book starts at its saved place and speed, and progress is filed under it`() {
        val transport = FakePlaybackTransport(null, 0L)
        val activated = mutableListOf<BookId>()
        val callback =
            startCallback(answer = AppResult.Success(preparedBook()), activated = activated, transport = transport)
        withControllers(callback) {
            val start = set([tapOn("book1")])

            start.mediaItems.map { it.mediaId } shouldBe ["af-0", "af-1", "af-2"]
            start.startIndex to start.startPositionMs shouldBe (1 to 10_000L)
        }
        transport.appliedSpeeds shouldBe [1.5f]
        activated shouldBe [BookId("book1")]
    }

    @Test
    fun `the resumed book starts at its saved place and speed, and progress is filed under it`() {
        val transport = FakePlaybackTransport(null, 0L)
        val activated = mutableListOf<BookId>()
        val callback =
            startCallback(
                loadedBookId = BookId("book1"),
                answer = AppResult.Success(preparedBook()),
                activated = activated,
                transport = transport,
            )

        val start = callback.resume()

        start.mediaItems.map { it.mediaId } shouldBe ["af-0", "af-1", "af-2"]
        start.startIndex to start.startPositionMs shouldBe (1 to 10_000L)
        transport.appliedSpeeds shouldBe [1.5f]
        activated shouldBe [BookId("book1")]
    }

    // The in-app player's own queue: audio files, not books, with an explicit place to start.
    @Test
    fun `items that aren't books pass through unchanged, at the place the controller asked for`() {
        val queue = ["af-0", "af-1"].map { MediaItem.Builder().setMediaId(it).build() }
        withControllers(startCallback()) {
            val start = set(queue, startIndex = 1, startPositionMs = 5_000L)

            start.mediaItems shouldBe queue
            start.startIndex to start.startPositionMs shouldBe (1 to 5_000L)
        }
    }

    @Test
    fun `a controller can still clear the queue`() {
        withControllers(startCallback()) {
            set([]).mediaItems.shouldBeEmpty()
        }
    }

    @Test
    fun `a request that resolves in part is answered with that part`() {
        val file = MediaItem.Builder().setMediaId("af-0").build()
        withControllers(startCallback()) {
            set([tapOn("unprepared"), file]).mediaItems shouldBe [file]

            settle()
            asking.errors.shouldBeEmpty()
        }
    }

    // ── The last thing asked for is what plays ────────────────────────────────
    //
    // Each request from today's cars runs on its own. A slow first book that finished last replaced the second, with
    // progress then filed under it, and a slow failure spoke up about a book nobody was waiting for any more.

    @Test
    fun `a second book asked for while the first is still being prepared is the one that plays`() {
        val slowA = CompletableDeferred<Unit>()
        val activated = mutableListOf<BookId>()
        val transport = FakePlaybackTransport(null, 0L)
        val player = queuePlayer()
        val callback =
            startCallback(
                activated = activated,
                answer = AppResult.Success(preparedBook()),
                transport = transport,
                onPrepare = { if (it == BookId("a")) slowA.await() },
            )
        withControllers(callback, player) {
            // Two controllers, because Media3 already holds one controller's own requests in line.
            asking.controller.setMediaItem(tapOn("a"))
            settle()
            bystander.controller.setMediaItem(tapOn("b"))
            settle()
            slowA.complete(Unit)
            settle()

            player.queueCalls.size shouldBe 1
            activated shouldBe [BookId("b")]
            transport.appliedSpeeds.size shouldBe 1
        }
    }

    @Test
    fun `a book replaced before it could fail says nothing about it`() {
        StartRequest.entries.forEach { request ->
            val slowA = CompletableDeferred<Unit>()
            withControllers(startCallback(onPrepare = { if (it == BookId("a")) slowA.await() })) {
                val _ = request.ask([tapOn("a")])
                val _ = StartRequest.SET.ask([MediaItem.EMPTY])
                slowA.complete(Unit)

                settle()
                asking.errors.shouldBeEmpty()
            }
        }
    }

    // Refused already, but still finding out why when the next book is asked for.
    @Test
    fun `a book replaced while its reason is still being looked up says nothing about it`() {
        val slowReason = CompletableDeferred<Set<BookId>>()
        val reasons = testFailedStartReasons(held = flow { emit(slowReason.await()) })
        withControllers(startCallback(failedStartReasons = reasons)) {
            val _ = StartRequest.SET.ask([tapOn("a")])
            val _ = StartRequest.SET.ask([MediaItem.EMPTY])
            slowReason.complete(emptySet())

            settle()
            asking.errors.shouldBeEmpty()
        }
    }

    // Whatever asked is waiting on the answer: Media3 holds a controller's later requests until it comes.
    @Test
    fun `the start that was replaced ends there and then, without a place to start`() {
        withControllers(startCallback(onPrepare = { if (it == BookId("a")) awaitCancellation() })) {
            val replaced = StartRequest.SET.ask([tapOn("a")])
            replaced.isDone shouldBe false

            val _ = StartRequest.SET.ask([tapOn("b")])

            replaced.isCancelled shouldBe true
        }
    }

    // The app's own player prepares for itself and hands over a finished queue. That is a choice of book as well.
    @Test
    fun `a queue from the app replaces a start from the car`() {
        val slowA = CompletableDeferred<Unit>()
        val activated = mutableListOf<BookId>()
        val callback =
            startCallback(
                activated = activated,
                answer = AppResult.Success(preparedBook()),
                onPrepare = { slowA.await() },
            )
        withControllers(callback) {
            val replaced = StartRequest.SET.ask([tapOn("a")])

            set([MediaItem.Builder().setMediaId("af-9").build()], startIndex = 0, startPositionMs = 5_000L)
            slowA.complete(Unit)

            replaced.isCancelled shouldBe true
            activated.shouldBeEmpty()
        }
    }

    // Media3 turns every Play on an empty player into a resumption, so a Play that follows a tap too soon asked for the
    // book loaded before, and took back the one just tapped.
    @Test
    fun `pressing play while a tapped book is being prepared leaves the start alone`() {
        val slowA = CompletableDeferred<Unit>()
        val prepared = mutableListOf<BookId>()
        val activated = mutableListOf<BookId>()
        val callback =
            startCallback(
                loadedBookId = BookId("loaded"),
                prepared = prepared,
                activated = activated,
                answer = AppResult.Success(preparedBook()),
                onPrepare = { if (it == BookId("a")) slowA.await() },
            )
        withControllers(callback) {
            val start = StartRequest.SET.ask([tapOn("a")])
            val play = resumption(isForPlayback = true)

            play.isCancelled shouldBe true
            slowA.complete(Unit)
            start.isDone shouldBe true
            start.isCancelled shouldBe false
        }
        prepared shouldBe [BookId("a")]
        activated shouldBe [BookId("a")]
    }

    // The same through Media3 and a real player: having no resumption to play, Media3 presses Play on the empty player
    // all the same. That has to be what sets the tapped book going when its queue comes, at its saved place.
    @Test
    fun `the tapped book plays once it is ready when play was pressed meanwhile`() {
        val slowA = CompletableDeferred<Unit>()
        val prepared = mutableListOf<BookId>()
        val callback =
            startCallback(
                loadedBookId = BookId("loaded"),
                prepared = prepared,
                answer = AppResult.Success(preparedBook()),
                onPrepare = { if (it == BookId("a")) slowA.await() },
            )
        val player = ExoPlayer.Builder(context).build()
        val asTheServiceShowsIt =
            ChapterWindowPlayer(player, { [] }, { null }, playingPart = { null }, strings = { SystemStringsHolder().current })
        try {
            withControllers(callback, asTheServiceShowsIt) {
                asking.controller.setMediaItem(tapOn("a"))
                settle()
                bystander.controller.play()
                settle()
                player.mediaItemCount shouldBe 0
                slowA.complete(Unit)
                settle()

                player.currentMediaItem?.mediaId shouldBe "af-1"
                player.currentPosition shouldBe 10_000L
                player.playWhenReady shouldBe true
                player.playbackState shouldBe Player.STATE_BUFFERING
            }
        } finally {
            player.release()
        }
        prepared shouldBe [BookId("a")]
    }

    @Test
    fun `pressing play to resume goes ahead after the system asked for its resume card`() {
        val prepared = mutableListOf<BookId>()
        val activated = mutableListOf<BookId>()
        val callback =
            startCallback(
                loadedBookId = BookId("loaded"),
                prepared = prepared,
                activated = activated,
                answer = AppResult.Success(preparedBook()),
            )
        withControllers(callback) {
            isResumptionRefused(isForPlayback = false) shouldBe true
            val play = resumption(isForPlayback = true)

            play.isDone shouldBe true
            play.isCancelled shouldBe false
        }
        prepared shouldBe [BookId("loaded")]
        activated shouldBe [BookId("loaded")]
    }

    // The system also asks only to draw its resume card. Nobody pressed anything, so it must not cost anyone a start,
    // and preparing the loaded book alongside would leave the player's timeline to whichever of the two came last.
    @Test
    fun `a resume card asked for during a start leaves the start alone and ends itself`() {
        val slowA = CompletableDeferred<Unit>()
        val prepared = mutableListOf<BookId>()
        val activated = mutableListOf<BookId>()
        val callback =
            startCallback(
                loadedBookId = BookId("loaded"),
                prepared = prepared,
                activated = activated,
                answer = AppResult.Success(preparedBook()),
                onPrepare = { if (it == BookId("a")) slowA.await() },
            )
        withControllers(callback) {
            val start = StartRequest.SET.ask([tapOn("a")])

            isResumptionRefused(isForPlayback = false) shouldBe true
            start.isDone shouldBe false
            slowA.complete(Unit)
            start.isDone shouldBe true
            start.isCancelled shouldBe false
        }
        prepared shouldBe [BookId("a")]
        activated shouldBe [BookId("a")]
    }

    @Test
    fun `a start goes ahead after the system asked for its resume card`() {
        val prepared = mutableListOf<BookId>()
        val activated = mutableListOf<BookId>()
        val callback =
            startCallback(
                loadedBookId = BookId("loaded"),
                prepared = prepared,
                activated = activated,
                answer = AppResult.Success(preparedBook()),
            )
        withControllers(callback) {
            isResumptionRefused(isForPlayback = false) shouldBe true
            val start = StartRequest.SET.ask([tapOn("b")])

            start.isDone shouldBe true
            start.isCancelled shouldBe false
        }
        prepared shouldBe [BookId("b")]
        activated shouldBe [BookId("b")]
    }

    @Test
    fun `a start still being prepared when the service ends doesn't hang`() {
        val service = CoroutineScope(Dispatchers.Unconfined)
        withControllers(startCallback(serviceScope = service, onPrepare = { awaitCancellation() })) {
            val start = StartRequest.SET.ask([tapOn("a")])

            service.cancel()

            start.isCancelled shouldBe true
        }
    }

    // ── Publishing the landing position ───────────────────────────────────────
    //
    // Seeking the player is only half the job: the in-app position comes from a poll that runs
    // *only while playing*. A notification skip taken while paused therefore moved the player
    // and left `PlaybackManager` on the old position — so the next in-app skip computed from
    // the stale value and undid the notification's skip.

    @Test
    fun `skip forward publishes the landing position`() {
        val player = FakeExoPlayer()
        val published = mutableListOf<Pair<Int, Long>>()
        val callback =
            callbackWith(
                player = player,
                bookPositionMs = 120_000L,
                timeline = threeFileTimeline(),
                publishedPositions = published,
            )

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_FORWARD)

        // 120_000 + 30_000 = 150_000 book-relative → 30_000 into the third 60_000 ms file.
        // The published pair must match the seek exactly, or the in-app position disagrees
        // with where audio actually is.
        published shouldBe [2 to 30_000L]
    }

    @Test
    fun `skip back publishes the landing position`() {
        val player = FakeExoPlayer()
        val published = mutableListOf<Pair<Int, Long>>()
        val callback =
            callbackWith(
                player = player,
                bookPositionMs = 120_000L,
                timeline = threeFileTimeline(),
                publishedPositions = published,
            )

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_BACK)

        // 120_000 − 10_000 (the stock back interval) = 110_000 book-relative → 50_000 into
        // the second 60_000 ms file.
        published shouldBe [1 to 50_000L]
    }

    @Test
    fun `next chapter publishes the landing position`() {
        val player = FakeExoPlayer()
        val published = mutableListOf<Pair<Int, Long>>()
        val callback =
            callbackWith(
                player = player,
                bookPositionMs = 10_000L,
                timeline = threeFileTimeline(),
                chapters = twoChapters(),
                publishedPositions = published,
            )

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_NEXT_CHAPTER)

        // Second chapter starts 90_000 into the book → 30_000 into the second file.
        published shouldBe [1 to 30_000L]
    }

    @Test
    fun `no command leaves the part of the book that plays`() {
        fun landing(
            fromMs: Long,
            command: String,
        ): Pair<Int, Long> {
            val published = mutableListOf<Pair<Int, Long>>()
            callbackWith(
                player = FakeExoPlayer(),
                bookPositionMs = fromMs,
                timeline = threeFileTimeline(),
                chapters = twoChapters(),
                publishedPositions = published,
                part = part(startMs = 90_000L, endMs = 170_000L),
            ).invokeCustomCommand(command)
            return published.single()
        }

        landing(92_000L, AudiobookNotificationProvider.COMMAND_SKIP_BACK) shouldBe (1 to 30_000L)
        landing(92_000L, AudiobookNotificationProvider.COMMAND_PREV_CHAPTER) shouldBe (1 to 30_000L)
        landing(165_000L, AudiobookNotificationProvider.COMMAND_SKIP_FORWARD) shouldBe (2 to 49_999L)
        landing(120_000L, AudiobookNotificationProvider.COMMAND_NEXT_CHAPTER) shouldBe (2 to 49_999L)
    }

    @Test
    fun `next chapter at the last chapter is skipped, not a restart of the last chapter`() {
        val player = FakeExoPlayer()
        val published = mutableListOf<Pair<Int, Long>>()
        val callback =
            callbackWith(
                player = player,
                bookPositionMs = 120_000L,
                timeline = threeFileTimeline(),
                chapters = twoChapters(),
                publishedPositions = published,
            )

        val result = callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_NEXT_CHAPTER)

        // §3.3: next does nothing at the last chapter. It used to seek to the last chapter's own
        // start, throwing the listener back up to 90 s of the book.
        result.resultCode shouldBe SessionResult.RESULT_INFO_SKIPPED
        published.shouldBeEmpty()
        player.seekCalls.shouldBeEmpty()
    }

    @Test
    fun `previous chapter within 3 s of a chapter's start goes to the chapter before`() {
        val player = FakeExoPlayer()
        val published = mutableListOf<Pair<Int, Long>>()
        val callback =
            callbackWith(
                player = player,
                bookPositionMs = 92_000L,
                timeline = threeFileTimeline(),
                chapters = twoChapters(),
                publishedPositions = published,
            )

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_PREV_CHAPTER)

        published shouldBe [0 to 0L]
    }

    @Test
    fun `a seek without a timeline still publishes the file-relative landing position`() {
        val player = FakeExoPlayer(stubbedPosition = 45_000L, stubbedMediaItemIndex = 1)
        val published = mutableListOf<Pair<Int, Long>>()
        val callback =
            callbackWith(
                player = player,
                bookPositionMs = 105_000L,
                timeline = null,
                publishedPositions = published,
            )

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_BACK)

        // The only branch that legitimately seeks file-relatively: 45_000 − 10_000 within the
        // current item, so the published index must be the item the player is already on.
        player.fileRelativeSeekCalls shouldBe [35_000L]
        published shouldBe [1 to 35_000L]
    }

    // ── Skip back ─────────────────────────────────────────────────────────────

    @Test
    fun `skip back resolves the book-relative target through the timeline`() {
        val player = FakeExoPlayer()
        val callback = callbackWith(player = player, bookPositionMs = 120_000L, timeline = threeFileTimeline())

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_BACK)

        // 120_000 − 10_000 = 110_000 book-relative, which lands 50_000 into the second
        // 60_000 ms file. Both halves of the pair matter: an index-only or offset-only
        // regression is still a wrong seek.
        player.seekCalls shouldBe [1 to 50_000L]
        player.fileRelativeSeekCalls.shouldBeEmpty()
    }

    @Test
    fun `skip back at 1_5x moves 15 seconds of book for a 10 second interval`() {
        val player = FakeExoPlayer(stubbedSpeed = 1.5f)
        val callback = callbackWith(player = player, bookPositionMs = 120_000L, timeline = threeFileTimeline())

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_BACK)

        // 120_000 − 15_000 = 105_000 book-relative → 45_000 into the second file. The app's own skip moves
        // seconds of listening (spec §3.3); a lock-screen skip used to move only 10 s of book.
        player.seekCalls shouldBe [1 to 45_000L]
    }

    @Test
    fun `skip forward at 2x moves twice the interval`() {
        val player = FakeExoPlayer(stubbedSpeed = 2f)
        val callback = callbackWith(player = player, bookPositionMs = 60_000L, timeline = threeFileTimeline())

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_FORWARD)

        // 60_000 + 2 × 30_000 = 120_000 → the start of the third file.
        player.seekCalls shouldBe [2 to 0L]
    }

    @Test
    fun `skip back clamps at the start of the book`() {
        val player = FakeExoPlayer()
        val callback = callbackWith(player = player, bookPositionMs = 5_000L, timeline = threeFileTimeline())

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_BACK)

        // 5_000 − 10_000 would be −5_000. Clamped to 0, which resolves to the very
        // start of the first file rather than a negative offset ExoPlayer would reject.
        player.seekCalls shouldBe [0 to 0L]
    }

    // ── Skip forward ──────────────────────────────────────────────────────────

    @Test
    fun `skip forward clamps at the total duration of the book`() {
        val player = FakeExoPlayer()
        val callback = callbackWith(player = player, bookPositionMs = 170_000L, timeline = threeFileTimeline())

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_FORWARD)

        // 170_000 + 30_000 = 200_000, past the 180_000 ms end. Clamped to totalDurationMs,
        // which resolve() maps to the end of the final file — never a fourth index.
        //
        // Scope note: this pins the observable outcome, not the clamp itself. resolve()
        // independently maps any past-the-end position to the last file, so deleting
        // `coerceAtMost(maxPosition)` would leave this green (verified by mutation). It does
        // catch a *wrong* clamp — halving the bound fails here — which is the likelier defect.
        player.seekCalls shouldBe [2 to 60_000L]
        player.fileRelativeSeekCalls.shouldBeEmpty()
    }

    // ── The configured skip intervals (#1300) ─────────────────────────────────
    //
    // These commands are the notification's and Android Auto's skip buttons. They were nailed to
    // 30 s in BOTH directions, so a listener who set 45/20 in Settings got 30/30 from every
    // system surface — and the phone notification disagreed with the in-app buttons on the same
    // screen. 45 and 20 are used below precisely because neither is a stock default: a test
    // written around 30/10 would pass on exactly the defect it exists to catch.

    @Test
    fun `skip forward moves by the configured interval, not a hardcoded 30 seconds`() {
        val player = FakeExoPlayer()
        val callback =
            callbackWith(
                player = player,
                bookPositionMs = 120_000L,
                timeline = threeFileTimeline(),
                skipIntervals = intervals(forwardSec = 45, backwardSec = 20),
            )

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_FORWARD)

        // 120_000 + 45_000 = 165_000 book-relative → 45_000 into the third 60_000 ms file.
        player.seekCalls shouldBe [2 to 45_000L]
    }

    @Test
    fun `skip back moves by the configured interval, not a hardcoded 30 seconds`() {
        val player = FakeExoPlayer()
        val callback =
            callbackWith(
                player = player,
                bookPositionMs = 120_000L,
                timeline = threeFileTimeline(),
                skipIntervals = intervals(forwardSec = 45, backwardSec = 20),
            )

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_BACK)

        // 120_000 − 20_000 = 100_000 book-relative → 40_000 into the second file. The old code
        // subtracted 30_000 here, which is neither the configured value nor the in-app one.
        player.seekCalls shouldBe [1 to 40_000L]
    }

    @Test
    fun `a skip taken with no timeline also uses the configured interval`() {
        val player = FakeExoPlayer(stubbedPosition = 40_000L, stubbedDuration = 200_000L)
        val callback =
            callbackWith(
                player = player,
                bookPositionMs = 160_000L,
                timeline = null,
                skipIntervals = intervals(forwardSec = 45, backwardSec = 20),
            )

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_FORWARD)

        player.fileRelativeSeekCalls shouldBe [85_000L]
    }

    // ── The timeline == null fallback ─────────────────────────────────────────

    @Test
    fun `skip back without a timeline seeks FILE-relatively, not book-relatively`() {
        // The fake reports a file position of 40_000 while sitting at 160_000 in the book.
        // With no timeline there is nothing to translate between them, so the only correct
        // answer is the file-relative one.
        val player = FakeExoPlayer(stubbedPosition = 40_000L)
        val callback = callbackWith(player = player, bookPositionMs = 160_000L, timeline = null)

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_BACK)

        // 40_000 − 10_000 = 30_000, file-relative. Had the fallback reached for the book
        // position instead, this would be 150_000 — a seek far past the end of the file.
        player.fileRelativeSeekCalls shouldBe [30_000L]
        player.seekCalls.shouldBeEmpty()
    }

    @Test
    fun `skip forward without a timeline clamps to the file duration`() {
        val player = FakeExoPlayer(stubbedPosition = 40_000L, stubbedDuration = 50_000L)
        val callback = callbackWith(player = player, bookPositionMs = 160_000L, timeline = null)

        callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_FORWARD)

        // 40_000 + 30_000 = 70_000, past the file's 50_000 ms end, so it clamps to the
        // file duration — the file's end, not the book's.
        player.fileRelativeSeekCalls shouldBe [50_000L]
        player.seekCalls.shouldBeEmpty()
    }

    // ── Honest chapter-nav result when there is nothing to do ──────────────────
    //
    // Both branches used to fall through to the shared `return
    // Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))` at the end of
    // onCustomCommand regardless of whether the guard let the seek run — so a head unit was
    // actively told the command worked while the player never moved.

    @Test
    fun `previous chapter with no chapters reports skipped, not success`() {
        val player = FakeExoPlayer()
        val callback =
            callbackWith(player = player, bookPositionMs = 10_000L, timeline = threeFileTimeline(), chapters = [])

        val result = callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_PREV_CHAPTER)

        result.resultCode shouldBe SessionResult.RESULT_INFO_SKIPPED
        player.seekCalls.shouldBeEmpty()
        player.fileRelativeSeekCalls.shouldBeEmpty()
    }

    @Test
    fun `next chapter with no timeline reports skipped, not success`() {
        val player = FakeExoPlayer()
        val callback = callbackWith(player = player, bookPositionMs = 10_000L, timeline = null, chapters = twoChapters())

        val result = callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_NEXT_CHAPTER)

        result.resultCode shouldBe SessionResult.RESULT_INFO_SKIPPED
        player.seekCalls.shouldBeEmpty()
        player.fileRelativeSeekCalls.shouldBeEmpty()
    }

    // ── No transport player ───────────────────────────────────────────────────

    @Test
    fun `a custom command with no transport player errors instead of seeking`() {
        val player = FakeExoPlayer()
        // activeTransportPlayer() is null between a cast handoff and the receiver being
        // ready — the callback must refuse rather than fall back to some other player.
        val callback = callbackWith(player = null, bookPositionMs = 120_000L, timeline = threeFileTimeline())

        val result = callback.invokeCustomCommand(AudiobookNotificationProvider.COMMAND_SKIP_BACK)

        result.resultCode shouldBe SessionResult.RESULT_ERROR_UNKNOWN
        player.seekCalls.shouldBeEmpty()
        player.fileRelativeSeekCalls.shouldBeEmpty()
    }

    // ── Cover art URI grant ───────────────────────────────────────────────────
    //
    // `grantCoverArtAccess` is the branch's highest-risk line: swapping the grantee package
    // and the URI compiles cleanly, crashes nothing, and produces no test failure on its
    // own — just silently blank cover art in a car. `MediaSession.ControllerInfo` is a final
    // Media3 class the test suite cannot construct, so this calls `grantCoverArtAccess`
    // directly (it is `internal` for exactly this) rather than driving it through `onConnect`.

    @Test
    fun `grantCoverArtAccess grants the connecting controller our own cover prefix URI`() {
        val granter = FakeUriPermissionGranter()
        val callback =
            callbackWith(player = null, bookPositionMs = 0L, timeline = null, uriPermissionGranter = granter)
        val controllerPackage = "com.google.android.projection.gearhead"

        callback.grantCoverArtAccess(controllerPackage)

        // Both halves matter: the grantee must be the *controller's* package (not ours), and
        // the URI must be built from *our* package (not the controller's) — a swap of the two
        // arguments would satisfy neither half correctly while still "granting something".
        val [grantedPackage, grantedUri] = granter.grants.single()
        grantedPackage shouldBe controllerPackage
        grantedUri shouldBe CoverUri.prefixUri(context.packageName)
    }

    // ── Signed-out browse gating ──────────────────────────────────────────────
    //
    // #1239 walled off `onGetLibraryRoot`/`onGetChildren`; #1245 closes the three doors it left
    // open. Each is a genuine way into the library that does not pass through the browse tree —
    // a cached mediaId, a voice query, the results of one — so a signed-out session could still
    // resolve a book or run a search around the wall. It failed *soft* rather than loudly, because
    // Room is typically empty when genuinely signed out, which is precisely what made it easy to
    // miss: "no results" reads as a missing book, not as a missing session.

    // ⛔ The one that cost a Play policy rejection (Auto App Quality: "app does not load in the
    // Android Auto environment"). The browse *tree* may be walled off when signed out; the browse
    // *root* may not. A root that errors leaves the browser with no content hierarchy at all, and
    // the head unit answers with "ListenUp doesn't seem to be working right now" — the app reads as
    // broken rather than as signed out, and there is no sign-in prompt to act on.
    //
    // This is not a judgement call. Google's media-browser guidance is explicit: "The onGetRoot()
    // method should quickly return a non-null value. User authentication and other slow processes
    // shouldn't run in onGetRoot()", and a client that may not browse still gets "a non-null
    // BrowserRoot" whose "root ID should represent an empty content hierarchy".
    //
    // NeedsServerUrl is the state a reviewer is guaranteed to be in: ListenUp is self-hosted, so
    // there is no server for them to sign in to, and this was reachable on any fresh install.
    @Test
    fun `onGetLibraryRoot returns a root when signed out, so Auto can connect at all`() {
        val callback = browseCallback(DecisionRig(AuthState.NeedsServerUrl))

        val result =
            callback.onLibrarySession { session, browser ->
                callback.onGetLibraryRoot(session, browser, null)
            }

        result.resultCode shouldBe LibraryResult.RESULT_SUCCESS
    }

    // The other half of the same fix: opening the root must not cost us the sign-in prompt. The
    // gate moves down one level, it does not disappear — the car connects, asks for the root's
    // children, and *there* gets the typed error carrying the sign-in action.
    @Test
    fun `onGetChildren still returns the signed-out error, so the car still prompts to sign in`() {
        val callback = browseCallback(DecisionRig(AuthState.NeedsServerUrl))

        val result =
            callback.onLibrarySession { session, browser ->
                callback.onGetChildren(session, browser, BrowseTree.ROOT, 0, 20, null)
            }

        result.resultCode shouldBe SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED
    }

    @Test
    fun `onGetItem returns the signed-out error instead of resolving a book`() {
        val callback = browseCallback(DecisionRig(AuthState.NeedsLogin(openRegistration = false)))

        val result =
            callback.onLibrarySession { session, browser ->
                callback.onGetItem(session, browser, BrowseTree.bookId("book1"))
            }

        result.resultCode shouldBe SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED
    }

    @Test
    fun `onGetItem resolves normally once authenticated`() {
        // The counter-case that stops the gate from being trivially satisfiable: ROOT resolves
        // straight from the static tree, so a pass here is the gate standing down, not a stub.
        val callback = browseCallback(DecisionRig(AuthState.Authenticated(UserId("u1"), SessionId("s1"))))

        val result =
            callback.onLibrarySession { session, browser ->
                callback.onGetItem(session, browser, BrowseTree.ROOT)
            }

        result.resultCode shouldBe LibraryResult.RESULT_SUCCESS
    }

    @Test
    fun `onSearch returns the signed-out error instead of accepting the query`() {
        val callback = browseCallback(DecisionRig(AuthState.NeedsLogin(openRegistration = false)))

        val result =
            callback.onLibrarySession { session, browser ->
                callback.onSearch(session, browser, "the hobbit", null)
            }

        result.resultCode shouldBe SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED
    }

    @Test
    fun `onGetSearchResult returns the signed-out error instead of cached results`() {
        val callback = browseCallback(DecisionRig(AuthState.PendingApproval(UserId("u1"), "u@example.com")))

        val result =
            callback.onLibrarySession { session, browser ->
                callback.onGetSearchResult(session, browser, "the hobbit", 0, 20, null)
            }

        result.resultCode shouldBe SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED
    }

    @Test
    fun `onGetSearchResult answers an empty page once authenticated`() {
        val callback = browseCallback(DecisionRig(AuthState.Authenticated(UserId("u1"), SessionId("s1"))))

        val result =
            callback.onLibrarySession { session, browser ->
                callback.onGetSearchResult(session, browser, "nothing cached", 0, 20, null)
            }

        result.resultCode shouldBe LibraryResult.RESULT_SUCCESS
        result.value.shouldBeEmpty()
    }

    // ── A car that starts ListenUp with no screen ever shown ──────────────────
    //
    // Android Auto binds PlaybackService in a fresh process: no Activity, so nothing has run
    // `initializeAuthState`, and the sign-in sits at Initializing for as long as the phone app
    // stays closed. Initializing must not flash a sign-in wall, so every gate stood down and a
    // signed-out listener's car showed an empty library instead of the prompt to sign in. Each
    // browse call now has the sign-in decided first, bounded, the way an assistant's call does.

    @Test
    fun `in a process no screen has run in, browsing decides the sign-in and walls a signed-out listener`() {
        val rig = DecisionRig(AuthState.Initializing, decidesTo = AuthState.NeedsServerUrl)
        val callback = browseCallback(rig)

        val result =
            callback.onLibrarySession { session, browser ->
                callback.onGetChildren(session, browser, BrowseTree.ROOT, 0, 20, null)
            }

        result.resultCode shouldBe SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED
        rig.decisions shouldBe 1
    }

    @Test
    fun `in a process no screen has run in, resolving an item walls a signed-out listener`() {
        val rig = DecisionRig(AuthState.Initializing, decidesTo = AuthState.NeedsLogin(false))
        val callback = browseCallback(rig)

        val result =
            callback.onLibrarySession { session, browser ->
                callback.onGetItem(session, browser, BrowseTree.ROOT)
            }

        result.resultCode shouldBe SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED
    }

    @Test
    fun `in a process no screen has run in, a voice search walls a signed-out listener`() {
        val rig = DecisionRig(AuthState.Initializing, decidesTo = AuthState.NeedsLogin(false))
        val callback = browseCallback(rig)

        val search =
            callback.onLibrarySession { session, browser ->
                callback.onSearch(session, browser, "the hobbit", null)
            }
        val results =
            callback.onLibrarySession { session, browser ->
                callback.onGetSearchResult(session, browser, "the hobbit", 0, 20, null)
            }

        search.resultCode shouldBe SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED
        results.resultCode shouldBe SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED
    }

    @Test
    fun `in a process no screen has run in, a signed-in listener's library is served once the sign-in is decided`() {
        val rig =
            DecisionRig(AuthState.Initializing, decidesTo = AuthState.Authenticated(UserId("u1"), SessionId("s1")))
        val callback = browseCallback(rig)

        val result =
            callback.onLibrarySession { session, browser ->
                callback.onGetItem(session, browser, BrowseTree.ROOT)
            }

        result.resultCode shouldBe LibraryResult.RESULT_SUCCESS
        rig.decisions shouldBe 1
    }

    // The wait for the decision is bounded. The car is answered when it runs out, never left
    // spinning, and with the library this device holds rather than a wall: an unreadable Keystore
    // is not a signed-out listener. This decision never ends, so only the wait running out answers.
    @Test
    fun `a sign-in still undecided when the wait runs out serves the library, not a wall`() {
        val rig = DecisionRig(AuthState.Initializing, decidesTo = AuthState.NeedsLogin(), never = true)
        val callback = browseCallback(rig)

        val result =
            callback.onLibrarySession { session, browser ->
                callback.onGetItem(session, browser, BrowseTree.ROOT)
            }

        result.resultCode shouldBe LibraryResult.RESULT_SUCCESS
        rig.decisions shouldBe 1
    }

    // A car asks for its root, a tab and a folder in turn. Each waiting out the whole bound put the
    // third past the ten seconds a car gives an app to show what was tapped.
    @Test
    fun `browses that follow one the wait ran out on are answered at once`() {
        val rig = DecisionRig(AuthState.Initializing, decidesTo = null, never = true)
        val callback = browseCallback(rig)
        val browse = {
            callback.onLibrarySession { session, browser ->
                callback.onGetItem(session, browser, BrowseTree.ROOT)
            }
        }

        browse().resultCode shouldBe LibraryResult.RESULT_SUCCESS
        val answered = measureTime { repeat(10) { browse().resultCode shouldBe LibraryResult.RESULT_SUCCESS } }

        answered shouldBeLessThan CAR_WAIT * 5
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /**
     * Builds the callback with the sign-in as its only live dependency — every browse gate waits on
     * the [rig]'s and reads nothing else.
     *
     * [BrowseTreeProvider] is real (over unstubbed repository mocks) so the authenticated
     * counter-cases can resolve the *static* tree without a single repository call; anything that
     * reached past it would fail loudly rather than answer a default.
     */
    private fun browseCallback(rig: DecisionRig): ListenUpSessionCallback =
        ListenUpSessionCallback(
            context = context,
            playbackManager = mock<PlaybackManager>(),
            browseTree = unreachedBrowseTreeProvider(),
            mediaResolver = unreachedMediaResolver(),
            carSignIn = rig.carSignIn,
            openContinueListening = OpenContinueListening(unfollowedRecentBooks, CoroutineScope(Dispatchers.Unconfined)),
            serviceScope = CoroutineScope(Dispatchers.Unconfined),
            transport = FakePlaybackTransport(null, 0L),
            parts = PlayingParts(),
            uriPermissionGranter = FakeUriPermissionGranter(),
            strings = SystemStringsHolder(),
            skipIntervals = stockIntervals(),
        )

    /**
     * Runs [block] against a real [MediaLibrarySession] and blocks on its future.
     *
     * The browse callbacks read neither the session nor the controller on the gated path, but
     * Kotlin's non-null intrinsics demand real instances of both. Media3's `@UnstableApi`
     * `Builder(Context, …)` exists for exactly this, and `createTestOnlyControllerInfo` supplies
     * the browser; the session is released before returning.
     */
    private fun <T> ListenUpSessionCallback.onLibrarySession(
        block: (MediaLibrarySession, MediaSession.ControllerInfo) -> ListenableFuture<LibraryResult<T>>,
    ): LibraryResult<T> {
        val session = MediaLibrarySession.Builder(context, sessionPlayer, this).build()
        try {
            return block(session, testControllerInfo()).get()
        } finally {
            session.release()
        }
    }

    private fun ListenUpSessionCallback.accepts(
        packageName: String,
        hints: Bundle,
    ): Boolean {
        val session = MediaSession.Builder(context, sessionPlayer).build()
        try {
            return onConnect(session, testControllerInfo(packageName, hints)).isAccepted
        } finally {
            session.release()
        }
    }

    private fun testControllerInfo(
        packageName: String = "com.calypsan.listenup.test",
        hints: Bundle = Bundle.EMPTY,
        uid: Int = 0,
        libraryVersion: Int = 0,
    ): MediaSession.ControllerInfo =
        MediaSession.ControllerInfo.createTestOnlyControllerInfo(
            packageName,
            // pid =
            0,
            uid,
            libraryVersion,
            // interfaceVersion =
            0,
            // trusted =
            true,
            hints,
            // isPackageNameVerified =
            true,
        )

    /**
     * Blocking, because `onCustomCommand` returns an already-completed immediate future.
     *
     * `onCustomCommand` reads neither `session` nor `controller`, but Kotlin emits a
     * non-null intrinsic on both, so real instances are required: Media3 ships
     * [MediaSession.ControllerInfo.createTestOnlyControllerInfo] for exactly this, and the
     * session is built over [sessionPlayer] and released before returning.
     */
    private fun ListenUpSessionCallback.invokeCustomCommand(action: String): SessionResult {
        val session = MediaSession.Builder(context, sessionPlayer).build()
        try {
            return onCustomCommand(
                session,
                MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                    "com.calypsan.listenup.test",
                    // pid =
                    0,
                    // uid =
                    0,
                    // libraryVersion =
                    0,
                    // interfaceVersion =
                    0,
                    // trusted =
                    true,
                    Bundle.EMPTY,
                    // isPackageNameVerified =
                    true,
                ),
                SessionCommand(action, Bundle.EMPTY),
                Bundle.EMPTY,
            ).get()
        } finally {
            session.release()
        }
    }

    /**
     * Three 60_000 ms files, so the book runs 0..180_000 ms and every file boundary is a
     * round number — a wrong index or a wrong offset reads as an obvious wrong number
     * rather than an arithmetic coincidence.
     */
    private fun threeFileTimeline(): PlaybackTimeline =
        PlaybackTimeline(
            bookId = BookId("book1"),
            totalDurationMs = 180_000L,
            files =
                (0..2).map { index ->
                    PlaybackTimeline.FileSegment(
                        audioFileId = "af-$index",
                        filename = "file$index.mp3",
                        format = "mp3",
                        startOffsetMs = index * 60_000L,
                        durationMs = 60_000L,
                        size = 1_000L,
                        streamingUrl = "https://example.invalid/file$index.mp3",
                        localPath = null,
                        mediaItemIndex = index,
                    )
                },
        )

    /** Two chapters over the 180 s book: 0–90 s and 90–180 s. */
    private fun twoChapters(): List<Chapter> =
        [
            Chapter(id = "c1", title = "One", duration = 90_000L, startTime = 0L),
            Chapter(id = "c2", title = "Two", duration = 90_000L, startTime = 90_000L),
        ]

    /**
     * Builds the callback with only the two dependencies `onCustomCommand` touches wired for
     * real — the transport seam and [PlaybackManager]. The others are browse, search,
     * voice and persistence collaborators that this path never reaches: those mokkery can
     * mock are mocked with no stubbed answers, and the two final classes it cannot are
     * [unreachable]. Either way a call fails loudly rather than quietly returning a default.
     */
    private fun callbackWith(
        player: Player?,
        bookPositionMs: Long,
        timeline: PlaybackTimeline?,
        chapters: List<Chapter> = [],
        publishedPositions: MutableList<Pair<Int, Long>> = [],
        uriPermissionGranter: UriPermissionGranter = FakeUriPermissionGranter(),
        skipIntervals: SkipIntervalsHolder = stockIntervals(),
        part: PlayingPart? = null,
    ): ListenUpSessionCallback {
        val playbackManager = mock<PlaybackManager>()
        every { playbackManager.chapters } returns MutableStateFlow(chapters)
        every { playbackManager.currentTimeline } returns MutableStateFlow(timeline)
        every { playbackManager.updatePositionFromMediaItem(any(), any()) } calls
            { [index: Int, positionMs: Long] -> publishedPositions += index to positionMs }

        return ListenUpSessionCallback(
            context = context,
            playbackManager = playbackManager,
            browseTree = unreachedBrowseTreeProvider(),
            mediaResolver = unreachedMediaResolver(),
            carSignIn = DecisionRig(AuthState.Initializing).carSignIn,
            openContinueListening = OpenContinueListening(unfollowedRecentBooks, CoroutineScope(Dispatchers.Unconfined)),
            serviceScope = CoroutineScope(Dispatchers.Unconfined),
            transport = FakePlaybackTransport(player, bookPositionMs, part),
            parts = PlayingParts(),
            uriPermissionGranter = uriPermissionGranter,
            strings = SystemStringsHolder(),
            skipIntervals = skipIntervals,
        )
    }

    /**
     * Builds the callback for a start with no screen: a tap in the car, a voice query (matched by [hits]) or a
     * resumption of [loadedBookId], this device's loaded book. Every prepare is recorded in [prepared] and answered
     * with [answer] for that book, a refusal unless the case is about a start that works, once [onPrepare] lets it.
     */
    private fun startCallback(
        loadedBookId: BookId? = null,
        prepared: MutableList<BookId> = [],
        activated: MutableList<BookId> = [],
        playingBookId: BookId? = null,
        player: Player? = null,
        browseTreeProvider: BrowseTreeProvider = unreachedBrowseTreeProvider(),
        hits: List<SearchHit> = [],
        answer: AppResult<PlaybackManager.PrepareResult> = AppResult.Failure(PlaybackError.CouldNotStart()),
        transport: PlaybackTransport = FakePlaybackTransport(player, 0L),
        homeRepository: HomeRepository = mock<HomeRepository>(),
        failedStartReasons: FailedStartReasons = testFailedStartReasons(),
        serviceScope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined),
        showMatches: (String) -> Boolean = { false },
        onPrepare: suspend (BookId) -> Unit = {},
    ): ListenUpSessionCallback {
        val playbackManager = mock<PlaybackManager>()
        every { playbackManager.currentBookId } returns MutableStateFlow(playingBookId)
        every { playbackManager.activateBook(any()) } calls { [bookId: BookId] -> activated += bookId }
        everySuspend { playbackManager.prepareForPlayback(any(), any()) } calls
            { [bookId: BookId, _: PlaybackStart] ->
                prepared += bookId
                onPrepare(bookId)
                answer.map { it.copy(timeline = it.timeline.copy(bookId = bookId)) }
            }
        val searchRepository = mock<SearchRepository>()
        everySuspend { searchRepository.searchPlayableBooks(any(), any()) } returns hits

        return ListenUpSessionCallback(
            context = context,
            playbackManager = playbackManager,
            browseTree = browseTreeProvider,
            mediaResolver =
                SessionMediaResolver(
                    playbackManager = playbackManager,
                    browseTreeProvider = browseTreeProvider,
                    voiceIntentResolver = voiceIntentResolver(searchRepository),
                    homeRepository = homeRepository,
                    loadedBookRepository = FakeLoadedBookRepository(loadedBookId),
                    transport = transport,
                    failedStartReasons = failedStartReasons,
                    showMatches = showMatches,
                ),
            carSignIn = DecisionRig(AuthState.Initializing).carSignIn,
            openContinueListening = OpenContinueListening(unfollowedRecentBooks, serviceScope),
            serviceScope = serviceScope,
            transport = transport,
            parts = PlayingParts(),
            uriPermissionGranter = FakeUriPermissionGranter(),
            strings = SystemStringsHolder(),
            skipIntervals = stockIntervals(),
        )
    }

    /** Runs [block] with two real controllers connected to a session that answers with [callback]. */
    private fun withControllers(
        callback: ListenUpSessionCallback,
        player: Player = sessionPlayer,
        block: ConnectedControllers.() -> Unit,
    ) {
        val controllers = ConnectedControllers(context, callback, player)
        try {
            controllers.block()
        } finally {
            controllers.release()
        }
    }

    /** A session player whose queue a controller may replace. */
    private fun queuePlayer(): FakeExoPlayer =
        FakeExoPlayer(
            canAdvertiseSession = true,
            availableCommands =
                Player.Commands
                    .Builder()
                    .addAll(Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS)
                    .build(),
        )

    /** What a car sends for a book tapped in its browse list. */
    private fun tapOn(bookId: String): MediaItem = MediaItem.Builder().setMediaId(BrowseTree.bookId(bookId)).build()

    /** What the Assistant sends for "play [query] on ListenUp". */
    private fun voiceQuery(query: String): MediaItem =
        MediaItem
            .Builder()
            .setRequestMetadata(
                MediaItem.RequestMetadata
                    .Builder()
                    .setSearchQuery(query)
                    .build(),
            ).build()

    /** Two hits that "hobbit" fits equally well: neither title is just that, nor begins with it. */
    private fun twoHobbits(): List<SearchHit> =
        [
            SearchHit(id = "book1", type = SearchHitType.BOOK, name = "Songs of a Hobbit", score = 1f),
            SearchHit(id = "book2", type = SearchHitType.BOOK, name = "My Hobbit Walk", score = 1f),
        ]

    /** A hit "the hobbit" matches outright. */
    private fun theHobbit(): SearchHit = SearchHit(id = "book1", type = SearchHitType.BOOK, name = "The Hobbit", score = 1f)

    /** "book1" ready to play, 70 s in at 1.5×: 10 s into the second of its 60 s files. */
    private fun preparedBook(): PlaybackManager.PrepareResult =
        PlaybackManager.PrepareResult(
            timeline = threeFileTimeline(),
            bookTitle = "The Hobbit",
            bookAuthor = "J. R. R. Tolkien",
            seriesName = null,
            coverPath = null,
            totalChapters = 0,
            resumePositionMs = 70_000L,
            resumeSpeed = 1.5f,
            resumeBoostDb = 0f,
            measuredGainDb = null,
            normalizationGainDb = null,
        )

    /**
     * Asks for playback resumption the way the system's resume card does, blocking on the answer —
     * bounded, because a cold start from a media button runs under the foreground-start deadline, so
     * a future that never completes is a failure in its own right.
     */
    private fun ListenUpSessionCallback.resume(isForPlayback: Boolean = true): MediaSession.MediaItemsWithStartPosition {
        val session = MediaSession.Builder(context, sessionPlayer).build()
        try {
            return Uninterruptibles.getUninterruptibly(
                onPlaybackResumption(session, testControllerInfo(), isForPlayback),
                5,
                TimeUnit.SECONDS,
            )
        } finally {
            session.release()
        }
    }

    private fun browseTreeWith(book: BookListItem): BrowseTreeProvider {
        val books = mock<BookRepository>()
        everySuspend { books.getBookListItem(book.id.value) } returns book
        val inbox = mock<InboxRepository>()
        every { inbox.observeHeldBookIds() } returns flowOf(emptySet())
        return BrowseTreeProvider(
            homeRepository = mock<HomeRepository>(),
            bookRepository = books,
            seriesRepository = mock<SeriesRepository>(),
            contributorRepository = mock<ContributorRepository>(),
            downloadRepository = mock<DownloadRepository>(),
            inboxRepository = inbox,
            packageName = "com.calypsan.listenup.client",
            strings = SystemStringsHolder(),
        )
    }

    /** For the cases that start nothing. */
    private fun unreachedMediaResolver(): SessionMediaResolver =
        SessionMediaResolver(
            playbackManager = mock<PlaybackManager>(),
            browseTreeProvider = unreachedBrowseTreeProvider(),
            voiceIntentResolver = voiceIntentResolver(mock<SearchRepository>()),
            homeRepository = mock<HomeRepository>(),
            loadedBookRepository = FakeLoadedBookRepository(null),
            transport = FakePlaybackTransport(null, 0L),
            failedStartReasons = testFailedStartReasons(),
        )
}

/**
 * The process's sign-in decision over an auth session that [startsAs], whose decision moves it to
 * [decidesTo] (or leaves it where it is, when null), each decision counted in [decisions]; one that
 * [never] ends outlasts every wait. The real [SignInDecision], so the gates are tested against the
 * single-flight start and the bounded wait the service uses; a car's wait is [CAR_WAIT].
 */
internal class DecisionRig(
    startsAs: AuthState,
    decidesTo: AuthState? = null,
    never: Boolean = false,
) {
    private val states = MutableStateFlow(startsAs)
    var decisions = 0
        private set

    private val auth =
        mock<AuthSession>().also { auth ->
            every { auth.authState } returns states
            everySuspend { auth.initializeAuthState() } calls {
                decisions++
                if (never) awaitCancellation()
                if (decidesTo != null) states.value = decidesTo
            }
        }

    private val scope = CoroutineScope(Dispatchers.Unconfined)
    val carSignIn = CarSignIn(SignInDecision(auth, scope), states, scope, within = CAR_WAIT)
}

private val CAR_WAIT = 200.milliseconds

/** Records every grant so a test can assert exactly which package was granted which URI. */
private class FakeUriPermissionGranter : UriPermissionGranter {
    val grants = mutableListOf<Pair<String, Uri>>()

    override fun grantRead(
        toPackage: String,
        uri: Uri,
    ) {
        grants += toPackage to uri
    }
}

/** The two ways a controller asks for a start: by replacing the queue, or by adding to it. */
private enum class StartRequest { SET, ADD }

/** A controller on the session, with every error it was sent as its code and its words. */
private class ListeningController(
    context: Context,
    session: MediaSession,
    private val name: String,
) {
    val errors = mutableListOf<Pair<Int, String>>()

    private val connecting =
        MediaController
            .Builder(context, session.token)
            .setConnectionHints(Bundle().apply { putString(NAME, name) })
            .setListener(
                object : MediaController.Listener {
                    override fun onError(
                        controller: MediaController,
                        sessionError: SessionError,
                    ) {
                        errors += sessionError.code to sessionError.message
                    }
                },
            ).buildAsync()

    val controller: MediaController by lazy {
        shadowOf(Looper.getMainLooper()).idle()
        Uninterruptibles.getUninterruptibly(connecting, ANSWER_WITHIN_SEC, TimeUnit.SECONDS)
    }

    /** This controller as [session] knows it. */
    fun infoIn(session: MediaSession): MediaSession.ControllerInfo =
        session.connectedControllers.single { it.connectionHints.getString(NAME) == name }

    /** The errors sent, once there are any. The words are read off the main thread, so they can take a moment. */
    fun awaitErrors(): List<Pair<Int, String>> {
        val giveUpAt = TimeSource.Monotonic.markNow() + ANSWER_WITHIN_SEC.seconds
        while (errors.isEmpty() && giveUpAt.hasNotPassedNow()) settle()
        return errors
    }

    private companion object {
        const val NAME = "name"
    }
}

/**
 * A real session answering with [callback], and two real controllers on it: requests are made as [asking]'s, while
 * [bystander] is only there to be left alone.
 */
private class ConnectedControllers(
    context: Context,
    private val callback: ListenUpSessionCallback,
    player: Player,
) {
    private val session = MediaLibrarySession.Builder(context, player, callback).build()
    val asking = ListeningController(context, session, "asking")
    val bystander = ListeningController(context, session, "bystander")

    init {
        [asking, bystander].forEach { it.controller.isConnected shouldBe true }
    }

    /** Asks for [items] the way a car does: with no place to start, unless the case gives one. */
    fun set(
        items: List<MediaItem>,
        startIndex: Int = C.INDEX_UNSET,
        startPositionMs: Long = C.TIME_UNSET,
    ): MediaSession.MediaItemsWithStartPosition =
        callback.onSetMediaItems(session, asking.infoIn(session), items, startIndex, startPositionMs).answer()

    /** Asks for [items] without waiting for the answer. */
    fun StartRequest.ask(items: List<MediaItem>): ListenableFuture<*> =
        when (this) {
            StartRequest.SET -> {
                callback.onSetMediaItems(session, asking.infoIn(session), items, C.INDEX_UNSET, C.TIME_UNSET)
            }

            StartRequest.ADD -> {
                callback.onAddMediaItems(session, asking.infoIn(session), items)
            }
        }

    /** Asks to resume, to play or only for the resume card, without waiting for the answer. */
    fun resumption(isForPlayback: Boolean): ListenableFuture<*> =
        callback.onPlaybackResumption(session, asking.infoIn(session), isForPlayback)

    /** Whether asking for [items] ends in a failed future, the one answer Media3 leaves the player alone for. */
    fun StartRequest.isRefused(items: List<MediaItem>): Boolean = isFailed { ask(items).answer() }

    fun isResumptionRefused(isForPlayback: Boolean): Boolean = isFailed { resumption(isForPlayback).answer() }

    fun release() {
        [asking, bystander].forEach { it.controller.release() }
        session.release()
    }

    private fun isFailed(request: () -> Any?): Boolean = runCatching(request).exceptionOrNull() is ExecutionException

    private fun <T> ListenableFuture<T>.answer(): T = Uninterruptibles.getUninterruptibly(this, ANSWER_WITHIN_SEC, TimeUnit.SECONDS)
}

/** Lets anything still on its way to a controller arrive. */
private fun settle() {
    Thread.sleep(50)
    shadowOf(Looper.getMainLooper()).idle()
}

private const val ANSWER_WITHIN_SEC = 5L
private const val COULD_NOT_START = "This book couldn't be started."
private const val OFFLINE = "You're offline, and this book isn't downloaded."
private const val SERVER_UNREACHABLE = "Can't reach your server."
private const val SESSION_EXPIRED = "Your session expired. Please sign in again."
private const val NOTHING_MATCHED = "Nothing in your library matches that."

/** Hands out [player] and records the speeds applied; what the seam does with them is not this suite's subject. */
private class FakePlaybackTransport(
    private val player: Player?,
    private val bookPositionMs: Long,
    private val part: PlayingPart? = null,
) : PlaybackTransport {
    override fun activeTransportPlayer(): Player? = player

    override fun bookRelativePositionMs(): Long = bookPositionMs

    val appliedSpeeds = mutableListOf<Float>()

    override fun playingPart(): PlayingPart? = part

    override fun applyResumeSpeed(speed: Float) {
        appliedSpeeds += speed
    }
}

/** This device's loaded book, fixed: all resumption reads is [loadedBookId]. */
private class FakeLoadedBookRepository(
    private val bookId: BookId?,
) : LoadedBookRepository {
    override fun observe(): Flow<LoadedBook> = emptyFlow()

    override fun observeLoadedBookId(): Flow<BookId?> = flowOf(bookId)

    override suspend fun loadedBookId(): BookId? = bookId

    override suspend fun setLoaded(bookId: BookId) = Unit

    override suspend fun clear() = Unit
}

/** The stock 30 s forward / 10 s back, for the cases whose subject is not the interval. */
internal fun stockIntervals(): SkipIntervalsHolder =
    intervals(
        forwardSec = PlaybackPreferences.DEFAULT_SKIP_FORWARD_SEC,
        backwardSec = PlaybackPreferences.DEFAULT_SKIP_BACKWARD_SEC,
    )

/**
 * A [SkipIntervalsHolder] already following fixed values.
 *
 * `Dispatchers.Unconfined` so a `MutableStateFlow`'s replayed value lands synchronously on
 * `follow` — the holder is fully populated by the time the callback is built, with no
 * scheduler in the way of the assertions.
 */
internal fun intervals(
    forwardSec: Int,
    backwardSec: Int,
): SkipIntervalsHolder {
    val preferences = mock<PlaybackPreferences>()
    every { preferences.observeDefaultSkipForwardSec() } returns MutableStateFlow(forwardSec)
    every { preferences.observeDefaultSkipBackwardSec() } returns MutableStateFlow(backwardSec)
    return SkipIntervalsHolder(preferences).apply { follow(CoroutineScope(Dispatchers.Unconfined)) }
}

/**
 * `BrowseTreeProvider`, `VoiceIntentResolver` and `SessionMediaResolver` are final classes mokkery cannot mock,
 * and Kotlin's non-null intrinsic rules out a placeholder — but they take nothing except
 * repository interfaces, so a real instance over unstubbed mocks is cheap. Neither is
 * reached by `onCustomCommand`; if that ever changes, the unstubbed mocks underneath fail
 * loudly rather than quietly answering.
 */
internal fun unreachedBrowseTreeProvider(): BrowseTreeProvider =
    BrowseTreeProvider(
        homeRepository = mock<HomeRepository>(),
        bookRepository = mock<BookRepository>(),
        seriesRepository = mock<SeriesRepository>(),
        contributorRepository = mock<ContributorRepository>(),
        downloadRepository = mock<DownloadRepository>(),
        inboxRepository = mock<InboxRepository>(),
        packageName = "com.calypsan.listenup.client",
        strings = SystemStringsHolder(),
    )

internal fun voiceIntentResolver(searchRepository: SearchRepository): VoiceIntentResolver =
    VoiceIntentResolver(
        searchRepository = searchRepository,
        homeRepository = mock<HomeRepository>(),
        seriesRepository = mock<SeriesRepository>(),
        bookRepository = mock<BookRepository>(),
        inboxRepository = mock<InboxRepository>(),
    )
