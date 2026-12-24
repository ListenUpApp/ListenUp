package com.calypsan.listenup.server.organize

import com.calypsan.listenup.api.dto.BookContributorInput
import com.calypsan.listenup.api.dto.organize.OrganizePreset
import com.calypsan.listenup.api.dto.organize.OrganizeSettingsDto
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.api.sync.BookAudioFilePayload
import com.calypsan.listenup.api.sync.BookContributorPayload
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.server.api.LandsAfterTransaction
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.librarywrite.LibraryWriteBroker
import com.calypsan.listenup.server.librarywrite.SelfWriteRegistry
import com.calypsan.listenup.server.librarywrite.SqlLibraryRootProvider
import com.calypsan.listenup.server.librarywrite.WriteJournal
import com.calypsan.listenup.server.librarywrite.tempJournalDir
import com.calypsan.listenup.server.logging.ListenUpLoggerFactory
import com.calypsan.listenup.server.services.BookRepository
import com.calypsan.listenup.server.services.LibraryLayoutLock
import com.calypsan.listenup.server.services.ContributorRepository
import com.calypsan.listenup.server.services.GenreRepository
import com.calypsan.listenup.server.services.SeriesRepository
import com.calypsan.listenup.server.services.makeBookServiceAndRepo
import com.calypsan.listenup.server.settings.ServerSettingsRepository
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.bookPayloadFixture
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.time.Duration.Companion.seconds
import org.slf4j.event.Level

/**
 * [OrganizeOnEditRelocator] — the metadata-edit hook, and the one rule that makes always-on
 * organization safe: **conformance is maintained, never imposed**. A book that was already at its
 * canonical path before the edit is kept there afterwards; a book its owner filed somewhere else
 * is left alone, however much the edit changed what the rules would produce for it.
 *
 * Drives the relocator directly (the `BookServiceImpl` call sites are one-line notifications).
 */
