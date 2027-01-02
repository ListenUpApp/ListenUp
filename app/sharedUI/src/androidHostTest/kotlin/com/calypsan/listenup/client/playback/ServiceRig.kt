package com.calypsan.listenup.client.playback

import android.content.Context
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.automotive.BrowseTree
import com.calypsan.listenup.client.automotive.OpenContinueListening
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.ContinueListeningBook
import com.calypsan.listenup.client.domain.playback.PlaybackTimeline
import com.calypsan.listenup.client.domain.playback.TimelineFileInput
import com.calypsan.listenup.client.domain.repository.HomeRepository
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackUpdate
import com.calypsan.listenup.client.domain.repository.RecentBooks
import com.calypsan.listenup.client.domain.repository.SearchRepository
import com.calypsan.listenup.client.localization.SystemStringsHolder
import com.calypsan.listenup.client.testing.testFailedStartReasons
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import com.google.common.util.concurrent.Uninterruptibles
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

internal val TALES = BookId("tales")
internal val NOVEL = BookId("novel")
internal val TALES_LENGTH_MS = 120.minutes.inWholeMilliseconds

/**
 * The playback service as it is wired: a real session over the chapter window, answered by the real callback, with the
 * real bookkeeper, tracker and part's end listening to a [SilentPlayer]. Two controllers are connected to it, the app's
 * and a headset's.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ServiceRig(
    private val test: TestScope,
) : PlaybackTransport,
    PlaybackBookkeeperHost {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    val scope = CoroutineScope(UnconfinedTestDispatcher(test.testScheduler))
    val player = SilentPlayer(TALES_LENGTH_MS)
    private val exoPlayer = player.asExoPlayer()
    private val errorBus = ErrorBus()

    /** Everything that happened, in order: what the player was told, what was saved and what went wrong. */
    val log = player.told
    val rows = [TALES, NOVEL].associateWith { OneBookPositions(isFinished = false, bookId = it) }
    private val positions =
        object : PlaybackPositionRepository by rows.getValue(TALES) {
            override suspend fun get(bookId: BookId) = rows.getValue(bookId).get(bookId)

            override suspend fun savePlaybackState(
                bookId: BookId,
                update: PlaybackUpdate,
            ): AppResult<Unit> {
                log += update.told(bookId)
                return rows.getValue(bookId).savePlaybackState(bookId, update)
            }
        }
    val tracker =
        ProgressTracker(
            downloadRepository = mock(MockMode.autoUnit),
            positionRepository = positions,
            scope = CoroutineScope(Dispatchers.Unconfined),
            errorBus = errorBus,
            nowMillis = { 2_000L },
            saveDispatcher = Dispatchers.Unconfined,
        )

    val currentBook = MutableStateFlow<BookId?>(null)
    val timeline = MutableStateFlow<PlaybackTimeline?>(null)

    val chapters = MutableStateFlow<List<Chapter>>([])

    /** The part the app prepares a book to be played as, and what a book was left as when nothing is loaded. */
    val playAs = mutableMapOf<BookId, PlayingPart>()

    /** The part the player has, or null for the book itself. */
    val held: PlayingPart? get() = tracker.parts.heldAs(TALES)

    /** What the app would resume. */
    var loadedBook: BookId? = null
    private val manager =
        mock<PlaybackManager>(MockMode.autoUnit) {
            every { currentBookId } returns currentBook
            every { currentTimeline } returns timeline
            every { chapters } returns this@ServiceRig.chapters
            every { activateBook(any()) } calls { [id: BookId] -> currentBook.value = id }
            every { reportError(any()) } calls { [error: AppError] -> log += "error ${error.code}" }
            // A start from outside the app chooses nothing, and the preparer plays what is loaded.
            everySuspend { prepareForPlayback(any(), any()) } calls
                { [id: BookId, start: PlaybackStart] -> AppResult.Success(prepare(id, start, tracker.parts.of(id))) }
        }

    private val refusalTracker = PlaybackRefusalTracker()
    private val refusalNotifier = PlaybackRefusalNotifier(RuntimeEnvironment.getApplication())
    private val bookkeeper: PlaybackBookkeeper =
        PlaybackBookkeeper(
            host = this,
            serviceScope = scope,
            transport = ActiveTransport(refusalTracker),
            gainProcessor = GainAudioProcessor(),
            playbackManager = manager,
            playbackStateWriter = mock(MockMode.autoUnit),
            progressTracker = tracker,
            listeningSpans = NoListeningSpans,
            sleepTimerManager = SleepTimerManager(scope),
            refusalNotifier = refusalNotifier,
            goesOnAfterFailure = { false },
        )
    private val partEnd =
        PartEnd(
            transport = this,
            timeline = { timeline.value },
            wakeAt = { _, _, _ -> {} },
            publish = {},
            movedAtRest = { part, ms ->
                tracker.onSeek(part.bookId, ms, speed = 1f, durationMs = part.bookDurationMs)
            },
        )
    private val wrapper =
        ChapterWindowPlayer(
            player = player,
            chaptersProvider = { chapters.value },
            timelineProvider = { timeline.value },
            strings = { SystemStringsHolder().current },
            playingPart = ::playingPart,
        )
    private val session: MediaLibrarySession
    val headset: MediaController
    private val appController: MediaController
    val app: AndroidPlaybackController

    init {
        player.addListener(
            LocalPlayerListener(
                localPlayer = { exoPlayer },
                serviceScope = scope,
                bookkeeper = bookkeeper,
                refusalTracker = refusalTracker,
                refusalNotifier = refusalNotifier,
                errorBus = errorBus,
                errorHandler = PlaybackErrorHandler(tracker, tokenProvider = NoTokens),
                progressTracker = tracker,
                playbackManager = manager,
                endPart = { partEnd.end() },
                onSeek = { _, _ -> },
            ),
        )
        player.addListener(partEnd)
        session = MediaLibrarySession.Builder(context, wrapper, callback()).build()
        headset = connect()
        appController = connect()
        app = AndroidPlaybackController(ConnectedHolder(appController), context.packageName, scope)
    }

    override fun activeTransportPlayer(): Player = player

    override fun localPlayer(): ExoPlayer = exoPlayer

    override fun bookRelativePositionMs(): Long = bookkeeper.bookRelativePositionMs()

    override fun playingPart(): PlayingPart? = bookkeeper.currentBookId?.let(tracker.parts::heldAs)

    override fun applyResumeSpeed(speed: Float) = Unit

    override fun checkPartEnd() = partEnd.check()

    override fun announceIdleRelease() = Unit

    override fun stopService() = Unit

    /** What the app's session does to play [bookId]: it is prepared, and then the player is given it. */
    suspend fun appPlays(
        bookId: BookId,
        start: PlaybackStart = PlaybackStart.Resume,
    ) {
        if (currentBook.value.let { it != null && it != bookId } && player.isPlaying) app.pause()
        settle()
        val prepared = prepare(bookId, start)
        currentBook.value = bookId
        app.startPlayback(prepared)
        settle()
    }

    /** What a car sends for a book tapped in its list. */
    fun carPicks(bookId: BookId) {
        headset.setMediaItem(MediaItem.Builder().setMediaId(BrowseTree.bookId(bookId.value)).build())
        headset.prepare()
        headset.play()
        settle()
    }

    fun headsetPlays() {
        headset.play()
        settle()
    }

    fun headsetPauses() {
        headset.pause()
        settle()
    }

    fun appCloses() {
        app.stop()
        settle()
    }

    /** The book plays on for [ms]. */
    fun heard(ms: Long) {
        player.placeMs += ms
        test.advanceTimeBy(ms)
        settle()
    }

    /** What has happened since this was last asked. */
    fun happened(): String = log.joinToString().also { log.clear() }

    /** Lets what was asked through a controller arrive. */
    fun settle() = shadowOf(Looper.getMainLooper()).idle()

    fun release() {
        headset.release()
        appController.release()
        session.release()
        scope.cancel()
    }

    private fun prepare(
        bookId: BookId,
        start: PlaybackStart,
        loadedAs: PlayingPart? = null,
    ): PlaybackManager.PrepareResult {
        val built =
            PlaybackTimeline.build(
                bookId = bookId,
                files = [
                    TimelineFileInput(
                        "af-${bookId.value}",
                        "1.mp3",
                        "mp3",
                        TALES_LENGTH_MS,
                        1L,
                        null,
                        "https://s/1",
                    ),
                ],
            )
        timeline.value = built
        val part = loadedAs ?: playAs[bookId]
        val savedMs = rows.getValue(bookId).row.positionMs
        return PlaybackManager.PrepareResult(
            timeline = built,
            bookTitle = bookId.value,
            bookAuthor = "",
            seriesName = null,
            coverPath = null,
            totalChapters = 0,
            resumePositionMs = (start as? PlaybackStart.At)?.positionMs ?: part.resumesAt(savedMs),
            resumeSpeed = 1f,
            resumeBoostDb = 0f,
            measuredGainDb = null,
            normalizationGainDb = null,
            audioId = tracker.parts.prepared(bookId, part),
        )
    }

    /** The preparer's rule: a part goes on from its own place, or from its start once that is its end. */
    private fun PlayingPart?.resumesAt(savedMs: Long): Long =
        if (this == null) savedMs else goingOnFrom(savedMs) ?: startMs

    private fun connect(): MediaController {
        val connecting = MediaController.Builder(context, session.token).buildAsync()
        settle()
        return Uninterruptibles.getUninterruptibly(connecting, 5, TimeUnit.SECONDS)
    }

    private fun callback(): ListenUpSessionCallback =
        ListenUpSessionCallback(
            context = context,
            playbackManager = manager,
            browseTree = unreachedBrowseTreeProvider(),
            mediaResolver =
                SessionMediaResolver(
                    playbackManager = manager,
                    browseTreeProvider = unreachedBrowseTreeProvider(),
                    voiceIntentResolver = voiceIntentResolver(mock<SearchRepository>()),
                    homeRepository = mock<HomeRepository>(),
                    loadedBookRepository =
                        mock<LoadedBookRepository> { everySuspend { loadedBookId() } calls { loadedBook } },
                    transport = this,
                    failedStartReasons = testFailedStartReasons(),
                ),
            carSignIn = DecisionRig(AuthState.Initializing).carSignIn,
            openContinueListening = OpenContinueListening(unfollowedRecentBooks, scope),
            serviceScope = scope,
            transport = this,
            parts = tracker.parts,
            uriPermissionGranter = { _, _ -> },
            strings = SystemStringsHolder(),
            skipIntervals = stockIntervals(),
        )
}

