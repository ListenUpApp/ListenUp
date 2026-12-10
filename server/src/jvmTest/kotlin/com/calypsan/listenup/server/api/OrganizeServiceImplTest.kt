package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.organize.OrganizePreset
import com.calypsan.listenup.api.dto.organize.OrganizeRunEvent
import com.calypsan.listenup.api.dto.organize.OrganizeSettingsDto
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.LibraryWriteError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.streaming.RpcEvent
import com.calypsan.listenup.api.sync.BookAudioFilePayload
import com.calypsan.listenup.api.sync.BookContributorPayload
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.auth.UserPrincipal
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.librarywrite.LibraryWriteBroker
import com.calypsan.listenup.server.librarywrite.SelfWriteRegistry
import com.calypsan.listenup.server.librarywrite.SqlLibraryRootProvider
import com.calypsan.listenup.server.librarywrite.WriteJournal
import com.calypsan.listenup.server.librarywrite.tempJournalDir
import com.calypsan.listenup.server.logging.ListenUpLoggerFactory
import com.calypsan.listenup.server.organize.MoveManifestExecutor
import com.calypsan.listenup.server.organize.OrganizePlanBuilder
import com.calypsan.listenup.server.organize.OrganizeRunState
import com.calypsan.listenup.server.organize.OrganizerSettingsStore
import com.calypsan.listenup.server.services.BookRepository
import com.calypsan.listenup.server.services.LibraryLayoutLock
import com.calypsan.listenup.server.services.ContributorRepository
import com.calypsan.listenup.server.services.GenreRepository
import com.calypsan.listenup.server.services.LibraryRegistry
import com.calypsan.listenup.server.services.SeriesRepository
import com.calypsan.listenup.server.settings.ServerSettingsRepository
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.bookPayloadFixture
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.slf4j.event.Level

private const val RUN_TIMEOUT_MS = 30_000L

/**
 * [OrganizeServiceImpl] — admin gating, settings persistence, preview counts, the save-moment
 * run lifecycle (events to terminal), and the Never Stranded broker-unavailable branch (typed
 * failure, toggle stays off).
 */