class OrganizeOnEditRelocatorTest :
    FunSpec({

        test("a book that WAS canonical before the edit is kept canonical after it") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-relocate-canonical-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedAuthorRow(sql)
                // Already filed by the rules: Author/Title under AUTHOR_TITLE.
                val bookDir =
                    libraryRoot.resolve("Brandon Sanderson/Elantris").also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    runBlocking {
                        val repo = makeBookRepository(this@withSqlDatabase)
                        val preEdit =
                            bookPayload(title = "Elantris", rootRelPath = "Brandon Sanderson/Elantris")
                        repo.upsert(preEdit)
                        // The edit itself: the title changes; the path has not caught up yet.
                        repo.upsert(
                            bookPayload(title = "The Way of Kings", rootRelPath = "Brandon Sanderson/Elantris"),
                        )
                        val relocator = makeRelocator(this@withSqlDatabase, repo, scope)

                        relocator.onBookEdited(BookId("b1"), preEdit)

                        eventually(10.seconds) {
                            sql.booksQueries
                                .selectById("b1")
                                .executeAsOne()
                                .root_rel_path shouldBe "Brandon Sanderson/The Way of Kings"
                            // Single-file book: the audio file takes the folder's name too.
                            libraryRoot
                                .resolve("Brandon Sanderson/The Way of Kings/The Way of Kings.m4b")
                                .toFile()
                                .exists() shouldBe true
                        }
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a book that was NOT canonical before the edit is left exactly where its owner put it") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-relocate-untouched-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedAuthorRow(sql)
                val bookDir = libraryRoot.resolve("messy").also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    runBlocking {
                        val repo = makeBookRepository(this@withSqlDatabase)
                        // Filed by hand under `messy/` — never under the organizer's care.
                        val preEdit = bookPayload(title = "Elantris", rootRelPath = "messy")
                        repo.upsert(preEdit)
                        repo.upsert(bookPayload(title = "The Way of Kings", rootRelPath = "messy"))
                        val relocator = makeRelocator(this@withSqlDatabase, repo, scope)

                        relocator.onBookEdited(BookId("b1"), preEdit)
                        delay(1_000) // well past the debounce — nothing should have happened

                        sql.booksQueries
                            .selectById("b1")
                            .executeAsOne()
                            .root_rel_path shouldBe "messy"
                        bookDir.resolve("01.m4b").toFile().exists() shouldBe true
                        libraryRoot.resolve("Brandon Sanderson").toFile().exists() shouldBe false
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("a failed relocation logs the error code and its detail") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-relocate-fails-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedAuthorRow(sql)
                val bookDir =
                    libraryRoot.resolve("Brandon Sanderson/Elantris").also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")
                // The destination is already taken, so the move is refused as ambiguous.
                Files
                    .createDirectories(libraryRoot.resolve("Brandon Sanderson/The Way of Kings"))
                    .also { Files.writeString(it.resolve("The Way of Kings.m4b"), "someone else's") }
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val capture = ListenUpLoggerFactory.installTestCapture()
                try {
                    runBlocking {
                        val repo = makeBookRepository(this@withSqlDatabase)
                        val preEdit =
                            bookPayload(title = "Elantris", rootRelPath = "Brandon Sanderson/Elantris")
                        repo.upsert(preEdit)
                        repo.upsert(
                            bookPayload(title = "The Way of Kings", rootRelPath = "Brandon Sanderson/Elantris"),
                        )
                        val relocator = makeRelocator(this@withSqlDatabase, repo, scope)

                        relocator.onBookEdited(BookId("b1"), preEdit)

                        eventually(10.seconds) {
                            val warning =
                                capture.events.single { event ->
                                    event.loggerName == OrganizeOnEditRelocator::class.qualifiedName &&
                                        event.level == Level.WARN
                                }
                            warning.message shouldContain "b1"
                            warning.message shouldContain "LIBRARY_WRITE_UNAVAILABLE"
                            warning.message shouldContain "ambiguous move"
                        }
                    }
                } finally {
                    ListenUpLoggerFactory.removeTestCapture()
                    scope.cancel()
                }
            }
        }

        test("one Save that sends several edits keeps the book canonical — the FIRST pre-edit state decides") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-relocate-coalesced-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedAuthorRow(sql)
                val bookDir =
                    libraryRoot.resolve("Brandon Sanderson/Elantris").also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                try {
                    runBlocking {
                        val repo = makeBookRepository(this@withSqlDatabase)
                        val preEdit =
                            bookPayload(title = "Elantris", rootRelPath = "Brandon Sanderson/Elantris")
                        repo.upsert(preEdit)
                        val relocator = makeRelocator(this@withSqlDatabase, repo, scope, debounceMs = 500)
                        // A client Save is updateBook → setBookContributors → setBookSeries, each its
                        // own RPC. Only the first sees the pre-Save state; the later two already carry
                        // the new title at the old path, which on its own reads as "filed by hand".
                        val midSave =
                            bookPayload(title = "The Way of Kings", rootRelPath = "Brandon Sanderson/Elantris")
                        repo.upsert(midSave)
                        relocator.onBookEdited(BookId("b1"), preEdit)
                        relocator.onBookEdited(BookId("b1"), midSave)
                        relocator.onBookEdited(BookId("b1"), midSave)

                        eventually(10.seconds) {
                            sql.booksQueries
                                .selectById("b1")
                                .executeAsOne()
                                .root_rel_path shouldBe "Brandon Sanderson/The Way of Kings"
                        }
                    }
                } finally {
                    scope.cancel()
                }
            }
        }

        test("an edit during a relocation neither cancels it nor is lost — the book re-plans after it") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-relocate-inflight-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedAuthorRow(sql)
                val bookDir =
                    libraryRoot.resolve("Brandon Sanderson/Elantris").also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val gate = BrokerGate()
                try {
                    runBlocking {
                        val repo = makeBookRepository(this@withSqlDatabase)
                        val preEdit =
                            bookPayload(title = "Elantris", rootRelPath = "Brandon Sanderson/Elantris")
                        repo.upsert(preEdit)
                        val firstEdit =
                            bookPayload(title = "The Way of Kings", rootRelPath = "Brandon Sanderson/Elantris")
                        repo.upsert(firstEdit)
                        val relocator = makeRelocator(this@withSqlDatabase, repo, scope, clock = gate::clock)

                        relocator.onBookEdited(BookId("b1"), preEdit)
                        gate.awaitEntered()

                        // The broker is mid-manifest. A second edit lands now; its pre-edit state is
                        // the half-way book — new title, old path — and both later RPCs of a Save
                        // arrive too.
                        repo.upsert(
                            bookPayload(title = "Words of Radiance", rootRelPath = "Brandon Sanderson/Elantris"),
                        )
                        relocator.onBookEdited(BookId("b1"), firstEdit)
                        relocator.onBookEdited(BookId("b1"), firstEdit)
                        gate.release()

                        eventually(10.seconds) {
                            sql.booksQueries
                                .selectById("b1")
                                .executeAsOne()
                                .root_rel_path shouldBe "Brandon Sanderson/Words of Radiance"
                            libraryRoot
                                .resolve("Brandon Sanderson/Words of Radiance/Words of Radiance.m4b")
                                .toFile()
                                .exists() shouldBe true
                            libraryRoot.resolve("Brandon Sanderson/The Way of Kings").toFile().exists() shouldBe false
                            libraryRoot.resolve("Brandon Sanderson/Elantris").toFile().exists() shouldBe false
                        }
                    }
                } finally {
                    gate.release()
                    scope.cancel()
                }
            }
        }

        // A run that files the book before the edit is written leaves it in the organizer's care, so the edit's own
        // move follows. One that files it just after leaves a book the edit saw at `messy`: it stays as filed.
        for ([nth, settledPath] in [1 to "Robin Hobb/Elantris", 2 to "Brandon Sanderson/Elantris"]) {
            test("an edit never puts back the path a full run just changed (run lands after step $nth of the edit)") {
                withSqlDatabase {
                    val libraryRoot = Files.createTempDirectory("listenup-relocate-crossing-")
                    sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                    seedAuthorRow(sql)
                    seedAuthorRow(sql, id = "c2", name = "Robin Hobb")
                    val messy = libraryRoot.resolve("messy").also { Files.createDirectories(it) }
                    Files.writeString(messy.resolve("01.m4b"), "a")
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                    try {
                        runBlocking {
                            val organizing = makeBookRepository(this@withSqlDatabase)
                            organizing.upsert(bookPayload(title = "Elantris", rootRelPath = "messy"))
                            val filed = "Brandon Sanderson/Elantris"
                            val crossed =
                                LandsAfterTransaction(sql, nth) {
                                    Files.createDirectories(libraryRoot.resolve("Brandon Sanderson"))
                                    Files.move(messy, libraryRoot.resolve(filed))
                                    organizing.moveRootRelPath(BookId("b1"), filed).shouldSucceed()
                                }
                            val [service, _] =
                                makeBookServiceAndRepo(
                                    SqlTestDatabases(sql = crossed, driver = driver),
                                    organizeRelocator = makeRelocator(this@withSqlDatabase, organizing, scope),
                                )

                            service
                                .setBookContributors(
                                    BookId("b1"),
                                    [
                                        BookContributorInput(
                                            id = ContributorId("c2"),
                                            name = "Robin Hobb",
                                            role = "author",
                                            position = 0,
                                        ),
                                    ],
                                ).shouldSucceed()

                            crossed.hasLanded shouldBe true
                            eventually(10.seconds) {
                                sql.booksQueries
                                    .selectById("b1")
                                    .executeAsOne()
                                    .root_rel_path shouldBe settledPath
                                libraryRoot.resolve(settledPath).toFile().exists() shouldBe true
                            }
                        }
                    } finally {
                        scope.cancel()
                    }
                }
            }
        }
    })