private class ConnectedHolder(
    override val controller: MediaController,
) : ControllerHolder {
    override val connected: StateFlow<Boolean> = MutableStateFlow(true)

    override fun acquire() = Unit

    override fun release() = Unit

    override suspend fun awaitController(): MediaController = controller
}

internal fun serviceSpec(block: suspend ServiceRig.() -> Unit) =
    runTest {
        val rig = ServiceRig(this)
        try {
            rig.block()
        } finally {
            rig.release()
        }
    }

private fun PlaybackUpdate.told(bookId: BookId): String =
    when (this) {
        is PlaybackUpdate.PlaybackStarted -> "${bookId.value} started $positionMs"

        is PlaybackUpdate.PeriodicUpdate -> "${bookId.value} at $positionMs"

        is PlaybackUpdate.RestingPlace -> "${bookId.value} rests $positionMs"

        is PlaybackUpdate.Restart -> "${bookId.value} restarted $positionMs"

        is PlaybackUpdate.BookFinished -> "${bookId.value} finished"

        is PlaybackUpdate.Position,
        is PlaybackUpdate.Speed,
        is PlaybackUpdate.SpeedReset,
        is PlaybackUpdate.VolumeBoost,
        is PlaybackUpdate.BoostReset,
        is PlaybackUpdate.MeasuredGain,
        is PlaybackUpdate.PlaybackPaused,
        is PlaybackUpdate.MarkComplete,
        is PlaybackUpdate.FinishedByParts,
        PlaybackUpdate.DiscardProgress,
        is PlaybackUpdate.DismissFinishedCard,
        is PlaybackUpdate.SettlePartsQuestion,
        is PlaybackUpdate.PutBack,
        -> toString()
    }

/** For a session that no car opens Continue Listening of. */
internal val unfollowedRecentBooks =
    object : RecentBooks {
        override fun observe(limit: Int): Flow<List<ContinueListeningBook>> = emptyFlow()
    }
