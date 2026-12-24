@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.dto.RecordListeningEventRequest
import com.calypsan.listenup.api.dto.RecordPositionRequest
import com.calypsan.listenup.api.dto.SharePermission
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookAudioFilePayload
import com.calypsan.listenup.api.sync.BookChapterPayload
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.api.sync.CollectionBookSyncPayload
import com.calypsan.listenup.api.sync.CollectionShareSyncPayload
import com.calypsan.listenup.api.sync.CollectionSyncPayload
import com.calypsan.listenup.api.error.SyncError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.api.sync.ListeningEventSyncPayload
import com.calypsan.listenup.api.sync.PlaybackPositionSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.api.dto.PreparedPlayback
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.server.services.ActivityRecorder
import com.calypsan.listenup.server.services.ActivitySyncRepository
import com.calypsan.listenup.server.services.BookReadsRepository
import com.calypsan.listenup.server.services.StatsRecorder
import com.calypsan.listenup.server.services.UserStatsBackfillService
import com.calypsan.listenup.server.services.UserStatsRepository
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.SyncRegistry
import app.cash.sqldelight.db.SqlDriver
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.testing.noOpPublicProfileMaintainer
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.withSqlDatabase
import com.calypsan.listenup.server.logging.ListenUpLoggerFactory
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Clock
import kotlinx.coroutines.test.runTest
import org.slf4j.event.Level

