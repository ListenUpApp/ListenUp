package com.calypsan.listenup.client.playback

import com.calypsan.listenup.api.dto.auth.DeviceInfo
import com.calypsan.listenup.api.result.getOrNull
import com.calypsan.listenup.api.dto.PreparePurpose
import com.calypsan.listenup.api.dto.CodecCapability
import com.calypsan.listenup.api.PlaybackService
import com.calypsan.listenup.api.dto.PreparedAudioFile
import com.calypsan.listenup.api.dto.PreparedPlayback as ContractPreparedPlayback
import com.calypsan.listenup.api.dto.RecordListeningEventRequest
import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.dto.RecordPositionResult
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.error.InternalError
import com.calypsan.listenup.api.error.PlaybackError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.api.sync.ListeningEventSyncPayload
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import com.calypsan.listenup.client.data.local.db.AudioFileEntity
import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.client.data.local.db.ChapterEntity
import com.calypsan.listenup.client.data.local.db.CollectionBookEntity
import com.calypsan.listenup.client.data.local.db.CollectionEntity
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.PlaybackPositionEntity
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.data.repository.PlaybackPositionRepositoryImpl
import com.calypsan.listenup.client.data.sync.PendingOperationQueue
import com.calypsan.listenup.api.BookService
import com.calypsan.listenup.client.data.remote.RpcChannel
import com.calypsan.listenup.client.data.remote.forTest
import com.calypsan.listenup.client.data.repository.PartMarksAtFinish
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.device.DeviceType
import com.calypsan.listenup.client.domain.model.DownloadOutcome
import com.calypsan.listenup.client.domain.model.PlaybackPosition
import com.calypsan.listenup.client.data.sync.SyncDomainHandler
import com.calypsan.listenup.client.domain.repository.ImageStorage
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPreferences
import com.calypsan.listenup.client.domain.repository.PlaybackPrepareRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.test.db.closeAfterCancelling
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.client.test.fake.FakeAuthSession
import com.calypsan.listenup.client.test.fake.FakePlaybackPositionRepository
import com.calypsan.listenup.client.test.fake.FakeServerSupport
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ChapterId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.ServerUrl
import com.calypsan.listenup.core.Timestamp
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldEndWith
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/**
 * Unit-integration tests for [PlaybackPreparer]'s offline-first / streaming-URL strategy.
 *
 * Covers the three critical paths:
 * 1. Fully downloaded → [PlaybackService.prepare] is never called; local paths are set.
 * 2. Streaming → prepare called exactly once; signed URLs are absolute and well-formed.
 * 3. Not downloaded + prepare fails → [PlaybackPreparer.prepare] returns null.
 */
