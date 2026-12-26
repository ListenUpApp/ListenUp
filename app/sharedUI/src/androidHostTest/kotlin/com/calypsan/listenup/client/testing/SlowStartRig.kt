package com.calypsan.listenup.client.testing

import com.calypsan.listenup.core.error.ErrorBus
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.appfunctions.book
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.BookAvailability
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.domain.repository.DownloadRepository
import com.calypsan.listenup.client.domain.repository.InboxRepository
import com.calypsan.listenup.client.domain.repository.LoadedBookRepository
import com.calypsan.listenup.client.domain.repository.NetworkMonitor
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPreferences
import com.calypsan.listenup.client.domain.repository.Reachability
import com.calypsan.listenup.client.domain.repository.ServerReachability
import com.calypsan.listenup.client.playback.EngineLoad
import com.calypsan.listenup.client.playback.EnginePhase
import com.calypsan.listenup.client.playback.PlaybackStart
import com.calypsan.listenup.client.playback.PlaybackStarter
import com.calypsan.listenup.client.playback.PlayerEngine
import com.calypsan.listenup.client.playback.PlayerSession
import com.calypsan.listenup.client.playback.PlayingParts
import com.calypsan.listenup.client.playback.ServerConversion
import com.calypsan.listenup.client.playback.SleepTimerManager
import com.calypsan.listenup.core.BookId
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope

/** A real [PlayerSession] and [PlaybackStarter] over an engine whose loads end when a spec says so. */
internal class SlowStartRig(
    test: TestScope,
) {
    val engine = SlowEngine()
    val scope = CoroutineScope(StandardTestDispatcher(test.testScheduler))
    private val loadedId = MutableStateFlow<BookId?>(null)
    private val loadedBooks =
        mock<LoadedBookRepository>(MockMode.autoUnit) {
            every { observeLoadedBookId() } returns loadedId
            everySuspend { setLoaded(any()) } calls { [id: BookId] -> loadedId.value = id }
        }
    private val books =
        mock<BookRepository> {
            everySuspend { getBookListItem(any()) } calls { [id: String] -> book(id) }
            every { observeBookExists(any()) } returns flowOf(true)
            every { observeIsBookLive(any()) } returns flowOf(true)
            every { observeBookDurationMs(any()) } returns flowOf(10_000_000L)
            every { observeChapters(any()) } returns flowOf([])
        }
    private val inbox = mock<InboxRepository> { every { observeHeldBookIds() } returns flowOf(emptySet()) }

    val session =
        PlayerSession(
            engine = engine,
            loadedBooks = loadedBooks,
            bookRepository = books,
            downloadRepository =
                mock<DownloadRepository> {
                    every { observeBookStatus(any()) } returns flowOf(BookDownloadStatus.NotDownloaded("orbit"))
                },
            positionRepository = mock<PlaybackPositionRepository> { every { observe(any()) } returns flowOf(null) },
            availability = mock<BookAvailability> { every { observe(any()) } returns flowOf(playable) },
            inboxRepository = inbox,
            networkMonitor = mock<NetworkMonitor> { every { onlineFlow } returns MutableStateFlow(true) },
            serverReachability =
                mock<ServerReachability> {
                    every { state } returns MutableStateFlow(Reachability.Reachable)
                    every { regained } returns emptyFlow()
                },
            authSession = mock<AuthSession> { every { authState } returns MutableStateFlow(AuthState.Initializing) },
            sleepTimer = SleepTimerManager(scope = scope),
            parts = PlayingParts(),
            errorBus = ErrorBus(),
            playbackPreferences =
                mock<PlaybackPreferences> {
                    every { observeDefaultPlaybackSpeed() } returns flowOf(PlaybackPreferences.DEFAULT_PLAYBACK_SPEED)
                    every { observeDefaultVolumeBoostDb() } returns flowOf(PlaybackPreferences.DEFAULT_VOLUME_BOOST_DB)
                    every { observeDefaultSkipForwardSec() } returns
                        flowOf(PlaybackPreferences.DEFAULT_SKIP_FORWARD_SEC)
                    every { observeDefaultSkipBackwardSec() } returns
                        flowOf(PlaybackPreferences.DEFAULT_SKIP_BACKWARD_SEC)
                },
            offlineCopiesSupported = true,
            scope = scope,
        )

    /** The app's starter, on [session]. */
    val starter = PlaybackStarter(session, loadedBooks, mock(), books, inbox)

    fun close() = scope.cancel()

    private companion object {
        val playable =
            BookAvailability.State(
                downloadStatus = BookDownloadStatus.NotDownloaded("orbit"),
                isPlaybackAvailable = true,
                canPlay = true,
                canDownload = true,
                showServerWarning = false,
                isWaitingForWifi = false,
            )
    }
}

/** An engine whose loads end when [ready] completes, with [result]. */
internal class SlowEngine : PlayerEngine by IdlePlayerEngine {
    override val loadedBookId = MutableStateFlow<BookId?>(null)
    override val phase = MutableStateFlow(EnginePhase.IDLE)
    val ready = CompletableDeferred<Unit>()
    var result: AppResult<EngineLoad> = AppResult.Success(EngineLoad(ServerConversion.COVERED))
    var loading: BookId? = null

    override suspend fun load(
        bookId: BookId,
        start: PlaybackStart,
    ): AppResult<EngineLoad> {
        loading = bookId
        ready.await()
        if (result is AppResult.Success) {
            loadedBookId.value = bookId
            phase.value = EnginePhase.PLAYING
        }
        return result
    }
}