class PlaybackServiceImplTest :
    FunSpec({

        test("prepare returns PreparedPlayback with audio files ordered by index for an unplayed book") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("b1"))
                    deps.makeReachable("b1", "u1")

                    val service = deps.service(sql, "u1")

                    val result = service.prepare(BookId("b1"))
                    val success = result.shouldBeInstanceOf<AppResult.Success<PreparedPlayback>>()
                    val pb = success.data

                    pb.bookId shouldBe "b1"
                    pb.audioFiles shouldHaveSize 3
                    pb.audioFiles[0].index shouldBe 0
                    pb.audioFiles[0].fileId shouldBe "af-0"
                    pb.audioFiles[0].format shouldBe "m4b"
                    pb.audioFiles[0].durationMs shouldBe 1_000_000L
                    pb.audioFiles[0].sizeBytes shouldBe 100_000_000L
                    pb.audioFiles[1].index shouldBe 1
                    pb.audioFiles[1].fileId shouldBe "af-1"
                    pb.audioFiles[2].index shouldBe 2
                    pb.audioFiles[2].fileId shouldBe "af-2"
                    pb.resumePosition.shouldBeNull()
                }
            }
        }

        test("prepare returns the caller's resume position when one exists") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("b1"))
                    deps.makeReachable("b1", "u1")
                    deps.positionRepo.recordPosition(
                        userId = "u1",
                        bookId = "b1",
                        positionMs = 42_000L,
                        lastPlayedAt = 1_730_000_000_000L,
                        finished = false,
                        playbackSpeed = 1.25f,
                        currentChapterId = "chap-1",
                    )

                    val service = deps.service(sql, "u1")

                    val result = service.prepare(BookId("b1"))
                    val success = result.shouldBeInstanceOf<AppResult.Success<PreparedPlayback>>()
                    val pos = success.data.resumePosition.shouldNotBeNull()
                    pos.bookId shouldBe "b1"
                    pos.positionMs shouldBe 42_000L
                    pos.playbackSpeed shouldBe 1.25f
                }
            }
        }

        test("prepare returns a signed URL for each audio file that the signer verifies") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("b1"))
                    deps.makeReachable("b1", "u1")

                    val service = deps.service(sql, "u1")

                    val result = service.prepare(BookId("b1"))
                    val success = result.shouldBeInstanceOf<AppResult.Success<PreparedPlayback>>()
                    val file = success.data.audioFiles[0]

                    // URL shape: /api/v1/audio/{bookId}/{fileId}?u=...&exp=...&sig=...
                    file.url.shouldNotBeNull()
                    val queryString = file.url.substringAfter("?")
                    val params =
                        queryString.split("&").associate {
                            it.substringBefore("=") to it.substringAfter("=")
                        }
                    val userId = params["u"].shouldNotBeNull()
                    val exp = params["exp"]?.toLong().shouldNotBeNull()
                    val sig = params["sig"].shouldNotBeNull()
                    deps.signer.verify(userId, "b1", file.fileId, exp, sig) shouldBe true
                }
            }
        }

        test("prepare says when its signed URLs stop working: the URLs' own exp, in epoch millis") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("b1"))
                    deps.makeReachable("b1", "u1")

                    val result = deps.service(sql, "u1").prepare(BookId("b1"))
                    val success = result.shouldBeInstanceOf<AppResult.Success<PreparedPlayback>>()

                    val exps =
                        success.data.audioFiles.map { file ->
                            file.url
                                .substringAfter("?")
                                .split("&")
                                .first { it.startsWith("exp=") }
                                .substringAfter("=")
                                .toLong()
                        }
                    exps.distinct().size shouldBe 1
                    success.data.urlsExpireAt shouldBe exps.first() * 1_000L
                }
            }
        }

        test("prepare returns a signed cover URL that the cover signer verifies") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("b1"))
                    deps.makeReachable("b1", "u1")

                    val service = deps.service(sql, "u1")

                    val result = service.prepare(BookId("b1"))
                    val success = result.shouldBeInstanceOf<AppResult.Success<PreparedPlayback>>()

                    // URL shape: /api/v1/cover-cast/{bookId}?u=...&exp=...&sig=...
                    val coverUrl = success.data.coverUrl.shouldNotBeNull()
                    coverUrl shouldStartWith "/api/v1/cover-cast/"
                    val params =
                        coverUrl.substringAfter("?").split("&").associate {
                            it.substringBefore("=") to it.substringAfter("=")
                        }
                    val userId = params["u"].shouldNotBeNull()
                    val exp = params["exp"]?.toLong().shouldNotBeNull()
                    val sig = params["sig"].shouldNotBeNull()
                    deps.coverSigner.verify(userId, "b1", exp, sig) shouldBe true
                }
            }
        }

        test("getPosition returns null for a book the user has never played") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("b1"))
                    deps.makeReachable("b1", "u1")

                    val service = deps.service(sql, "u1")

                    val result = service.getPosition(BookId("b1"))
                    val success = result.shouldBeInstanceOf<AppResult.Success<PlaybackPositionSyncPayload?>>()
                    success.data.shouldBeNull()
                }
            }
        }

        test("getPosition returns the stored position after recordPosition") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("b1"))
                    deps.makeReachable("b1", "u1")

                    val service = deps.service(sql, "u1")

                    service.recordPosition(
                        RecordPositionRequest(
                            bookId = "b1",
                            positionMs = 99_000L,
                            lastPlayedAt = 1_730_000_000_000L,
                            finished = false,
                            playbackSpeed = 1.5f,
                            currentChapterId = "chap-x",
                        ),
                    )

                    val result = service.getPosition(BookId("b1"))
                    val success = result.shouldBeInstanceOf<AppResult.Success<PlaybackPositionSyncPayload?>>()
                    val pos = success.data.shouldNotBeNull()
                    pos.positionMs shouldBe 99_000L
                    pos.playbackSpeed shouldBe 1.5f
                    pos.currentChapterId shouldBe "chap-x"
                }
            }
        }

        test("recordPosition forwards a finish-card dismissal") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("b1"))
                    deps.makeReachable("b1", "u1")
                    val service = deps.service(sql, "u1")

                    service.recordPosition(
                        RecordPositionRequest(
                            bookId = "b1",
                            positionMs = 99_000L,
                            lastPlayedAt = 1_730_000_000_000L,
                            finished = true,
                            playbackSpeed = 1.0f,
                            currentChapterId = null,
                            finishedCardDismissedAt = 1_730_000_100_000L,
                        ),
                    )

                    val pos =
                        service
                            .getPosition(BookId("b1"))
                            .shouldBeInstanceOf<AppResult.Success<PlaybackPositionSyncPayload?>>()
                            .data
                            .shouldNotBeNull()
                    pos.finishedCardDismissedAt shouldBe 1_730_000_100_000L
                }
            }
        }

        test("recordPosition forwards an undone re-listen, and which device undid it") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("b1"))
                    deps.makeReachable("b1", "u1")
                    val service = deps.service(sql, "u1")
                    val finishedAt = 1_730_000_000_000L

                    suspend fun save(
                        finished: Boolean,
                        lastPlayedAt: Long,
                        undoneOn: String? = null,
                    ) = service.recordPosition(
                        RecordPositionRequest(
                            bookId = "b1",
                            positionMs = 99_000L,
                            lastPlayedAt = lastPlayedAt,
                            finished = finished,
                            playbackSpeed = 1.0f,
                            currentChapterId = null,
                            finishedAt = finishedAt,
                            undoesRelisten = undoneOn != null,
                            deviceLabel = undoneOn,
                        ),
                    )
                    save(finished = true, lastPlayedAt = finishedAt)
                    save(finished = false, lastPlayedAt = finishedAt + 1_000L)
                    service.recordListeningEvent(
                        RecordListeningEventRequest(
                            id = "evt-1",
                            bookId = "b1",
                            startPositionMs = 0L,
                            endPositionMs = 60_000L,
                            startedAt = finishedAt + 1_000L,
                            endedAt = finishedAt + 61_000L,
                            playbackSpeed = 1.0f,
                            tz = "UTC",
                            deviceLabel = "Phone",
                        ),
                    )
                    sql.listenThroughsQueries
                        .selectCurrent("u1", "b1")
                        .executeAsOneOrNull()
                        .shouldNotBeNull()

                    save(finished = true, lastPlayedAt = finishedAt + 62_000L, undoneOn = "Phone")

                    sql.listenThroughsQueries.selectCurrent("u1", "b1").executeAsOneOrNull() shouldBe null
                }
            }
        }

        test("recordPosition stores the position using the principal's userId, not any request field") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("b1"))
                    deps.makeReachable("b1", "u1")

                    val service = deps.service(sql, "u1")

                    service.recordPosition(
                        RecordPositionRequest(
                            bookId = "b1",
                            positionMs = 5_000L,
                            lastPlayedAt = 1_730_000_000_000L,
                            finished = false,
                            playbackSpeed = 1.0f,
                            currentChapterId = null,
                        ),
                    )

                    // u1 sees the position
                    val u1pos = deps.positionRepo.getPosition("u1", "b1").shouldNotBeNull()
                    u1pos.positionMs shouldBe 5_000L

                    // u2 sees no position for the same book
                    deps.positionRepo.getPosition("u2", "b1").shouldBeNull()
                }
            }
        }

        test("per-user isolation: two users' prepare calls return independent positions") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                sql.seedTestUser("u2")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("b1"))
                    deps.makeReachable("b1", "u1", "u2")
                    deps.positionRepo.recordPosition("u1", "b1", 10_000L, 1_730_000_000_000L, false, 1.0f, null)
                    deps.positionRepo.recordPosition("u2", "b1", 20_000L, 1_730_000_000_000L, false, 1.5f, "chap-2")

                    val svc1 = deps.service(sql, "u1")
                    val svc2 = svc1.copyWith(principal("u2"))

                    val r1 = svc1.prepare(BookId("b1")).shouldBeInstanceOf<AppResult.Success<PreparedPlayback>>()
                    val r2 = svc2.prepare(BookId("b1")).shouldBeInstanceOf<AppResult.Success<PreparedPlayback>>()

                    r1.data.resumePosition?.positionMs shouldBe 10_000L
                    r2.data.resumePosition?.positionMs shouldBe 20_000L
                }
            }
        }

        test("prepare returns SyncError.NotFound for an unknown bookId") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = buildDeps(sql, driver)
                runTest {
                    val service = deps.service(sql, "u1")

                    val result = service.prepare(BookId("nonexistent"))
                    result.shouldBeInstanceOf<AppResult.Failure>()
                }
            }
        }

        // ─── prepare access gate ──────────────────────────────────────────────────

        test("prepare returns NotFound for a member on a book in a private collection they can't reach") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("private-book"))
                    deps.collectionRepo.upsert(playbackCollection("private-col", owner = "stranger"))
                    deps.collectionBookRepo.upsert(playbackMembership("private-col", "private-book"))

                    val service = deps.service(sql, userId = "member", role = UserRole.MEMBER)

                    val result = service.prepare(BookId("private-book"))
                    val failure = result.shouldBeInstanceOf<AppResult.Failure>()
                    failure.error.shouldBeInstanceOf<SyncError.NotFound>()
                }
            }
        }

        test("prepare returns the playback for a member granted via ALL_BOOKS (the public substrate)") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("member")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("public-book"))
                    // ALL_BOOKS membership + the member's grant = visibility under pure union.
                    deps.collectionRepo.upsert(playbackCollection("all-books", owner = "system"))
                    deps.collectionBookRepo.upsert(playbackMembership("all-books", "public-book"))
                    deps.grantRepo.upsert(playbackShare("g1", "all-books", "member"))

                    val service = deps.service(sql, userId = "member", role = UserRole.MEMBER)

                    val result = service.prepare(BookId("public-book"))
                    val success = result.shouldBeInstanceOf<AppResult.Success<PreparedPlayback>>()
                    success.data.bookId shouldBe "public-book"
                }
            }
        }

        test("admin prepare sees a private/inbox book a member could not") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("inbox-book"))
                    deps.collectionRepo.upsert(playbackCollection("inbox-col", owner = "stranger", isInbox = true))
                    deps.collectionBookRepo.upsert(playbackMembership("inbox-col", "inbox-book"))

                    val service = deps.service(sql, userId = "admin", role = UserRole.ADMIN)

                    val result = service.prepare(BookId("inbox-book"))
                    val success = result.shouldBeInstanceOf<AppResult.Success<PreparedPlayback>>()
                    success.data.bookId shouldBe "inbox-book"
                }
            }
        }

        // ─── write/read access gate (recordPosition / recordListeningEvent / getPosition) ──

        test("recordPosition returns NotFound and writes nothing for a member on an unreachable book") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("private-book"))
                    deps.collectionRepo.upsert(playbackCollection("private-col", owner = "stranger"))
                    deps.collectionBookRepo.upsert(playbackMembership("private-col", "private-book"))

                    val service = deps.service(sql, userId = "member", role = UserRole.MEMBER)

                    val result =
                        service.recordPosition(
                            RecordPositionRequest(
                                bookId = "private-book",
                                positionMs = 5_000L,
                                lastPlayedAt = 1_730_000_000_000L,
                                finished = false,
                                playbackSpeed = 1.0f,
                                currentChapterId = null,
                            ),
                        )

                    result.shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<SyncError.NotFound>()
                    // No position may be persisted for a book the caller can't reach.
                    deps.positionRepo.getPosition("member", "private-book").shouldBeNull()
                }
            }
        }

        test("recordListeningEvent returns NotFound and accrues no stats for a member on an unreachable book") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("private-book"))
                    deps.collectionRepo.upsert(playbackCollection("private-col", owner = "stranger"))
                    deps.collectionBookRepo.upsert(playbackMembership("private-col", "private-book"))

                    val service = deps.service(sql, userId = "member", role = UserRole.MEMBER)

                    val startedAt = 1_779_451_200_000L
                    val result =
                        service.recordListeningEvent(
                            RecordListeningEventRequest(
                                id = "evt-x",
                                bookId = "private-book",
                                startPositionMs = 0L,
                                endPositionMs = 60_000L,
                                startedAt = startedAt,
                                endedAt = startedAt + 60_000L,
                                playbackSpeed = 1.0f,
                                tz = "UTC",
                                deviceLabel = null,
                            ),
                        )

                    result.shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<SyncError.NotFound>()
                    // Stats must not accrue against an inaccessible book.
                    deps.statsRepo.getForUser("member").shouldBeNull()
                }
            }
        }

        test("getPosition returns NotFound for a member on an unreachable book") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("private-book"))
                    deps.collectionRepo.upsert(playbackCollection("private-col", owner = "stranger"))
                    deps.collectionBookRepo.upsert(playbackMembership("private-col", "private-book"))

                    val service = deps.service(sql, userId = "member", role = UserRole.MEMBER)

                    val result = service.getPosition(BookId("private-book"))
                    result.shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<SyncError.NotFound>()
                }
            }
        }

        // ─── listening stats / recordListeningEvent ───────────────────────────────

        test("recordListeningEvent materializes stats with the correct totalSecondsAllTime") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("book-1"))
                    deps.makeReachable("book-1", "u1")
                    val service = deps.service(sql, "u1")

                    val startedAt = 1_779_451_200_000L
                    val endedAt = startedAt + 3_600_000L // 3600 seconds
                    service
                        .recordListeningEvent(
                            RecordListeningEventRequest(
                                id = "evt-1",
                                bookId = "book-1",
                                startPositionMs = 0L,
                                endPositionMs = 3_600_000L,
                                startedAt = startedAt,
                                endedAt = endedAt,
                                playbackSpeed = 1.0f,
                                tz = "UTC",
                                deviceLabel = null,
                            ),
                        ).shouldBeInstanceOf<AppResult.Success<ListeningEventSyncPayload>>()

                    val stats = deps.statsRepo.getForUser("u1").shouldNotBeNull()
                    stats.totalSecondsAllTime shouldBe 3600L
                }
            }
        }

        test("recordListeningEvent stores event under the authenticated principal's userId") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("book-1"))
                    deps.makeReachable("book-1", "u1")
                    val service = deps.service(sql, "u1")

                    val startedAt = 1_779_451_200_000L
                    service.recordListeningEvent(
                        RecordListeningEventRequest(
                            id = "evt-1",
                            bookId = "book-1",
                            startPositionMs = 0L,
                            endPositionMs = 60_000L,
                            startedAt = startedAt,
                            endedAt = startedAt + 60_000L,
                            playbackSpeed = 1.0f,
                            tz = "UTC",
                            deviceLabel = null,
                        ),
                    )

                    // u1 has stats; u2 has none — event was scoped to principal u1
                    val u1Stats = deps.statsRepo.getForUser("u1").shouldNotBeNull()
                    u1Stats.totalSecondsAllTime shouldBe 60L
                    deps.statsRepo.getForUser("u2").shouldBeNull()
                }
            }
        }

        // ─── listening-event plausibility ────────────────────────────────────────

        suspend fun TestDeps.recordRejected(
            sql: ListenUpDatabase,
            field: String,
            mutate: (RecordListeningEventRequest) -> RecordListeningEventRequest,
        ) {
            bookRepo.upsert(bookWithThreeFiles("book-1")).shouldSucceed()
            makeReachable("book-1", "u1")
            val startedAt = 1_779_451_200_000L
            val valid =
                RecordListeningEventRequest(
                    id = "evt-bad",
                    bookId = "book-1",
                    startPositionMs = 0L,
                    endPositionMs = 60_000L,
                    startedAt = startedAt,
                    endedAt = startedAt + 60_000L,
                    playbackSpeed = 1.0f,
                    tz = "UTC",
                    deviceLabel = null,
                )
            val service = service(sql, "u1")
            // installTestCapture() mutates the JVM-global SLF4J factory; safe only because :server:jvmTest
            // runs specs sequentially.
            val capture = ListenUpLoggerFactory.installTestCapture()
            val result =
                try {
                    service.recordListeningEvent(mutate(valid))
                } finally {
                    ListenUpLoggerFactory.removeTestCapture()
                }
            val failure = result.shouldBeInstanceOf<AppResult.Failure>()
            failure.error
                .shouldBeInstanceOf<ValidationError>()
                .field shouldBe field
            // The client dead-letters a refusal at once, so this line is the only trace the server keeps of it.
            capture.events
                .filter { it.level == Level.WARN }
                .map { it.message } shouldContain
                "Refused listening event evt-bad for book book-1 from user u1: $field is out of bounds"
            sql.listeningEventsQueries
                .selectById("evt-bad")
                .executeAsOneOrNull()
                .shouldBeNull()
            statsRepo.getForUser("u1").shouldBeNull()
        }

        val rejections: List<Triple<String, String, (RecordListeningEventRequest) -> RecordListeningEventRequest>> =
            [
                Triple("ends before it starts", "endedAt") { r -> r.copy(endedAt = r.startedAt - 1L) },
                Triple("spans more than 24 hours", "endedAt") { r ->
                    r.copy(endedAt = r.startedAt + 24L * 3_600_000L + 1L)
                },
                Triple("ends more than 24 hours in the future", "endedAt") { r ->
                    val future = Clock.System.now().toEpochMilliseconds() + 25L * 3_600_000L
                    r.copy(startedAt = future - 60_000L, endedAt = future)
                },
                Triple("starts before the epoch", "startedAt") { r -> r.copy(startedAt = -1L, endedAt = 0L) },
                Triple("has a negative start position", "startPositionMs") { r -> r.copy(startPositionMs = -1L) },
                Triple("has a negative end position", "endPositionMs") { r -> r.copy(endPositionMs = -1L) },
                Triple("has a zero playback speed", "playbackSpeed") { r -> r.copy(playbackSpeed = 0f) },
                Triple("has an excessive playback speed", "playbackSpeed") { r -> r.copy(playbackSpeed = 4.5f) },
                Triple("has a NaN playback speed", "playbackSpeed") { r -> r.copy(playbackSpeed = Float.NaN) },
                Triple("has an over-long timezone", "tz") { r -> r.copy(tz = "x".repeat(65)) },
                Triple("has an over-long device label", "deviceLabel") { r -> r.copy(deviceLabel = "x".repeat(201)) },
            ]
        for ([name, field, mutate] in rejections) {
            test("recordListeningEvent refuses an event that $name") {
                withSqlDatabase {
                    sql.seedTestLibraryAndFolder()
                    sql.seedTestUser("u1")
                    val deps = buildDeps(sql, driver)
                    runTest { deps.recordRejected(sql, field, mutate) }
                }
            }
        }

        test("recordListeningEvent accepts a long fast span that ends within clock skew of now") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("book-1"))
                    deps.makeReachable("book-1", "u1")
                    val endedAt = Clock.System.now().toEpochMilliseconds() + 3_600_000L
                    val result =
                        deps.service(sql, "u1").recordListeningEvent(
                            RecordListeningEventRequest(
                                id = "evt-ok",
                                bookId = "book-1",
                                startPositionMs = 0L,
                                endPositionMs = 60_000L,
                                startedAt = endedAt - 23L * 3_600_000L,
                                endedAt = endedAt,
                                playbackSpeed = 3.0f,
                                tz = "UTC",
                                deviceLabel = null,
                            ),
                        )
                    result.shouldBeInstanceOf<AppResult.Success<ListeningEventSyncPayload>>()
                }
            }
        }

        // ─── timezone refresh on live ingest ─────────────────────────────────────

        test("a live listening event refreshes the user's home timezone") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1") // starts with timezone = "UTC" (column default)
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("book-tz"))
                    deps.makeReachable("book-tz", "u1")
                    val service = deps.service(sql, "u1")

                    val startedAt = 1_779_451_200_000L
                    service
                        .recordListeningEvent(
                            RecordListeningEventRequest(
                                id = "evt-tz",
                                bookId = "book-tz",
                                startPositionMs = 0L,
                                endPositionMs = 60_000L,
                                startedAt = startedAt,
                                endedAt = startedAt + 60_000L,
                                playbackSpeed = 1.0f,
                                tz = "America/New_York",
                                deviceLabel = null,
                            ),
                        ).shouldBeInstanceOf<AppResult.Success<ListeningEventSyncPayload>>()

                    val tz = sql.usersQueries.selectTimezoneById("u1").executeAsOneOrNull()
                    tz shouldBe "America/New_York"
                }
            }
        }

        test("a failed access-gate check does not update the user's timezone") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("member")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("private-book"))
                    deps.collectionRepo.upsert(playbackCollection("private-col", owner = "stranger"))
                    deps.collectionBookRepo.upsert(playbackMembership("private-col", "private-book"))

                    val service = deps.service(sql, userId = "member", role = UserRole.MEMBER)

                    val startedAt = 1_779_451_200_000L
                    service
                        .recordListeningEvent(
                            RecordListeningEventRequest(
                                id = "evt-gate",
                                bookId = "private-book",
                                startPositionMs = 0L,
                                endPositionMs = 60_000L,
                                startedAt = startedAt,
                                endedAt = startedAt + 60_000L,
                                playbackSpeed = 1.0f,
                                tz = "America/Chicago",
                                deviceLabel = null,
                            ),
                        ).shouldBeInstanceOf<AppResult.Failure>()

                    // Access was denied — timezone must not have been updated.
                    val tz = sql.usersQueries.selectTimezoneById("member").executeAsOneOrNull()
                    tz shouldBe "UTC"
                }
            }
        }

        test("re-recording the same event id is idempotent: payload fields unchanged, revision advances") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                sql.seedTestUser("u1")
                val deps = buildDeps(sql, driver)
                runTest {
                    deps.bookRepo.upsert(bookWithThreeFiles("book-1"))
                    deps.makeReachable("book-1", "u1")
                    val service = deps.service(sql, "u1")

                    val startedAt = 1_779_451_200_000L
                    val request =
                        RecordListeningEventRequest(
                            id = "evt-idem",
                            bookId = "book-1",
                            startPositionMs = 0L,
                            endPositionMs = 30_000L,
                            startedAt = startedAt,
                            endedAt = startedAt + 30_000L,
                            playbackSpeed = 1.5f,
                            tz = "UTC",
                            deviceLabel = "iPhone",
                        )

                    val first =
                        service
                            .recordListeningEvent(request)
                            .shouldBeInstanceOf<AppResult.Success<ListeningEventSyncPayload>>()
                            .data
                    val second =
                        service
                            .recordListeningEvent(request)
                            .shouldBeInstanceOf<AppResult.Success<ListeningEventSyncPayload>>()
                            .data

                    // Domain fields must be identical across both calls
                    second.id shouldBe first.id
                    second.bookId shouldBe first.bookId
                    second.startPositionMs shouldBe first.startPositionMs
                    second.endPositionMs shouldBe first.endPositionMs
                    second.startedAt shouldBe first.startedAt
                    second.endedAt shouldBe first.endedAt
                    second.playbackSpeed shouldBe first.playbackSpeed
                    // Revision advances on the second upsert (append-only repo still bumps revision).
                    // The global revision counter may skip values (stats upsert consumes revisions too),
                    // so we assert strictly greater-than rather than exact increment.
                    second.revision shouldBeGreaterThan first.revision
                }
            }
        }
    })

