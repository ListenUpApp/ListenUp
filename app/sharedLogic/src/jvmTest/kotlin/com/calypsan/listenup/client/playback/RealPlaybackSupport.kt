package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.BookService
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.client.data.local.db.AudioFileEntity
import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.sync.SyncDomainHandler
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.device.DeviceType
import com.calypsan.listenup.client.domain.model.DownloadOutcome
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.PlaybackPrepareRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.test.fake.FakePlaybackBandwidthCoordinator
import com.calypsan.listenup.client.test.fake.FakePlaybackPreferences
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.ServerUrl
import com.calypsan.listenup.core.Timestamp
import com.calypsan.listenup.core.currentEpochMilliseconds
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A two-hour book with one downloaded-or-streamable file, in [db]. */
internal suspend fun seedPlayableBook(
    db: ListenUpDatabase,
    bookId: BookId,
    fileId: String,
) {
    db.bookDao().upsert(
        BookEntity(
            id = bookId,
            libraryId = LibraryId("test-library"),
            folderId = FolderId("test-folder"),
            title = bookId.value,
            sortTitle = bookId.value,
            subtitle = null,
            coverHash = null,
            totalDuration = 7_200_000L,
            description = null,
            publishYear = null,
            publisher = null,
            language = null,
            isbn = null,
            asin = null,
            abridged = false,
            createdAt = Timestamp(1L),
            updatedAt = Timestamp(1L),
        ),
    )
    db.audioFileDao().upsertAll(
        [
            AudioFileEntity(
                bookId = bookId,
                index = 0,
                id = fileId,
                filename = "$fileId.m4b",
                format = "m4b",
                codec = "aac",
                duration = 7_200_000L,
                size = 1_000L,
            ),
        ],
    )
}

/** The real [PlaybackManagerImpl] and [PlaybackPreparer] over [db]; only the network and the disk are stood in for. */
internal fun realPlaybackManager(
    db: ListenUpDatabase,
    tracker: ProgressTracker,
    scope: CoroutineScope,
    persistTransitionsViaReporter: Boolean,
    prepareRepository: PlaybackPrepareRepository = testPlaybackPrepareRepository("af-a", "af-b", "af-c"),
    autoRewinds: Boolean = false,
    nowMillis: () -> Long = ::currentEpochMilliseconds,
    recorder: ListeningEventRecorder? = null,
    onReporter: (PlaybackProgressReporter) -> Unit = {},
): PlaybackManagerImpl {
    val tokenProvider: AudioTokenProvider = mock()
    everySuspend { tokenProvider.prepareForPlayback() } returns Unit
    val serverConfig: ServerConfig = mock()
    everySuspend { serverConfig.getActiveUrl() } returns ServerUrl("https://example.test")
    val imageStorage: ImageStorage = mock()
    every { imageStorage.exists(any()) } returns false
    val downloadService: DownloadService = mock()
    every { downloadService.supportsDownloads } returns true
    everySuspend { downloadService.getLocalPath(any()) } returns null
    everySuspend { downloadService.getLocalPaths(any()) } returns emptyMap()
    everySuspend { downloadService.wasExplicitlyDeleted(any()) } returns false
    everySuspend { downloadService.downloadBook(any()) } returns
        AppResult.Success(DownloadOutcome.AlreadyDownloaded)
    val localPreferences: LocalPreferences = mock()
    every { localPreferences.autoRewindEnabled } returns MutableStateFlow(autoRewinds)
    return PlaybackManagerImpl(
        preparer =
            PlaybackPreparer(
                serverConfig = serverConfig,
                playbackPreferences = FakePlaybackPreferences(),
                bookDao = db.bookDao(),
                audioFileDao = db.audioFileDao(),
                chapterDao = db.chapterDao(),
                imageStorage = imageStorage,
                progressTracker = tracker,
                partsOnRecord = realPartsOnRecord(db),
                tokenProvider = tokenProvider,
                deviceContext = DeviceContext(type = DeviceType.Phone),
                downloadService = downloadService,
                prepareRepository = prepareRepository,
                channel = RpcChannel.forTest(mock<BookService>()),
                scope = scope,
                bookSyncDomainHandler = mock<SyncDomainHandler<BookSyncPayload>>(),
                localPreferences = localPreferences,
                nowMillis = nowMillis,
            ),
        reporter =
            PlaybackProgressReporter(
                tracker,
                recorder = recorder,
                scope = scope,
                localPreferences = localPreferences,
                nowMillis = nowMillis,
            ).also(onReporter),
        scope = scope,
        playbackBandwidthCoordinator = FakePlaybackBandwidthCoordinator(),
        persistTransitionsViaReporter = persistTransitionsViaReporter,
    )
}

/** The browser's controller shape (`WebPlaybackController`): the manager starts the [AudioPlayer] itself. */
internal class AudioPlayerController(
    private val player: AudioPlayer,
    private val manager: PlaybackManager,
) : PlaybackController {
    override val ready: StateFlow<Boolean> = MutableStateFlow(true)

    override fun acquire() = Unit

    override fun releasePlayer() = Unit

    override fun play() = player.play()

    override fun pause() = player.pause()

    override fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    override fun setPlaybackSpeed(speed: Float) = player.setSpeed(speed)

    override fun stop() = player.pause()

    override fun setVolume(volume: Float) = Unit

    override suspend fun setMediaQueue(
        items: List<PlaybackMediaItem>,
        startPositionMs: Long,
    ) = Unit

    override suspend fun startPlayback(prepareResult: PlaybackManager.PrepareResult) {
        manager.startPlayback(player, prepareResult.resumePositionMs, prepareResult.resumeSpeed)
    }
}