class OrganizeServiceImplTest :
    FunSpec({

        fun principalFor(
            userId: String,
            role: UserRole,
        ): PrincipalProvider =
            PrincipalProvider {
                UserPrincipal(UserId(userId), SessionId("session-$userId"), role)
            }

        test("member is denied on every method") {
            withSqlDatabase {
                runTest {
                    val svc = makeOrganizeService(this@withSqlDatabase, principalFor("m1", UserRole.MEMBER))
                    listOf(
                        svc.getSettings() as AppResult<*>,
                        svc.saveSettings(OrganizeSettingsDto()) as AppResult<*>,
                        svc.preview(OrganizeSettingsDto()) as AppResult<*>,
                        svc.saveAndExecute(OrganizeSettingsDto()) as AppResult<*>,
                        svc.resumeRun() as AppResult<*>,
                    ).forEach { result ->
                        val failure = result.shouldBeInstanceOf<AppResult.Failure>()
                        failure.error.shouldBeInstanceOf<AuthError.PermissionDenied>()
                    }
                }
            }
        }

        test("member observing a real run's id sees nothing — observeRun is admin-gated") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-organize-svc-gate-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedAuthor(sql)
                val bookDir = libraryRoot.resolve("messy").also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    runBlocking {
                        seedBook(this@withSqlDatabase, id = "b1", rootRelPath = "messy")
                        val adminSvc =
                            makeOrganizeService(
                                this@withSqlDatabase,
                                principalFor("a1", UserRole.ADMIN),
                                runScope = scope,
                            )
                        val runId =
                            (
                                adminSvc.saveAndExecute(
                                    OrganizeSettingsDto(preset = OrganizePreset.AUTHOR_TITLE),
                                ) as AppResult.Success
                            ).data
                        // Drain to terminal as admin so the run's replayed history is complete —
                        // exactly what a member would otherwise receive through the replay.
                        withTimeout(RUN_TIMEOUT_MS) { adminSvc.observeRun(runId).toList() }

                        val memberSvc = adminSvc.copyWith(principalFor("m1", UserRole.MEMBER))
                        memberSvc.observeRun(runId).toList() shouldBe emptyList()
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("getSettings returns defaults when never configured") {
            withSqlDatabase {
                runTest {
                    val svc = makeOrganizeService(this@withSqlDatabase, principalFor("a1", UserRole.ADMIN))
                    (svc.getSettings() as AppResult.Success).data shouldBe OrganizeSettingsDto()
                }
            }
        }

        test("preview against seeded books returns correct counts without touching disk or settings") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-organize-svc-preview-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedAuthor(sql)
                val bookDir = libraryRoot.resolve("messy").also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")
                runTest {
                    seedBook(this@withSqlDatabase, id = "b1", rootRelPath = "messy")
                    val svc = makeOrganizeService(this@withSqlDatabase, principalFor("a1", UserRole.ADMIN))

                    val preview =
                        (
                            svc.preview(
                                OrganizeSettingsDto(preset = OrganizePreset.AUTHOR_TITLE),
                            ) as AppResult.Success
                        ).data

                    preview.bookCount shouldBe 1
                    preview.fileCount shouldBe 1
                    preview.collisionCount shouldBe 0
                    preview.entries.shouldNotBeEmpty()
                    preview.entries.single().toPath shouldBe "Brandon Sanderson/The Way of Kings"
                    // Preview persists nothing.
                    (svc.getSettings() as AppResult.Success).data shouldBe OrganizeSettingsDto()
                    // And moves nothing.
                    bookDir.resolve("01.m4b").toFile().exists() shouldBe true
                }
            }
        }

        test("saveAndExecute persists settings, runs to terminal Completed, and moves the book") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-organize-svc-run-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedAuthor(sql)
                val bookDir = libraryRoot.resolve("messy").also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    runBlocking {
                        seedBook(this@withSqlDatabase, id = "b1", rootRelPath = "messy")
                        val svc =
                            makeOrganizeService(
                                this@withSqlDatabase,
                                principalFor("a1", UserRole.ADMIN),
                                runScope = scope,
                            )
                        val wanted = OrganizeSettingsDto(preset = OrganizePreset.AUTHOR_TITLE)

                        val runId = (svc.saveAndExecute(wanted) as AppResult.Success).data

                        val events =
                            withTimeout(RUN_TIMEOUT_MS) {
                                svc.observeRun(runId).toList().map { (it as RpcEvent.Data).value }
                            }
                        withClue("events: $events") {
                            events.first().shouldBeInstanceOf<OrganizeRunEvent.Started>()
                            val terminal = events.last().shouldBeInstanceOf<OrganizeRunEvent.Completed>()
                            terminal.movedBooks shouldBe 1
                            terminal.failedBooks shouldBe 0
                        }

                        (svc.getSettings() as AppResult.Success).data shouldBe wanted
                        // Single-file book: the audio file is renamed to match its new folder,
                        // and the stored filename moves with it.
                        libraryRoot
                            .resolve("Brandon Sanderson/The Way of Kings/The Way of Kings.m4b")
                            .toFile()
                            .exists() shouldBe true
                        sql.bookAudioFilesQueries
                            .selectPrimaryFilenameForBook("b1")
                            .executeAsOne() shouldBe "The Way of Kings.m4b"
                        sql.booksQueries
                            .selectById("b1")
                            .executeAsOne()
                            .root_rel_path shouldBe
                            "Brandon Sanderson/The Way of Kings"
                        // Run finished — nothing to resume.
                        (svc.resumeRun() as AppResult.Success).data.shouldBeNull()
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a pass logs its plan, every failed book, and its result — but not every move at INFO") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-organize-svc-log-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedAuthor(sql)
                Files.createDirectories(libraryRoot.resolve("messy")).also { Files.writeString(it.resolve("01.m4b"), "a") }
                Files.createDirectories(libraryRoot.resolve("messy2")).also { Files.writeString(it.resolve("02.m4b"), "b") }
                // b2's destination file already exists: the broker refuses an ambiguous move, so
                // exactly one book of the two fails.
                Files
                    .createDirectories(libraryRoot.resolve("Brandon Sanderson/Words of Radiance"))
                    .also { Files.writeString(it.resolve("Words of Radiance.m4b"), "someone else's") }
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val capture = ListenUpLoggerFactory.installTestCapture()
                try {
                    runBlocking {
                        seedBook(this@withSqlDatabase, id = "b1", rootRelPath = "messy")
                        seedBook(
                            this@withSqlDatabase,
                            id = "b2",
                            rootRelPath = "messy2",
                            title = "Words of Radiance",
                            audioFileId = "af2",
                            audioFilename = "02.m4b",
                        )
                        val svc = makeOrganizeService(this@withSqlDatabase, principalFor("a1", UserRole.ADMIN), runScope = scope)

                        val settings = OrganizeSettingsDto(preset = OrganizePreset.AUTHOR_TITLE)
                        val runId = (svc.saveAndExecute(settings) as AppResult.Success).data
                        val terminal =
                            withTimeout(RUN_TIMEOUT_MS) {
                                svc.observeRun(runId).toList().map { (it as RpcEvent.Data).value }
                            }.last().shouldBeInstanceOf<OrganizeRunEvent.Completed>()
                        terminal.movedBooks shouldBe 1
                        terminal.failedBooks shouldBe 1
                    }

                    val lines = capture.events.filter { it.loggerName == OrganizeServiceImpl::class.qualifiedName }
                    withClue("organize log lines: ${lines.map { "${it.level} ${it.message}" }}") {
                        val info = lines.filter { it.level == Level.INFO }
                        info.size shouldBe 2
                        info[0].message shouldContain "2 books planned"
                        info[1].message shouldContain "1 moved"
                        info[1].message shouldContain "1 failed"

                        val warning = lines.single { it.level == Level.WARN }
                        warning.message shouldContain "b2"
                        warning.message shouldContain "messy2"
                        warning.message shouldContain "Brandon Sanderson/Words of Radiance"
                        warning.message shouldContain "LIBRARY_WRITE_UNAVAILABLE"
                        warning.message shouldContain "ambiguous move"

                        lines.single { it.level == Level.DEBUG }.message shouldContain "b1"
                    }
                } finally {
                    ListenUpLoggerFactory.removeTestCapture()
                    scope.cancel()
                }
            }
        }

        test("unwritable library root: saveAndExecute fails typed and persists nothing") {
            withSqlDatabase {
                // Root path that doesn't exist — the broker probe reports Unavailable.
                sql.seedTestLibraryAndFolder(folderPath = "/nonexistent/listenup-organize-root")
                runTest {
                    val svc = makeOrganizeService(this@withSqlDatabase, principalFor("a1", UserRole.ADMIN))

                    val result = svc.saveAndExecute(OrganizeSettingsDto(preset = OrganizePreset.FLAT_TITLE))

                    val failure = result.shouldBeInstanceOf<AppResult.Failure>()
                    failure.error.shouldBeInstanceOf<LibraryWriteError.Unavailable>()
                    (svc.getSettings() as AppResult.Success).data shouldBe OrganizeSettingsDto()
                }
            }
        }

        test("saveSettings persists the schema, starts no run, and needs no writable root") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder(folderPath = "/nonexistent/listenup-organize-root")
                runTest {
                    val svc = makeOrganizeService(this@withSqlDatabase, principalFor("a1", UserRole.ADMIN))
                    val wanted = OrganizeSettingsDto(preset = OrganizePreset.FLAT_TITLE)

                    // Recording rules touches no files, so an unreachable disk is no reason to
                    // refuse — Never Stranded.
                    val result = svc.saveSettings(wanted)

                    result.shouldBeInstanceOf<AppResult.Success<*>>()
                    (svc.getSettings() as AppResult.Success).data shouldBe wanted
                    (svc.resumeRun() as AppResult.Success).data.shouldBeNull()
                }
            }
        }

        test("saveSettings moves not one file") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-organize-svc-save-only-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedAuthor(sql)
                val bookDir = libraryRoot.resolve("messy").also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")
                runTest {
                    seedBook(this@withSqlDatabase, id = "b1", rootRelPath = "messy")
                    val svc = makeOrganizeService(this@withSqlDatabase, principalFor("a1", UserRole.ADMIN))

                    svc
                        .saveSettings(OrganizeSettingsDto(preset = OrganizePreset.AUTHOR_TITLE))
                        .shouldBeInstanceOf<AppResult.Success<*>>()

                    bookDir.resolve("01.m4b").toFile().exists() shouldBe true
                    sql.booksQueries
                        .selectById("b1")
                        .executeAsOne()
                        .root_rel_path shouldBe "messy"
                    (svc.resumeRun() as AppResult.Success).data.shouldBeNull()
                }
            }
        }
    })