class PlaybackPreparerTest :
    FunSpec({

        val db: ListenUpDatabase = createInMemoryTestDatabase()
        val scope = CoroutineScope(Job())

        afterSpec { db.closeAfterCancelling(scope) }

        // ── shared constants ───────────────────────────────────────────────────────────

        val bookId = BookId("book-prep-1")
        val serverUrl = "https://server.test"
        val audioFile1 = "af-prep-1"
        val audioFile2 = "af-prep-2"

        // ── seed helpers ───────────────────────────────────────────────────────────────

        suspend fun seedBookAndAudioFiles(normalizationGainDb: Float? = null) {
            db.bookDao().upsert(
                BookEntity(
                    id = bookId,
                    libraryId = LibraryId("lib-1"),
                    folderId = FolderId("folder-1"),
                    title = "Prepare Test Book",
                    sortTitle = "Prepare Test Book",
                    subtitle = null,
                    coverHash = "cover-hash-prep",
                    totalDuration = 3_000L,
                    description = null,
                    publishYear = null,
                    publisher = null,
                    language = null,
                    isbn = null,
                    asin = null,
                    abridged = false,
                    normalizationGainDb = normalizationGainDb,
                    createdAt = Timestamp(1L),
                    updatedAt = Timestamp(1L),
                ),
            )
            db.audioFileDao().upsertAll(
                [
                    AudioFileEntity(
                        bookId = bookId,
                        index = 0,
                        id = audioFile1,
                        filename = "01.mp3",
                        format = "mp3",
                        codec = "mp3",
                        duration = 1_000L,
                        size = 1_000L,
                    ),
                    AudioFileEntity(
                        bookId = bookId,
                        index = 1,
                        id = audioFile2,
                        filename = "02.mp3",
                        format = "mp3",
                        codec = "mp3",
                        duration = 2_000L,
                        size = 2_000L,
                    ),
                ],
            )
        }

        // Seed book + audio-file rows before every test so each test is fully
        // self-contained and execution order has no effect on correctness.
        beforeTest {
            db.audioFileDao().deleteForBook(bookId.value)
            db.bookDao().deleteById(bookId)
            seedBookAndAudioFiles()
        }

        // ── fake factory builder ───────────────────────────────────────────────────────

        // autoRewindEnabled defaults OFF so the resume-merge tests above assert the raw resolved
        // position; the auto-rewind tests opt in explicitly. Production defaults it ON.
        fun nothingDownloaded(): DownloadService {
            val downloadService: DownloadService = mock()
            every { downloadService.supportsDownloads } returns true
            everySuspend { downloadService.getLocalPath(any()) } returns null
            everySuspend { downloadService.getLocalPaths(any()) } returns emptyMap()
            everySuspend { downloadService.wasExplicitlyDeleted(any()) } returns false
            everySuspend { downloadService.downloadBook(any()) } returns
                AppResult.Success(DownloadOutcome.AlreadyDownloaded)
            return downloadService
        }

        fun buildPreparer(
            downloadService: DownloadService,
            prepareRepository: PlaybackPrepareRepository,
            progressTracker: ProgressTracker = buildProgressTracker(),
            autoRewindEnabled: Boolean = false,
            nowMillis: () -> Long = { 1_000_000_000_000L },
            defaultBoostDb: Float = 0f,
        ): PlaybackPreparer {
            val localPreferences: LocalPreferences = mock()
            every { localPreferences.autoRewindEnabled } returns MutableStateFlow(autoRewindEnabled)

            val tokenProvider: AudioTokenProvider = mock()
            everySuspend { tokenProvider.prepareForPlayback() } returns Unit

            val serverConfig: ServerConfig = mock()
            everySuspend { serverConfig.getActiveUrl() } returns ServerUrl(serverUrl)

            val imageStorage: ImageStorage = mock()
            every { imageStorage.exists(any()) } returns false

            val playbackPreferences: PlaybackPreferences = mock()
            everySuspend { playbackPreferences.getDefaultPlaybackSpeed() } returns 1.0f
            everySuspend { playbackPreferences.getDefaultVolumeBoostDb() } returns defaultBoostDb

            return PlaybackPreparer(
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
                nowMillis = nowMillis,
            )
        }

        // Builds a ProgressTracker whose getResumePosition() returns [local], modelling a
        // stale (or fresh) local Room row at resume time.
        fun trackerWithLocalPosition(local: PlaybackPosition?): ProgressTracker {
            val repo: PlaybackPositionRepository = mock()
            everySuspend { repo.savePlaybackState(any(), any()) } returns AppResult.Success(Unit)
            everySuspend { repo.get(any<BookId>()) } returns AppResult.Success(local)
            return buildProgressTracker(positionRepository = repo)
        }

        // A streaming-path download service: no file has a local path, so prepare() is called
        // and its server-authoritative resumePosition participates in the merge.
        fun streamingDownloadService(): DownloadService {
            val downloadService: DownloadService = mock()
            every { downloadService.supportsDownloads } returns true
            everySuspend { downloadService.getLocalPath(any()) } returns null
            everySuspend { downloadService.getLocalPaths(any()) } returns emptyMap()
            everySuspend { downloadService.wasExplicitlyDeleted(any()) } returns false
            everySuspend { downloadService.downloadBook(any()) } returns
                AppResult.Success(DownloadOutcome.AlreadyDownloaded)
            return downloadService
        }

        // Wraps a server resumePosition into a Success(PreparedPlayback) with the two seeded files.
        fun preparedWith(resumePosition: PlaybackPositionSyncPayload?): PlaybackPrepareRepository =
            FakePlaybackPrepareRepository(
                FakePlaybackService(
                    prepareResult =
                        AppResult.Success(
                            ContractPreparedPlayback(
                                bookId = bookId.value,
                                audioFiles =
                                    [
                                        PreparedAudioFile(audioFile1, 0, "/api/v1/audio/x/$audioFile1?sig=a", "mp3", 1_000L, 1_000L),
                                        PreparedAudioFile(audioFile2, 1, "/api/v1/audio/x/$audioFile2?sig=b", "mp3", 2_000L, 2_000L),
                                    ],
                                resumePosition = resumePosition,
                            ),
                        ),
                ),
            )

        // A fully-downloaded service: every file has a local path → prepare() is skipped and the
        // authoritative position must instead come from the best-effort getPosition() call (B8).
        fun downloadedDownloadService(): DownloadService {
            val downloadService: DownloadService = mock()
            every { downloadService.supportsDownloads } returns true
            everySuspend { downloadService.getLocalPath(audioFile1) } returns "/local/af-prep-1.mp3"
            everySuspend { downloadService.getLocalPath(audioFile2) } returns "/local/af-prep-2.mp3"
            everySuspend { downloadService.getLocalPaths(any()) } returns
                mapOf(audioFile1 to "/local/af-prep-1.mp3", audioFile2 to "/local/af-prep-2.mp3")
            everySuspend { downloadService.wasExplicitlyDeleted(any()) } returns false
            everySuspend { downloadService.downloadBook(any()) } returns
                AppResult.Success(DownloadOutcome.AlreadyDownloaded)
            return downloadService
        }

        // Builds a prepare repository whose getPosition() returns [result]; prepare() would fail if
        // called — which it must NOT be on the fully-downloaded path.
        fun downloadedWithServerPosition(
            result: AppResult<PlaybackPositionSyncPayload?>,
        ): Pair<PlaybackPrepareRepository, FakePlaybackService> {
            val svc = FakePlaybackService(prepareResult = stubFailure, getPositionResult = result)
            return FakePlaybackPrepareRepository(svc) to svc
        }

        // ── resume-position merge (server-authoritative newer-wins) ─────────────────────

        // Concrete epoch anchors. 4:30:00 = 16_200_000ms, 6:00:00 = 21_600_000ms.
        val baseTime = 1_000_000_000_000L
        val laterTime = baseTime + 3_600_000L // +1h
        val pos430 = 16_200_000L
        val pos600 = 21_600_000L

        fun localPosition(
            positionMs: Long,
            lastPlayedAtMs: Long,
            isFinished: Boolean = false,
            volumeBoostDb: Float = 0f,
            hasCustomBoost: Boolean = false,
            measuredGainDb: Float? = null,
        ): PlaybackPosition =
            PlaybackPosition(
                bookId = bookId.value,
                positionMs = positionMs,
                playbackSpeed = 1.0f,
                hasCustomSpeed = false,
                volumeBoostDb = volumeBoostDb,
                hasCustomBoost = hasCustomBoost,
                measuredGainDb = measuredGainDb,
                updatedAtMs = lastPlayedAtMs,
                syncedAtMs = null,
                lastPlayedAtMs = lastPlayedAtMs,
                isFinished = isFinished,
            )

        fun serverPosition(
            positionMs: Long,
            lastPlayedAt: Long,
            finished: Boolean = false,
        ): PlaybackPositionSyncPayload =
            PlaybackPositionSyncPayload(
                id = "pos-server",
                bookId = bookId.value,
                positionMs = positionMs,
                lastPlayedAt = lastPlayedAt,
                finished = finished,
                playbackSpeed = 1.0f,
                currentChapterId = null,
                revision = 1L,
                updatedAt = lastPlayedAt,
                createdAt = baseTime,
                deletedAt = null,
            )

        test("the player gets each chapter with the part and the book it opens, so it numbers them as the book page does") {
            runTest {
                db.chapterDao().upsertAll(
                    [
                        ChapterEntity(ChapterId("c1"), bookId, "Part One", 1_000L, 0L, partTitle = "Part One", bookTitle = "Tides"),
                        ChapterEntity(ChapterId("c2"), bookId, "Harbour", 2_000L, 1_000L),
                    ],
                )

                val prepared =
                    buildPreparer(streamingDownloadService(), preparedWith(null))
                        .prepare(bookId, start = PlaybackStart.Resume)
                        .getOrNull()
                        .shouldNotBeNull()

                prepared.chapters.map { Triple(it.title, it.partTitle, it.bookTitle) } shouldBe
                    [Triple("Part One", "Part One", "Tides"), Triple("Harbour", null, null)]
                db.chapterDao().deleteChaptersForBook(bookId)
            }
        }

        test("server position is newer — prepared resume resolves to the server position, not the stale local row") {
            runTest {
                // Device B: local Room row is stale (4:30:00 @ baseTime); the server's prepare()
                // carries the authoritative newer position (6:00:00 @ +1h) from device A.
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(serverPosition(pos600, laterTime)),
                        progressTracker = trackerWithLocalPosition(localPosition(pos430, baseTime)),
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                // Pre-fix this is 16_200_000 (the stale local row) — the crown-jewel data-loss bug.
                result.resumePositionMs shouldBe pos600
            }
        }

        test("local position is newer — prepared resume resolves to the local row, not the stale server position") {
            runTest {
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(serverPosition(pos430, baseTime)),
                        progressTracker = trackerWithLocalPosition(localPosition(pos600, laterTime)),
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                result.resumePositionMs shouldBe pos600
            }
        }

        test("winning position is finished — resume starts at 0 for re-read") {
            runTest {
                // Server wins (newer) AND is finished → re-read from the beginning.
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(serverPosition(pos600, laterTime, finished = true)),
                        progressTracker = trackerWithLocalPosition(localPosition(pos430, baseTime)),
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                result.resumePositionMs shouldBe 0L
            }
        }

        test("a drop in the credits, which finishes the book, recovers at its end: it neither starts over nor loses its finish") {
            runTest {
                val positions =
                    FakePlaybackPositionRepository(
                        initialPositions = mapOf(bookId.value to localPosition(pos600, baseTime, isFinished = true)),
                        nowMs = { laterTime },
                    )
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker = tracker,
                        autoRewindEnabled = false,
                    )

                val prepared = preparer.prepare(bookId, start = PlaybackStart.GoOn).getOrNull().shouldNotBeNull()

                prepared.resumePositionMs shouldBe prepared.timeline.totalDurationMs - 1
                positions.get(bookId).getOrNull()?.isFinished shouldBe true
            }
        }

        test("a re-listen of a finished book resumes where the listener got to, not from the start again") {
            runTest {
                // Play a finished book: it starts at 0 for the re-listen. Listen to 40%, stop, play
                // again — the second open must resume at 40%. Before the fix the finished flag was
                // never cleared, so every open took the re-read branch and restarted at 0 forever.
                val positions =
                    FakePlaybackPositionRepository(
                        initialPositions = mapOf(bookId.value to localPosition(pos600, baseTime, isFinished = true)),
                        nowMs = { laterTime },
                    )
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker = tracker,
                        autoRewindEnabled = false,
                    )

                preparer
                    .prepare(bookId, start = PlaybackStart.Resume)
                    .getOrNull()
                    .shouldNotBeNull()
                    .resumePositionMs shouldBe 0L
                tracker.onPlaybackPaused(bookId, positionMs = pos430, speed = 1.0f, durationMs = 2 * pos600)
                advanceUntilIdle()

                preparer
                    .prepare(bookId, start = PlaybackStart.Resume)
                    .getOrNull()
                    .shouldNotBeNull()
                    .resumePositionMs shouldBe pos430
            }
        }

        test("a re-listen started from the chapter list, without reopening the book, resumes where it stopped") {
            runTest {
                // The book plays to its end and is marked finished while still loaded. The listener
                // taps chapter 1: the player seeks and plays on, with no prepare — so the preparer's
                // re-listen never ran. 70 s in they pause, the process dies, and the next open must
                // resume at 70 s. Before the fix the flag survived and the open restarted at 0.
                val durationMs = 2 * pos600
                val positions =
                    FakePlaybackPositionRepository(
                        initialPositions = mapOf(bookId.value to localPosition(durationMs, baseTime, isFinished = true)),
                        nowMs = { laterTime },
                    )
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker = tracker,
                        autoRewindEnabled = false,
                    )

                tracker.onPlaybackStarted(bookId, positionMs = 0L, speed = 1.0f, durationMs = durationMs)
                advanceUntilIdle()
                tracker.onPlaybackPaused(bookId, positionMs = 70_102L, speed = 1.0f, durationMs = durationMs)
                advanceUntilIdle()

                preparer
                    .prepare(bookId, start = PlaybackStart.Resume)
                    .getOrNull()
                    .shouldNotBeNull()
                    .resumePositionMs shouldBe 70_102L
            }
        }

        // ── auto-rewind on resume ──────────────────────────────────────────────────────

        test("returning after a long gap rewinds the start position") {
            runTest {
                // Away for two days: the ladder's top rung replays 30s so the listener can
                // re-establish the scene instead of landing mid-sentence.
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker = trackerWithLocalPosition(localPosition(pos600, baseTime)),
                        autoRewindEnabled = true,
                        nowMillis = { baseTime + 2 * 86_400_000L },
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                result.resumePositionMs shouldBe pos600 - 30_000L
            }
        }

        test("resuming immediately does not rewind") {
            runTest {
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker = trackerWithLocalPosition(localPosition(pos600, baseTime)),
                        autoRewindEnabled = true,
                        nowMillis = { baseTime + 5_000L },
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                result.resumePositionMs shouldBe pos600
            }
        }

        test("auto-rewind disabled leaves the resume position untouched") {
            runTest {
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker = trackerWithLocalPosition(localPosition(pos600, baseTime)),
                        autoRewindEnabled = false,
                        nowMillis = { baseTime + 2 * 86_400_000L },
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                result.resumePositionMs shouldBe pos600
            }
        }

        test("rewind near the start of a book clamps at zero rather than going negative") {
            runTest {
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker = trackerWithLocalPosition(localPosition(2_000L, baseTime)),
                        autoRewindEnabled = true,
                        nowMillis = { baseTime + 2 * 86_400_000L },
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                result.resumePositionMs shouldBe 0L
            }
        }

        test("a finished book still restarts at zero and is not rewound below it") {
            runTest {
                // Finished wins the re-read branch (start at 0); auto-rewind must not turn that
                // into a negative seek or reintroduce a position.
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker =
                            trackerWithLocalPosition(localPosition(pos600, baseTime, isFinished = true)),
                        autoRewindEnabled = true,
                        nowMillis = { baseTime + 2 * 86_400_000L },
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                result.resumePositionMs shouldBe 0L
            }
        }

        test("the rewind is a start offset only — the stored position is never walked backwards") {
            runTest {
                // Repeated open/close must not creep. The preparer reports a rewound START, but the
                // persisted row it read stays where the listener actually stopped, so preparing
                // twice from the same row yields the same offset rather than compounding.
                val tracker = trackerWithLocalPosition(localPosition(pos600, baseTime))
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker = tracker,
                        autoRewindEnabled = true,
                        nowMillis = { baseTime + 2 * 86_400_000L },
                    )

                val first = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()
                val second = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                first.shouldNotBeNull()
                second.shouldNotBeNull()
                first.resumePositionMs shouldBe pos600 - 30_000L
                second.resumePositionMs shouldBe pos600 - 30_000L
            }
        }

        // ── what a play the process dies inside leaves behind ───────────────────────────
        //
        // Starting playback saves at once (so a never-played book reaches Continue Listening). On Android
        // the next save is the periodic tick or a pause; a force-stop, crash or OEM kill before either
        // leaves only that start save behind. These run the real repository on Room, two hours after the
        // last listen (the 15 s rung), in a six-hour book saved at the two-hour mark.

        val hour = 3_600_000L

        /** A [ProgressTracker] and [PlaybackPreparer] over the real position repository, for a death after a start. */
        class DeathAfterStart(
            val tracker: ProgressTracker,
            val trackerJob: Job,
            val preparer: PlaybackPreparer,
        ) {
            suspend fun prepare(start: PlaybackStart): PreparedPlayback =
                preparer.prepare(bookId, start = start).getOrNull().shouldNotBeNull()

            /** Playback starts where [prepared] says, and the start save lands; then the process dies. */
            suspend fun startThenDie(prepared: PreparedPlayback) {
                tracker.onPlaybackStarted(bookId, prepared.resumePositionMs, speed = 1.0f, durationMs = 0L)
                trackerJob.children.forEach { it.join() }
            }

            suspend fun storedPositionMs(): Long =
                db
                    .playbackPositionDao()
                    .get(bookId)
                    .shouldNotBeNull()
                    .positionMs
        }

        suspend fun deathAfterStart(): DeathAfterStart {
            db.audioFileDao().upsertAll(
                [
                    AudioFileEntity(
                        bookId = bookId,
                        index = 0,
                        id = audioFile1,
                        filename = "01.mp3",
                        format = "mp3",
                        codec = "mp3",
                        duration = 3 * hour,
                        size = 1_000L,
                    ),
                    AudioFileEntity(
                        bookId = bookId,
                        index = 1,
                        id = audioFile2,
                        filename = "02.mp3",
                        format = "mp3",
                        codec = "mp3",
                        duration = 3 * hour,
                        size = 2_000L,
                    ),
                ],
            )
            db.playbackPositionDao().delete(bookId)
            db.playbackPositionDao().save(
                PlaybackPositionEntity(
                    bookId = bookId,
                    positionMs = 2 * hour,
                    playbackSpeed = 1.0f,
                    hasCustomSpeed = false,
                    updatedAt = baseTime,
                    syncedAt = baseTime,
                    lastPlayedAt = baseTime,
                    isFinished = false,
                    finishedAt = null,
                    startedAt = baseTime,
                ),
            )
            val repository =
                PlaybackPositionRepositoryImpl(
                    dao = db.playbackPositionDao(),
                    partMarks = PartMarksAtFinish(db.readingOrderPartMarkDao(), db.bookDao()),
                    transactionRunner = RoomTransactionRunner(db),
                    pendingQueue =
                        PendingOperationQueue(
                            dao = db.pendingOperationV2Dao(),
                            sender = { AppResult.Success(Unit) },
                        ),
                    authSession = FakeAuthSession(userId = "u1"),
                    serverSupport = FakeServerSupport(),
                    deviceInfo = { DeviceInfo(deviceName = "Test phone") },
                )
            val trackerJob = Job()
            val tracker = buildProgressTracker(scope = CoroutineScope(trackerJob), positionRepository = repository)
            val sixHours =
                FakePlaybackPrepareRepository(
                    FakePlaybackService(
                        prepareResult =
                            AppResult.Success(
                                ContractPreparedPlayback(
                                    bookId = bookId.value,
                                    audioFiles =
                                        [
                                            PreparedAudioFile(audioFile1, 0, "/api/v1/audio/x/$audioFile1?sig=a", "mp3", 3 * hour, 1_000L),
                                            PreparedAudioFile(audioFile2, 1, "/api/v1/audio/x/$audioFile2?sig=b", "mp3", 3 * hour, 2_000L),
                                        ],
                                    resumePosition = null,
                                ),
                            ),
                    ),
                )
            val preparer =
                buildPreparer(
                    downloadService = streamingDownloadService(),
                    prepareRepository = sixHours,
                    progressTracker = tracker,
                    autoRewindEnabled = true,
                    nowMillis = { baseTime + 2 * hour },
                )
            return DeathAfterStart(tracker, trackerJob, preparer)
        }

        test("a resume the process dies inside does not walk the next resume backwards") {
            runTest {
                val rig = deathAfterStart()

                val first = rig.prepare(PlaybackStart.Resume)
                rig.startThenDie(first)
                val second = rig.prepare(PlaybackStart.Resume)

                // The rewind is a start offset: the saved place stays where the listener got to.
                first.resumePositionMs shouldBe 2 * hour - 15_000L
                rig.storedPositionMs() shouldBe 2 * hour
                second.resumePositionMs shouldBe first.resumePositionMs
            }
        }

        test("an earlier chapter the listener picked is saved at the start, so a death does not lose it") {
            runTest {
                val rig = deathAfterStart()

                rig.startThenDie(rig.prepare(PlaybackStart.At(hour)))

                rig.storedPositionMs() shouldBe hour
                rig.prepare(PlaybackStart.Resume).resumePositionMs shouldBe hour - 15_000L
            }
        }

        test("a chapter picked after a rewound resume has loaded, before Play, is saved at the start") {
            runTest {
                val rig = deathAfterStart()
                val resumed = rig.prepare(PlaybackStart.Resume)

                // The book is loaded at its rewound start; the listener taps an earlier chapter, the
                // player seeks there with no prepare, and then plays.
                rig.startThenDie(resumed.copy(resumePositionMs = hour))

                rig.storedPositionMs() shouldBe hour
            }
        }

        test("a skip back before Play is saved at the start, so a death does not lose it") {
            runTest {
                val rig = deathAfterStart()

                rig.startThenDie(rig.prepare(PlaybackStart.Moved([PlaybackMove.Skip(-30_000L)])))

                rig.storedPositionMs() shouldBe 2 * hour - 30_000L
            }
        }

        test("Start over on a book in progress, then a death, starts from the beginning with no rewind") {
            runTest {
                val rig = deathAfterStart()
                // Book detail's Start over: the row goes to 0 and the listener presses Play.
                rig.tracker.startRelisten(bookId, positionMs = 0L)

                rig.startThenDie(rig.prepare(PlaybackStart.Resume))

                rig.storedPositionMs() shouldBe 0L
                rig.prepare(PlaybackStart.Resume).resumePositionMs shouldBe 0L
            }
        }

        test("server resume position is null — falls back to the local row unchanged") {
            runTest {
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker = trackerWithLocalPosition(localPosition(pos430, baseTime)),
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                result.resumePositionMs shouldBe pos430
            }
        }

        // ── B8: fully-downloaded path also reconciles the server-authoritative position ──

        test("fully downloaded — server getPosition is newer, resume uses it (B8 offline clobber fix)") {
            runTest {
                // Phone has the book downloaded and a stale local row (4:30 @ base); the server has
                // the tablet's newer progress (6:00 @ +1h). prepare() is skipped (downloaded), so the
                // authoritative position must arrive via getPosition() and win the merge.
                val [prepareRepo, svc] =
                    downloadedWithServerPosition(AppResult.Success(serverPosition(pos600, laterTime)))
                val preparer =
                    buildPreparer(
                        downloadService = downloadedDownloadService(),
                        prepareRepository = prepareRepo,
                        progressTracker = trackerWithLocalPosition(localPosition(pos430, baseTime)),
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                svc.prepareCallCount shouldBe 0 // offline-first: never touches prepare() when downloaded
                svc.getPositionCallCount shouldBe 1 // ...but DOES fetch the authoritative position
                // Pre-fix: resolves to the stale local 4:30 and clobbers the tablet — the F1 gap for downloads.
                result.resumePositionMs shouldBe pos600
            }
        }

        test("fully downloaded — getPosition fails offline, resume falls back to the local row") {
            runTest {
                val [prepareRepo, svc] = downloadedWithServerPosition(stubFailure)
                val preparer =
                    buildPreparer(
                        downloadService = downloadedDownloadService(),
                        prepareRepository = prepareRepo,
                        progressTracker = trackerWithLocalPosition(localPosition(pos430, baseTime)),
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                svc.prepareCallCount shouldBe 0
                // getPosition failed (offline) → never-stranded: resume resolves from Room, unchanged.
                result.resumePositionMs shouldBe pos430
            }
        }

        // ── volume-boost resolution (mirrors resumeSpeed's per-book vs. global shape) ───

        test("prepare resolves custom boost when hasCustomBoost is set") {
            runTest {
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker =
                            trackerWithLocalPosition(
                                localPosition(pos600, baseTime, volumeBoostDb = 6f, hasCustomBoost = true),
                            ),
                        defaultBoostDb = 3f,
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                result.resumeBoostDb shouldBe 6f
            }
        }

        test("prepare falls back to the default boost when no custom boost") {
            runTest {
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker =
                            trackerWithLocalPosition(
                                localPosition(pos600, baseTime, volumeBoostDb = 6f, hasCustomBoost = false),
                            ),
                        defaultBoostDb = 3f,
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                result.resumeBoostDb shouldBe 3f
            }
        }

        test("prepare carries measured and tag gain for the effective-gain fallback chain") {
            runTest {
                seedBookAndAudioFiles(normalizationGainDb = -2.5f)
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker =
                            trackerWithLocalPosition(localPosition(pos600, baseTime, measuredGainDb = -1.5f)),
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                result.measuredGainDb shouldBe -1.5f
                result.normalizationGainDb shouldBe -2.5f
            }
        }

        test("prepare carries null measured and tag gain when neither is set") {
            runTest {
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker = trackerWithLocalPosition(localPosition(pos600, baseTime)),
                    )

                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                result.measuredGainDb.shouldBeNull()
                result.normalizationGainDb.shouldBeNull()
            }
        }

        // ── test 1: fully downloaded ───────────────────────────────────────────────────

        test("fully downloaded — prepare() is never called; local paths are set") {
            runTest {
                val fakePlaybackService =
                    FakePlaybackService(
                        prepareResult =
                            AppResult.Success(
                                ContractPreparedPlayback(
                                    bookId = bookId.value,
                                    audioFiles =
                                        [
                                            PreparedAudioFile(
                                                audioFile1,
                                                0,
                                                "/api/v1/audio/book-prep-1/$audioFile1?sig=x",
                                                "mp3",
                                                1_000L,
                                                1_000L,
                                            ),
                                            PreparedAudioFile(
                                                audioFile2,
                                                1,
                                                "/api/v1/audio/book-prep-1/$audioFile2?sig=y",
                                                "mp3",
                                                2_000L,
                                                2_000L,
                                            ),
                                        ],
                                    resumePosition = null,
                                ),
                            ),
                    )
                val fakeFactory = FakePlaybackPrepareRepository(fakePlaybackService)

                val downloadService: DownloadService = mock()
                every { downloadService.supportsDownloads } returns true
                everySuspend { downloadService.getLocalPath(audioFile1) } returns "/local/af-prep-1.mp3"
                everySuspend { downloadService.getLocalPath(audioFile2) } returns "/local/af-prep-2.mp3"
                everySuspend { downloadService.getLocalPaths(any()) } returns
                    mapOf(audioFile1 to "/local/af-prep-1.mp3", audioFile2 to "/local/af-prep-2.mp3")
                everySuspend { downloadService.wasExplicitlyDeleted(any()) } returns false
                everySuspend { downloadService.downloadBook(any()) } returns
                    AppResult
                        .Success(DownloadOutcome.AlreadyDownloaded)

                val preparer = buildPreparer(downloadService, fakeFactory)
                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                fakePlaybackService.prepareCallCount shouldBe 0

                // The prepared value carries the book's content hash so the player surfaces
                // (mini player, now-playing, full screen) content-address the cover and refresh
                // it after a re-scrape instead of serving the stale id-stable local file.
                result.coverHash shouldBe "cover-hash-prep"

                result.timeline.files[0].localPath shouldBe "/local/af-prep-1.mp3"
                result.timeline.files[1].localPath shouldBe "/local/af-prep-2.mp3"
                // Streaming URL is empty when fully downloaded
                result.timeline.files[0].streamingUrl shouldBe ""
                result.timeline.files[1].streamingUrl shouldBe ""
            }
        }

        // ── B3: partial download, offline — downloaded files still play (never-stranded) ──

        test("partial download offline — prepare() fails but downloaded files still play") {
            runTest {
                // prepare() fails (offline / dead socket) and only file 1 is downloaded.
                val fakePlaybackService =
                    FakePlaybackService(
                        prepareResult = AppResult.Failure(InternalError(debugInfo = "offline")),
                    )
                val fakeFactory = FakePlaybackPrepareRepository(fakePlaybackService)

                val downloadService: DownloadService = mock()
                every { downloadService.supportsDownloads } returns true
                everySuspend { downloadService.getLocalPath(audioFile1) } returns "/local/af-prep-1.mp3"
                everySuspend { downloadService.getLocalPath(audioFile2) } returns null // missing
                everySuspend { downloadService.getLocalPaths(any()) } returns
                    mapOf(audioFile1 to "/local/af-prep-1.mp3") // audioFile2 missing — sparse map
                everySuspend { downloadService.wasExplicitlyDeleted(any()) } returns false
                everySuspend { downloadService.downloadBook(any()) } returns
                    AppResult.Success(DownloadOutcome.AlreadyDownloaded)

                val preparer = buildPreparer(downloadService, fakeFactory)
                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                // Pre-fix: buildTimeline returned null on the prepare() Failure → whole book unplayable.
                result.shouldNotBeNull()
                // prepare() WAS attempted (some files missing) but failed offline.
                fakePlaybackService.prepareCallCount shouldBe 1
                // Downloaded file plays from disk...
                result.timeline.files[0].localPath shouldBe "/local/af-prep-1.mp3"
                result.timeline.files[0].playbackUri shouldBe "file:///local/af-prep-1.mp3"
                // ...and the missing file has NO fabricated streaming URL (honest gap, not a blanket
                // streaming fallback that fails the whole book).
                result.timeline.files[1].localPath shouldBe null
                result.timeline.files[1].streamingUrl shouldBe ""
            }
        }

        // ── nothing downloaded and the streaming prepare fails: the failure keeps its network cause ──

        test("a streaming book that can't be prepared because the network is out, with nothing downloaded, fails as unreachable") {
            runTest {
                val fakePlaybackService =
                    FakePlaybackService(prepareResult = AppResult.Failure(TransportError.NetworkUnavailable()))
                val preparer = buildPreparer(nothingDownloaded(), FakePlaybackPrepareRepository(fakePlaybackService))

                val error =
                    preparer
                        .prepare(bookId, start = PlaybackStart.Resume)
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error

                error.shouldBeInstanceOf<PlaybackError.ServerUnreachable>()
                error.debugInfo.orEmpty() shouldContain TransportError.NetworkUnavailable().code
            }
        }

        test("a streaming prepare that fails for a reason the network can't cure passes its error through unchanged") {
            runTest {
                val rejected = TransportError.Server4xx(statusCode = 403)
                val fakePlaybackService = FakePlaybackService(prepareResult = AppResult.Failure(rejected))
                val preparer = buildPreparer(nothingDownloaded(), FakePlaybackPrepareRepository(fakePlaybackService))

                preparer
                    .prepare(bookId, start = PlaybackStart.Resume)
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error shouldBe rejected
            }
        }

        // ── test 2: streaming ──────────────────────────────────────────────────────────

        test("streaming — prepare() called once; signed URLs are absolute and well-formed") {
            runTest {
                val signedPath1 = "/api/v1/audio/book-prep-1/$audioFile1?u=&exp=100&sig=abc"
                val signedPath2 = "/api/v1/audio/book-prep-1/$audioFile2?u=&exp=100&sig=def"

                val fakePlaybackService =
                    FakePlaybackService(
                        prepareResult =
                            AppResult.Success(
                                ContractPreparedPlayback(
                                    bookId = bookId.value,
                                    audioFiles =
                                        [
                                            PreparedAudioFile(audioFile1, 0, signedPath1, "mp3", 1_000L, 1_000L),
                                            PreparedAudioFile(audioFile2, 1, signedPath2, "mp3", 2_000L, 2_000L),
                                        ],
                                    resumePosition = null,
                                ),
                            ),
                    )
                val fakeFactory = FakePlaybackPrepareRepository(fakePlaybackService)

                val downloadService: DownloadService = mock()
                every { downloadService.supportsDownloads } returns true
                // Both files NOT downloaded → streaming path
                everySuspend { downloadService.getLocalPath(any()) } returns null
                everySuspend { downloadService.getLocalPaths(any()) } returns emptyMap()
                everySuspend { downloadService.wasExplicitlyDeleted(any()) } returns false
                everySuspend { downloadService.downloadBook(any()) } returns
                    AppResult
                        .Success(DownloadOutcome.AlreadyDownloaded)

                val preparer = buildPreparer(downloadService, fakeFactory)
                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull()
                fakePlaybackService.prepareCallCount shouldBe 1

                // Each URL must be absolute: starts with serverUrl
                val url0 = result.timeline.files[0].streamingUrl
                val url1 = result.timeline.files[1].streamingUrl

                url0 shouldBe "$serverUrl$signedPath1"
                url1 shouldBe "$serverUrl$signedPath2"

                // Must end with the signed path fragment containing the audio route
                url0 shouldEndWith signedPath1
                url1 shouldEndWith signedPath2

                // Must NOT contain the legacy path
                url0 shouldNotContain "/api/v1/books/"
                url1 shouldNotContain "/api/v1/books/"

                // Must contain the new audio path segment
                url0 shouldContain "/api/v1/audio/"
                url1 shouldContain "/api/v1/audio/"
            }
        }

        test("streaming — the timeline keeps when the server's signed URLs stop working") {
            runTest {
                val fakePlaybackService =
                    FakePlaybackService(
                        prepareResult =
                            AppResult.Success(
                                ContractPreparedPlayback(
                                    bookId = bookId.value,
                                    audioFiles =
                                        [
                                            PreparedAudioFile(audioFile1, 0, "/a1?exp=100", "mp3", 1_000L, 1_000L),
                                            PreparedAudioFile(audioFile2, 1, "/a2?exp=100", "mp3", 2_000L, 2_000L),
                                        ],
                                    resumePosition = null,
                                    urlsExpireAt = 100_000L,
                                ),
                            ),
                    )
                val downloadService: DownloadService = mock()
                every { downloadService.supportsDownloads } returns true
                everySuspend { downloadService.getLocalPath(any()) } returns null
                everySuspend { downloadService.getLocalPaths(any()) } returns emptyMap()
                everySuspend { downloadService.wasExplicitlyDeleted(any()) } returns false
                everySuspend { downloadService.downloadBook(any()) } returns
                    AppResult.Success(DownloadOutcome.AlreadyDownloaded)

                val preparer = buildPreparer(downloadService, FakePlaybackPrepareRepository(fakePlaybackService))
                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldNotBeNull().timeline.urlsExpireAtMs shouldBe 100_000L
            }
        }

        // ── test 3: prepare fails + not downloaded → null ──────────────────────────────

        test("prepare fails and files not downloaded — prepare() returns null") {
            runTest {
                val fakePlaybackService =
                    FakePlaybackService(
                        prepareResult = AppResult.Failure(InternalError(debugInfo = "server error")),
                    )
                val fakeFactory = FakePlaybackPrepareRepository(fakePlaybackService)

                val downloadService: DownloadService = mock()
                every { downloadService.supportsDownloads } returns true
                everySuspend { downloadService.getLocalPath(any()) } returns null
                everySuspend { downloadService.getLocalPaths(any()) } returns emptyMap()
                everySuspend { downloadService.wasExplicitlyDeleted(any()) } returns false

                val preparer = buildPreparer(downloadService, fakeFactory)
                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldBeNull()
                // The RPC path was definitely reached — null is because prepare() returned Failure,
                // not because the book was missing.
                fakePlaybackService.prepareCallCount shouldBe 1
            }
        }

        // ── test 4: streaming-prepare RPC THROWS + not downloaded → null (never propagate) ──────
        test("prepare RPC throws and files not downloaded — prepare() returns null, does not propagate") {
            runTest {
                val fakePlaybackService =
                    FakePlaybackService(
                        prepareResult = AppResult.Failure(InternalError(debugInfo = "unused")),
                        prepareThrows = RuntimeException("RPC transport failure (e.g. dead WebSocket)"),
                    )
                val fakeFactory = FakePlaybackPrepareRepository(fakePlaybackService)

                val downloadService: DownloadService = mock()
                every { downloadService.supportsDownloads } returns true
                everySuspend { downloadService.getLocalPath(any()) } returns null
                everySuspend { downloadService.getLocalPaths(any()) } returns emptyMap()
                everySuspend { downloadService.wasExplicitlyDeleted(any()) } returns false

                val preparer = buildPreparer(downloadService, fakeFactory)

                // The streaming-prepare RPC throws a transport-level exception (not an AppResult.Failure)
                // — exactly the "started book A (downloaded), played book B (streaming), it failed" case.
                // prepare() must fold it to null per its contract, NOT let it escape across the Swift
                // Export seam as an opaque KotlinError. Pre-fix this line threw; post-fix it returns null.
                val result = preparer.prepare(bookId, start = PlaybackStart.Resume).getOrNull()

                result.shouldBeNull()
                fakePlaybackService.prepareCallCount shouldBe 1
            }
        }

        // ── The triage-only gate (spec §8) ─────────────────────────────────────────────

        suspend fun holdTheBook() {
            db.collectionDao().upsert(
                CollectionEntity(
                    id = "col-inbox",
                    libraryId = "lib-1",
                    ownerId = "root",
                    name = "Inbox",
                    isInbox = true,
                    isSystem = true,
                    revision = 1L,
                    updatedAt = 1L,
                ),
            )
            db.collectionBookDao().upsert(
                CollectionBookEntity(
                    collectionId = "col-inbox",
                    bookId = bookId.value,
                    syncId = "col-inbox:${bookId.value}",
                    createdAt = 1L,
                    revision = 1L,
                ),
            )
        }

        suspend fun releaseTheBook() {
            db.collectionBookDao().deleteAll()
            db.collectionDao().deleteAll()
        }

        test("a held book is refused at the choke point, typed, before any download or server call") {
            runTest {
                holdTheBook()
                try {
                    // Strict mocks: a call to either would throw, which the choke point folds to
                    // CouldNotStart — so a HeldForReview result proves neither was touched.
                    val result =
                        buildPreparer(
                            mock<DownloadService>(),
                            mock<PlaybackPrepareRepository>(),
                        ).prepare(bookId, start = PlaybackStart.Resume)

                    result.shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<BookError.HeldForReview>()
                } finally {
                    releaseTheBook()
                }
            }
        }

        test("a held book that is fully downloaded is still refused — its audio on disk is no way around triage") {
            runTest {
                // Working collaborators on the offline-first path: every file is local, so prepare()
                // never reaches the server. Only the gate can refuse it, and it must sit above the
                // fully-downloaded short-circuit, not on the streaming branch.
                val [prepareRepository, _] = downloadedWithServerPosition(AppResult.Success(null))
                val preparer =
                    buildPreparer(downloadService = downloadedDownloadService(), prepareRepository = prepareRepository)
                holdTheBook()
                try {
                    preparer
                        .prepare(bookId, start = PlaybackStart.Resume)
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<BookError.HeldForReview>()
                } finally {
                    releaseTheBook()
                }
                // The same book plays from disk the moment it is released.
                preparer.prepare(bookId, start = PlaybackStart.Resume).shouldBeInstanceOf<AppResult.Success<PreparedPlayback>>()
            }
        }

        test("prepareOrNull — the iOS accessor — is refused the same way, and plays once released") {
            runTest {
                // Working collaborators, so only the gate can make it null.
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(serverPosition(pos600, laterTime)),
                    )
                holdTheBook()
                try {
                    preparer.prepareOrNull(bookId, startAtMs = null).shouldBeNull()
                } finally {
                    releaseTheBook()
                }
                preparer.prepareOrNull(bookId, startAtMs = null).shouldNotBeNull()
            }
        }

        // ── start at a chosen position (play from a chapter) ─────────────────────────────
        // The seeded book is 3,000 ms long, so every start position below sits inside it.

        test("a start position overrides the saved one, with no auto-rewind") {
            runTest {
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(serverPosition(pos600, laterTime)),
                        progressTracker = trackerWithLocalPosition(localPosition(pos430, baseTime)),
                        autoRewindEnabled = true,
                        nowMillis = { baseTime + 2 * 86_400_000L },
                    )

                preparer
                    .prepare(bookId, start = PlaybackStart.At(1_234L))
                    .getOrNull()
                    .shouldNotBeNull()
                    .resumePositionMs shouldBe 1_234L
            }
        }

        test("a start position is clamped into the book") {
            runTest {
                val preparer =
                    buildPreparer(downloadService = streamingDownloadService(), prepareRepository = preparedWith(resumePosition = null))

                val past = preparer.prepare(bookId, start = PlaybackStart.At(Long.MAX_VALUE)).getOrNull().shouldNotBeNull()
                past.resumePositionMs shouldBe past.timeline.totalDurationMs - 1
                preparer
                    .prepare(bookId, start = PlaybackStart.At(-5L))
                    .getOrNull()
                    .shouldNotBeNull()
                    .resumePositionMs shouldBe 0L
            }
        }

        test("starting a finished book at a chapter is a re-listen: it plays from there and is no longer finished") {
            runTest {
                val positions =
                    FakePlaybackPositionRepository(
                        initialPositions = mapOf(bookId.value to localPosition(pos600, baseTime, isFinished = true)),
                        nowMs = { laterTime },
                    )
                val tracker = buildProgressTracker(scope = this, positionRepository = positions)
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(resumePosition = null),
                        progressTracker = tracker,
                    )

                preparer
                    .prepare(bookId, start = PlaybackStart.At(1_500L))
                    .getOrNull()
                    .shouldNotBeNull()
                    .resumePositionMs shouldBe 1_500L
                advanceUntilIdle()
                // The prepare alone says where the new listen is, before the player has reported a thing.
                positions.get(bookId).getOrNull()?.run { [positionMs, isFinished] } shouldBe [1_500L, false]
            }
        }

        test("a start position does not get a held book past triage") {
            runTest {
                holdTheBook()
                try {
                    buildPreparer(mock<DownloadService>(), mock<PlaybackPrepareRepository>())
                        .prepare(bookId, start = PlaybackStart.At(1_000L))
                        .shouldBeInstanceOf<AppResult.Failure>()
                        .error
                        .shouldBeInstanceOf<BookError.HeldForReview>()
                } finally {
                    releaseTheBook()
                }
            }
        }

        // ── moves made before Play (a restored book's skips and chapter steps) ─────────

        test("a skip made before Play is replayed from the reconciled position: local 2 h, server 5 h, back 10 s → 5 h − 10 s") {
            runTest {
                val hour = 3_600_000L
                // A six-hour book: two three-hour files, in Room and in the server's prepare.
                db.audioFileDao().upsertAll(
                    [
                        AudioFileEntity(
                            bookId = bookId,
                            index = 0,
                            id = audioFile1,
                            filename = "01.mp3",
                            format = "mp3",
                            codec = "mp3",
                            duration =
                                3 * hour,
                            size = 1_000L,
                        ),
                        AudioFileEntity(
                            bookId = bookId,
                            index = 1,
                            id = audioFile2,
                            filename = "02.mp3",
                            format = "mp3",
                            codec = "mp3",
                            duration =
                                3 * hour,
                            size = 2_000L,
                        ),
                    ],
                )
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository =
                            FakePlaybackPrepareRepository(
                                FakePlaybackService(
                                    prepareResult =
                                        AppResult.Success(
                                            ContractPreparedPlayback(
                                                bookId = bookId.value,
                                                audioFiles =
                                                    [
                                                        PreparedAudioFile(
                                                            audioFile1,
                                                            0,
                                                            "/api/v1/audio/x/$audioFile1?sig=a",
                                                            "mp3",
                                                            3 * hour,
                                                            1_000L,
                                                        ),
                                                        PreparedAudioFile(
                                                            audioFile2,
                                                            1,
                                                            "/api/v1/audio/x/$audioFile2?sig=b",
                                                            "mp3",
                                                            3 * hour,
                                                            2_000L,
                                                        ),
                                                    ],
                                                resumePosition = serverPosition(5 * hour, laterTime),
                                            ),
                                        ),
                                ),
                            ),
                        progressTracker = trackerWithLocalPosition(localPosition(2 * hour, baseTime)),
                        // A long gap would rewind a plain resume; a skip is a place the listener named, so it must not.
                        autoRewindEnabled = true,
                        nowMillis = { laterTime + 2 * 86_400_000L },
                    )

                preparer
                    .prepare(bookId, start = PlaybackStart.Moved([PlaybackMove.Skip(-10_000)]))
                    .getOrNull()
                    .shouldNotBeNull()
                    .resumePositionMs shouldBe 5 * hour - 10_000
            }
        }

        test("a move replayed from the reconciled position is clamped into the book") {
            runTest {
                val preparer =
                    buildPreparer(
                        downloadService = streamingDownloadService(),
                        prepareRepository = preparedWith(serverPosition(2_500L, laterTime)),
                        progressTracker = trackerWithLocalPosition(localPosition(1_000L, baseTime)),
                    )

                val past =
                    preparer
                        .prepare(
                            bookId,
                            start = PlaybackStart.Moved([PlaybackMove.Skip(30_000)]),
                        ).getOrNull()
                        .shouldNotBeNull()
                past.resumePositionMs shouldBe past.timeline.totalDurationMs - 1
                preparer
                    .prepare(bookId, start = PlaybackStart.Moved([PlaybackMove.Skip(-30_000)]))
                    .getOrNull()
                    .shouldNotBeNull()
                    .resumePositionMs shouldBe 0L
            }
        }

        test("prepareOrNull hands the start position through") {
            runTest {
                val preparer =
                    buildPreparer(downloadService = streamingDownloadService(), prepareRepository = preparedWith(resumePosition = null))

                preparer.prepareOrNull(bookId, startAtMs = 700L).shouldNotBeNull().resumePositionMs shouldBe 700L
            }
        }
    })

