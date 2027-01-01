package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.dto.PreparePurpose
import com.calypsan.listenup.api.dto.PreparedPlayback as ContractPreparedPlayback
import com.calypsan.listenup.api.result.getOrNull
import com.calypsan.listenup.client.data.local.db.AudioFileEntity
import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.device.DeviceType
import com.calypsan.listenup.client.domain.model.DownloadOutcome
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.client.data.sync.SyncDomainHandler
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.PlaybackPreferences
import com.calypsan.listenup.client.domain.repository.PlaybackPrepareRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakePlaybackBandwidthCoordinator
import com.calypsan.listenup.client.test.fake.FakePlayer
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.ServerUrl
import com.calypsan.listenup.core.Timestamp
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import com.calypsan.listenup.api.BookService
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import dev.mokkery.mock
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/**
 * Verifies the DAO → PlaybackManager.prepareForPlayback contract.
 *
 * Seeds audio files directly into the junction; calls prepareForPlayback; asserts
 * the returned PrepareResult has the expected timeline shape (segment URLs,
 * durations, and order).
 *
 * No actual audio plays — this is a data-layer-to-PlaybackManager integration
 * test. The acceptance test for actual playback is a manual checkpoint on a
 * real device before push.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackManagerPrepareTest :
    FunSpec({
        suspend fun seedBookAndAudioFiles(db: ListenUpDatabase) {
            db.bookDao().upsert(
                BookEntity(
                    id = BookId("book-1"),
                    libraryId = LibraryId("test-library"),
                    folderId = FolderId("test-folder"),
                    title = "Test Book",
                    sortTitle = "Test Book",
                    subtitle = null,
                    coverHash = null,
                    totalDuration = 5_400_000L,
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
                    audioFile(index = 0, id = "af-0"),
                    audioFile(index = 1, id = "af-1"),
                    audioFile(index = 2, id = "af-2"),
                ],
            )
        }

        fun createPlaybackManager(
            db: ListenUpDatabase,
            scope: CoroutineScope,
            prepareRepository: PlaybackPrepareRepository = testPlaybackPrepareRepository("af-0", "af-1", "af-2"),
        ): PlaybackManager {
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
            everySuspend { downloadService.downloadBook(any()) } returns AppResult.Success(DownloadOutcome.AlreadyDownloaded)

            val playbackPreferences: PlaybackPreferences = mock()
            everySuspend { playbackPreferences.getDefaultPlaybackSpeed() } returns 1.0f
            everySuspend { playbackPreferences.getDefaultVolumeBoostDb() } returns 0.0f

            // ProgressTracker is a final class — use the shared helper from PlaybackManagerTestSupport.
            // prepareForPlayback reads positionRepository; defaultPositionRepository() stubs it to
            // return null (no saved position), exercising the fresh-playback path.
            val progressTracker = buildProgressTracker()

            val localPreferences: LocalPreferences = mock()
            every { localPreferences.autoRewindEnabled } returns MutableStateFlow(false)
            return PlaybackManagerImpl(
                preparer =
                    PlaybackPreparer(
                        serverConfig = serverConfig,
                        playbackPreferences = playbackPreferences,
                        bookDao = db.bookDao(),
                        audioFileDao = db.audioFileDao(),
                        chapterDao = db.chapterDao(),
                        imageStorage = imageStorage,
                        progressTracker = progressTracker,
                        partsOnRecord = NoPartsOnRecord,
                        tokenProvider = tokenProvider,
                        deviceContext = DeviceContext(type = DeviceType.Phone),
                        downloadService = downloadService,
                        prepareRepository = prepareRepository,
                        channel = RpcChannel.forTest(mock<BookService>()),
                        scope = scope,
                        bookSyncDomainHandler = mock<SyncDomainHandler<BookSyncPayload>>(),
                        localPreferences = localPreferences,
                    ),
                reporter =
                    PlaybackProgressReporter(
                        progressTracker,
                        recorder = null,
                        scope = scope,
                        localPreferences = localPreferences,
                    ),
                scope = scope,
                playbackBandwidthCoordinator = FakePlaybackBandwidthCoordinator(),
            )
        }

        test("prepareForPlayback builds timeline from junction rows in index order") {
            val db = createInMemoryTestDatabase()
            val scope = CoroutineScope(Job())
            try {
                runTest {
                    seedBookAndAudioFiles(db)

                    val playbackManager = createPlaybackManager(db, scope)

                    val result =
                        playbackManager
                            .prepareForPlayback(
                                BookId("book-1"),
                                start = PlaybackStart.Resume,
                            ).getOrNull()
                            .shouldNotBeNull()

                    withClue("timeline should have 3 segments") { result.timeline.files.size shouldBe 3 }
                    // Verify ordering: segments should be in index order (0, 1, 2)
                    result.timeline.files[0].audioFileId shouldBe "af-0"
                    result.timeline.files[1].audioFileId shouldBe "af-1"
                    result.timeline.files[2].audioFileId shouldBe "af-2"
                }
            } finally {
                db.closeAfterCancelling(scope)
            }
        }

        test("prepareForPlayback hands a start position through as the resume position") {
            val db = createInMemoryTestDatabase()
            val scope = CoroutineScope(Job())
            try {
                runTest {
                    seedBookAndAudioFiles(db)
                    val playbackManager = createPlaybackManager(db, scope)

                    val result =
                        playbackManager.prepareForPlayback(BookId("book-1"), start = PlaybackStart.At(1_234L)).getOrNull().shouldNotBeNull()

                    result.resumePositionMs shouldBe 1_234L
                }
            } finally {
                db.closeAfterCancelling(scope)
            }
        }

        // Android's media service cancels a start the listener has replaced and relies on this: the prepare that
        // was cut off must not put its book's timeline over the one that replaced it.
        test("a prepare cancelled as the server's answer arrives leaves the timeline alone") {
            val db = createInMemoryTestDatabase()
            val scope = CoroutineScope(Job())
            try {
                runTest {
                    seedBookAndAudioFiles(db)
                    val asked = CompletableDeferred<Unit>()
                    val answer = CompletableDeferred<Unit>()
                    val server = testPlaybackPrepareRepository("af-0", "af-1", "af-2")
                    val slowServer =
                        object : PlaybackPrepareRepository by server {
                            override suspend fun prepare(
                                bookId: BookId,
                                forceTranscode: Boolean,
                                purpose: PreparePurpose,
                            ): AppResult<ContractPreparedPlayback> {
                                asked.complete(Unit)
                                answer.await()
                                return server.prepare(bookId, forceTranscode, purpose)
                            }
                        }
                    val playbackManager = createPlaybackManager(db, scope, prepareRepository = slowServer)
                    val prepare = launch { val _ = playbackManager.prepareForPlayback(BookId("book-1"), PlaybackStart.Resume) }
                    asked.await()

                    answer.complete(Unit)
                    prepare.cancelAndJoin()

                    playbackManager.currentTimeline.value.shouldBeNull()
                }
            } finally {
                db.closeAfterCancelling(scope)
            }
        }

        test("startPlayback carries each file's hlsUrl into its AudioSegment — the last hop before the player") {
            val db = createInMemoryTestDatabase()
            try {
                runTest {
                    seedBookAndAudioFiles(db)

                    val managerScope = CoroutineScope(coroutineContext + Job())
                    val sut =
                        createPlaybackManager(
                            db,
                            scope = managerScope,
                            prepareRepository =
                                testPlaybackPrepareRepository(
                                    "af-0",
                                    "af-1",
                                    "af-2",
                                    hlsUrls = mapOf("af-0" to "/api/v1/hls/book-1/af-0/master.m3u8?sig=z"),
                                ),
                        )
                    val player = FakePlayer()

                    val prepareResult = sut.prepareForPlayback(BookId("book-1"), start = PlaybackStart.Resume).getOrNull()
                    checkNotNull(prepareResult) { "prepareForPlayback must succeed" }
                    sut.activateBook(BookId("book-1"))

                    sut.startPlayback(player = player, resumePositionMs = 0L, resumeSpeed = 1.0f)
                    advanceUntilIdle()

                    val loaded = player.calls.filterIsInstance<FakePlayer.Call.Load>().single()
                    // af-0 needed a transcode — its segment carries the server-prefixed HLS url.
                    loaded.segments[0].hlsUrl shouldBe "https://example.test/api/v1/hls/book-1/af-0/master.m3u8?sig=z"
                    // af-1 and af-2 did not — a refactor dropping the hlsUrl = file.hlsUrl hop in
                    // PlaybackManagerImpl.startPlayback would leave these null too, silently, which is
                    // exactly why af-0 above must be non-null.
                    loaded.segments[1].hlsUrl shouldBe null
                    loaded.segments[2].hlsUrl shouldBe null

                    managerScope.coroutineContext.job.cancelAndJoin()
                }
            } finally {
                db.close()
            }
        }
    })

private fun audioFile(
    index: Int,
    id: String,
): AudioFileEntity =
    AudioFileEntity(
        bookId = BookId("book-1"),
        index = index,
        id = id,
        filename = "chapter${index + 1}.m4b",
        format = "m4b",
        codec = "aac",
        duration = 1_800_000L,
        size = 45_000_000L,
    )