/** Builds an [OrganizeServiceImpl] over the test db with a real broker/executor graph. */
private fun SqlTestDatabases.makeOrganizeService(
    db: SqlTestDatabases,
    principal: PrincipalProvider,
    runScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
): OrganizeServiceImpl {
    val bus = ChangeBus()
    val registry = SyncRegistry()
    val bookRepository =
        BookRepository(
            db = db.sql,
            driver = db.driver,
            bus = bus,
            registry = registry,
            contributorRepository = ContributorRepository(db.sql, bus, registry),
            seriesRepository = SeriesRepository(db.sql, bus, registry),
            genreRepository = GenreRepository(db.sql, bus, registry),
        )
    val broker = LibraryWriteBroker(SelfWriteRegistry { 0L }, WriteJournal(tempJournalDir()), SqlLibraryRootProvider(db.sql))
    return OrganizeServiceImpl(
        settingsStore = OrganizerSettingsStore(ServerSettingsRepository(db.sql, default = defaultRegistrationPolicy())),
        planBuilder = OrganizePlanBuilder(db.sql),
        executor = MoveManifestExecutor(broker, bookRepository, LibraryLayoutLock()),
        broker = broker,
        libraryRegistry = LibraryRegistry(db.sql),
        sql = db.sql,
        runState = OrganizeRunState(),
        runScope = runScope,
        principal = principal,
    )
}