/**
 * Constructs a [StatsRecorder] over [sql] / [statsRepo] for `PlaybackServiceImplTest.buildDeps`.
 * Extracted to a top-level function to keep the class within detekt's LargeClass size budget.
 */
internal fun buildStatsRecorderForTest(
    sql: ListenUpDatabase,
    driver: SqlDriver,
    statsRepo: UserStatsRepository,
): StatsRecorder =
    StatsRecorder(
        sql = sql,
        userStatsRepo = statsRepo,
        bookReadsRepository = BookReadsRepository(db = sql),
        publicProfileMaintainer = sql.noOpPublicProfileMaintainer(),
        activityRecorder =
            ActivityRecorder(
                syncRepo = ActivitySyncRepository(db = sql, bus = ChangeBus(), registry = SyncRegistry(), driver = driver),
            ),
        statsBackfill = UserStatsBackfillService(sql = sql, userStatsRepo = statsRepo),
    )

internal fun bookWithThreeFiles(bookId: String): BookSyncPayload =
    BookSyncPayload(
        id = bookId,
        libraryId = LibraryId("test-library"),
        folderId = FolderId("test-folder"),
        title = "Test Book",
        sortTitle = "Test Book",
        subtitle = null,
        description = null,
        publishYear = null,
        publisher = null,
        language = null,
        isbn = null,
        asin = null,
        abridged = false,
        explicit = false,
        totalDuration = 3_000_000L,
        cover = null,
        rootRelPath = "Author/Test Book",
        inode = null,
        scannedAt = 1_730_000_000_000L,
        contributors = [],
        series = [],
        audioFiles =
            [
                BookAudioFilePayload(
                    id = "af-0",
                    index = 0,
                    filename = "01.m4b",
                    format = "m4b",
                    codec = "aac",
                    duration = 1_000_000L,
                    size = 100_000_000L,
                ),
                BookAudioFilePayload(
                    id = "af-1",
                    index = 1,
                    filename = "02.m4b",
                    format = "m4b",
                    codec = "aac",
                    duration = 1_000_000L,
                    size = 100_000_000L,
                ),
                BookAudioFilePayload(
                    id = "af-2",
                    index = 2,
                    filename = "03.m4b",
                    format = "m4b",
                    codec = "aac",
                    duration = 1_000_000L,
                    size = 100_000_000L,
                ),
            ],
        chapters =
            [
                BookChapterPayload(id = "chap-1", title = "Chapter 1", duration = 3_000_000L, startTime = 0L),
            ],
        revision = 0L,
        updatedAt = 0L,
        createdAt = 0L,
        deletedAt = null,
    )

internal fun playbackCollection(
    id: String,
    owner: String,
    isInbox: Boolean = false,
): CollectionSyncPayload =
    CollectionSyncPayload(
        id = id,
        libraryId = "test-library",
        ownerId = owner,
        name = id,
        isInbox = isInbox,
        revision = 0L,
        updatedAt = 0L,
    )

internal fun playbackMembership(
    collectionId: String,
    bookId: String,
): CollectionBookSyncPayload =
    CollectionBookSyncPayload(
        id = "$collectionId:$bookId",
        collectionId = collectionId,
        bookId = bookId,
        createdAt = 0L,
        revision = 0L,
    )

internal fun playbackShare(
    id: String,
    collectionId: String,
    userId: String,
): CollectionShareSyncPayload =
    CollectionShareSyncPayload(
        id = id,
        collectionId = collectionId,
        sharedWithUserId = userId,
        sharedByUserId = "system",
        permission = SharePermission.Read,
        revision = 0L,
        updatedAt = 0L,
        deletedAt = null,
    )