/**
 * Parks the first broker manifest mid-flight: the broker stamps its self-write claims from the
 * registry's clock, so the first clock read blocks until [release]. Every later read passes.
 */
private class BrokerGate {
    private val first = AtomicBoolean(true)
    private val entered = CountDownLatch(1)
    private val released = CountDownLatch(1)

    fun clock(): Long {
        if (first.getAndSet(false)) {
            entered.countDown()
            released.await(10, TimeUnit.SECONDS)
        }
        return 0L
    }

    fun awaitEntered() {
        check(entered.await(10, TimeUnit.SECONDS)) { "the relocation never reached the broker" }
    }

    fun release() = released.countDown()
}

/** A relocator over the real broker/executor graph, with the AUTHOR_TITLE schema persisted. */
private suspend fun makeRelocator(
    db: SqlTestDatabases,
    repo: BookRepository,
    scope: CoroutineScope,
    debounceMs: Long = 50,
    clock: () -> Long = { 0L },
): OrganizeOnEditRelocator {
    val store = OrganizerSettingsStore(ServerSettingsRepository(db.sql, default = RegistrationPolicy.CLOSED))
    store.set(OrganizeSettingsDto(preset = OrganizePreset.AUTHOR_TITLE))
    return OrganizeOnEditRelocator(
        settingsStore = store,
        planBuilder = OrganizePlanBuilder(db.sql),
        executor =
            MoveManifestExecutor(
                LibraryWriteBroker(
                    SelfWriteRegistry(clock),
                    WriteJournal(tempJournalDir()),
                    SqlLibraryRootProvider(db.sql),
                ),
                repo,
                LibraryLayoutLock(),
            ),
        scope = scope,
        debounceMs = debounceMs,
    )
}

private fun makeBookRepository(db: SqlTestDatabases): BookRepository {
    val bus = ChangeBus()
    val registry = SyncRegistry()
    return BookRepository(
        db = db.sql,
        driver = db.driver,
        bus = bus,
        registry = registry,
        contributorRepository = ContributorRepository(db.sql, bus, registry),
        seriesRepository = SeriesRepository(db.sql, bus, registry),
        genreRepository = GenreRepository(db.sql, bus, registry),
    )
}

private fun seedAuthorRow(
    sql: ListenUpDatabase,
    id: String = "c1",
    name: String = "Brandon Sanderson",
) {
    sql.transaction {
        val _ =
            sql.contributorsQueries.insert(
                id = id,
                normalized_name = name.lowercase(),
                name = name,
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

/** One single-file book by Brandon Sanderson — the shape both cases seed and edit. */
private fun bookPayload(
    title: String,
    rootRelPath: String,
): BookSyncPayload =
    bookPayloadFixture(
        id = "b1",
        title = title,
        rootRelPath = rootRelPath,
        contributors =
            [
                BookContributorPayload(
                    id = "c1",
                    name = "Brandon Sanderson",
                    sortName = null,
                    role = "author",
                    creditedAs = null,
                ),
            ],
        audioFiles =
            [
                BookAudioFilePayload(
                    id = "af1",
                    index = 0,
                    filename = "01.m4b",
                    format = "m4b",
                    codec = "aac",
                    duration = 1_000L,
                    size = 1_000L,
                ),
            ],
    )