private fun defaultRegistrationPolicy() = com.calypsan.listenup.api.dto.auth.RegistrationPolicy.CLOSED

private fun seedAuthor(sql: ListenUpDatabase) {
    sql.transaction {
        val _ =
            sql.contributorsQueries.insert(
                id = "c1",
                normalized_name = "brandon sanderson",
                name = "Brandon Sanderson",
                sort_name = null,
                revision = 0L,
                created_at = 0L,
                updated_at = 0L,
                deleted_at = null,
                client_op_id = null,
                asin = null,
                description = null,
                image_path = null,
                birth_date = null,
                death_date = null,
                website = null,
            )
    }
}

private suspend fun seedBook(
    db: SqlTestDatabases,
    id: String,
    rootRelPath: String,
    title: String = "The Way of Kings",
    audioFileId: String = "af1",
    audioFilename: String = "01.m4b",
) {
    val bus = ChangeBus()
    val registry = SyncRegistry()
    val repo =
        BookRepository(
            db = db.sql,
            driver = db.driver,
            bus = bus,
            registry = registry,
            contributorRepository = ContributorRepository(db.sql, bus, registry),
            seriesRepository = SeriesRepository(db.sql, bus, registry),
            genreRepository = GenreRepository(db.sql, bus, registry),
        )
    repo
        .upsert(
            bookPayloadFixture(
                id = id,
                title = title,
                rootRelPath = rootRelPath,
                contributors =
                    listOf(
                        BookContributorPayload(
                            id = "c1",
                            name = "Brandon Sanderson",
                            sortName = null,
                            role = "author",
                            creditedAs = null,
                        ),
                    ),
                audioFiles =
                    listOf(
                        BookAudioFilePayload(
                            id = audioFileId,
                            index = 0,
                            filename = audioFilename,
                            format = "m4b",
                            codec = "aac",
                            duration = 1_000L,
                            size = 1_000L,
                        ),
                    ),
            ),
        ).shouldSucceed()
}