// ── Test doubles ──────────────────────────────────────────────────────────────────────────────

private val stubFailure = AppResult.Failure(InternalError(debugInfo = "stub"))

/**
 * Fake [PlaybackService] that returns a pre-configured result for [prepare] and records
 * how many times it was called. All other methods return [AppResult.Failure].
 */
private class FakePlaybackService(
    private val prepareResult: AppResult<ContractPreparedPlayback>,
    private val prepareThrows: Throwable? = null,
    private val getPositionResult: AppResult<PlaybackPositionSyncPayload?> = stubFailure,
) : PlaybackService {
    var prepareCallCount = 0
        private set
    var getPositionCallCount = 0
        private set

    override suspend fun prepare(
        bookId: BookId,
        capabilities: Set<CodecCapability>?,
        forceTranscode: Boolean,
        purpose: PreparePurpose?,
    ): AppResult<ContractPreparedPlayback> {
        prepareCallCount++
        prepareThrows?.let { throw it }
        return prepareResult
    }

    override suspend fun getPosition(bookId: BookId): AppResult<PlaybackPositionSyncPayload?> {
        getPositionCallCount++
        return getPositionResult
    }

    override suspend fun recordPosition(request: RecordPositionRequest): AppResult<RecordPositionResult> = stubFailure

    override suspend fun recordListeningEvent(request: RecordListeningEventRequest): AppResult<ListeningEventSyncPayload> = stubFailure
}

/**
 * Fake [PlaybackPrepareRepository] that delegates to a fixed [FakePlaybackService] without any I/O,
 * so `prepareCallCount` assertions still hold across the seam.
 */
private class FakePlaybackPrepareRepository(
    private val service: PlaybackService,
) : PlaybackPrepareRepository {
    override suspend fun prepare(
        bookId: BookId,
        forceTranscode: Boolean,
        purpose: PreparePurpose,
    ): AppResult<ContractPreparedPlayback> = service.prepare(bookId, forceTranscode = forceTranscode, purpose = purpose)

    override suspend fun getPosition(bookId: BookId): AppResult<PlaybackPositionSyncPayload?> = service.getPosition(bookId)
}
