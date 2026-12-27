package com.calypsan.listenup.server.api

import app.cash.sqldelight.TransactionWithReturn
import com.calypsan.listenup.api.dto.BookContributorInput
import com.calypsan.listenup.api.dto.BookGenreInput
import com.calypsan.listenup.api.dto.BookSeriesInput
import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.api.dto.ChapterInput
import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.api.error.BookError
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.metadata.FieldSourceKind
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookAudioFilePayload
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.api.sync.CoverPayload
import com.calypsan.listenup.api.sync.CoverSource
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.GenreId
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.librarywrite.LibraryWriteBroker
import com.calypsan.listenup.server.librarywrite.SelfWriteRegistry
import com.calypsan.listenup.server.librarywrite.SqlLibraryRootProvider
import com.calypsan.listenup.server.librarywrite.WriteJournal
import com.calypsan.listenup.server.librarywrite.tempJournalDir
import com.calypsan.listenup.server.services.BookRepository
import com.calypsan.listenup.server.services.makeBookRepo
import com.calypsan.listenup.server.services.makeBookServiceAndRepo
import com.calypsan.listenup.server.services.LibraryLayoutLock
import com.calypsan.listenup.server.settings.ServerSettingsRepository
import com.calypsan.listenup.server.sidecar.SidecarAssembler
import com.calypsan.listenup.server.sidecar.SidecarWriteStateRepository
import com.calypsan.listenup.server.sidecar.SidecarWriter
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.bookPayloadFixture
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.shouldFailWith
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull

private val BOOK = BookId("b1")
private const val RIVAL_TITLE = "Renamed by someone else"

/** Long enough for a rival write that nothing blocks; one that is blocked is still waiting after it. */
private val UNBLOCKED_WRITE = 500.milliseconds

/**
 * A person's edit to a book is never lost: not to another edit made at the same moment, not to a write that fails
 * halfway, and it never brings back a book that was deleted meanwhile.
 *
 * The other request is made to land after each transaction of the edit in turn, so every gap between a read and
 * the write that depends on it is tried, wherever the implementation leaves one.
 */
class BookServiceImplAtomicEditTest :
    FunSpec({

        EDITS.forEach { edit ->
            test("${edit.name} keeps a change that lands while it runs") {
                val landings =
                    landAfterEachTransaction(edit, rival = { service, _ -> service.rename() }) { result, book ->
                        result.shouldSucceed()
                        edit.isIn(book) shouldBe true
                        book.title shouldBe RIVAL_TITLE
                        book.fieldProvenance[BookField.TITLE]?.kind shouldBe FieldSourceKind.USER
                    }
                landings shouldBeGreaterThan 0
            }

            test("${edit.name} does not bring back a book deleted while it runs") {
                val landings =
                    landAfterEachTransaction(edit, rival = { _, repo -> repo.softDelete(BOOK).shouldSucceed() }) { _, book ->
                        book.deletedAt.shouldNotBeNull()
                    }
                landings shouldBeGreaterThan 0
            }

            test("${edit.name} answers NotFound for a deleted book and leaves it deleted") {
                withEditableBook {
                    val [service, repo] = makeBookServiceAndRepo(this)
                    runTest {
                        repo.softDelete(BOOK).shouldSucceed()

                        edit.run(service).shouldFailWith<BookError.NotFound>()

                        repo
                            .findById(BOOK)
                            .shouldNotBeNull()
                            .deletedAt
                            .shouldNotBeNull()
                    }
                }
            }
        }

        test("two edits made at the same moment are both kept") {
            for (nth in 1..2) {
                withEditableBook {
                    val [rivalService, repo] = makeBookServiceAndRepo(this)
                    val crossed = RivalArrivesInTransaction(sql, nth) { rivalService.rename() }
                    val [service, _] = makeBookServiceAndRepo(SqlTestDatabases(sql = crossed, driver = driver))
                    runBlocking {
                        service.updateBook(BOOK, BookUpdate(description = "Edited")).shouldSucceed()
                        crossed.awaitRival()

                        val book = repo.findById(BOOK).shouldNotBeNull()
                        withClue("the other edit arrived during transaction $nth") {
                            book.description shouldBe "Edited"
                            book.title shouldBe RIVAL_TITLE
                        }
                    }
                }
            }
        }

        test("a refused edit leaves the book exactly as it was") {
            withEditableBook {
                val [service, repo] = makeBookServiceAndRepo(this)
                runTest {
                    val before = repo.findById(BOOK).shouldNotBeNull()

                    service
                        .setBookChapters(BOOK, [ChapterInput(id = "c", title = "Late", startTime = 10_000L, duration = 1L)])
                        .shouldFailWith<BookError.InvalidInput>()
                    service
                        .setBookGenres(BOOK, [BookGenreInput(GenreId("g-new")), BookGenreInput(GenreId("g-unknown"))])
                        .shouldFailWith<BookError.InvalidInput>()

                    repo.findById(BOOK) shouldBe before
                }
            }
        }

        test("a genre edit whose book write fails changes neither the genres nor the book") {
            withEditableBook {
                val [service, repo] = makeBookServiceAndRepo(this)
                runTest {
                    service.setBookGenres(BOOK, [BookGenreInput(GenreId("g-old"))]).shouldSucceed()
                    val before = repo.findById(BOOK).shouldNotBeNull()
                    val _ =
                        driver.execute(
                            null,
                            "CREATE TRIGGER refuse_book_write BEFORE UPDATE ON books BEGIN SELECT RAISE(ABORT, 'refused'); END",
                            0,
                        )

                    val _ = shouldThrowAny { service.setBookGenres(BOOK, [BookGenreInput(GenreId("g-new"))]) }

                    val after = repo.findById(BOOK).shouldNotBeNull()
                    after.genres.map { it.id } shouldContainExactly ["g-old"]
                    after.revision shouldBe before.revision
                }
            }
        }

        EDITS.filter { it.isInSidecar }.forEach { edit ->
            test("${edit.name} is written through to the book's listenup.json") {
                val library = Files.createTempDirectory("atomic-edit-sidecar-")
                val bookFolder = Files.createDirectories(library.resolve("books/b1"))
                withEditableBook(libraryPath = library.toString()) {
                    runTest {
                        val writer = sidecarWriter(this)
                        val [service, _] = makeBookServiceAndRepo(this@withEditableBook, sidecarWriter = writer)

                        edit.run(service).shouldSucceed()
                        writer.awaitQuiescent()

                        Files.exists(bookFolder.resolve(SidecarWriter.SIDECAR_FILENAME)) shouldBe true
                    }
                }
            }
        }
    })

/** One way a person edits a book, and how to tell the edit is in the book. */
private data class Edit(
    val name: String,
    val isInSidecar: Boolean = true,
    val run: suspend (BookServiceImpl) -> AppResult<Unit>,
    val isIn: (BookSyncPayload) -> Boolean,
)

private val EDITS: List<Edit> =
    [
        Edit(
            name = "updateBook",
            run = { it.updateBook(BOOK, BookUpdate(description = "Edited", addedAt = 77L)) },
            isIn = { it.description == "Edited" && it.createdAt == 77L },
        ),
        Edit(
            name = "setBookContributors",
            run = {
                it.setBookContributors(BOOK, [BookContributorInput(name = "Robin Hobb", role = "author", position = 0)])
            },
            isIn = { book -> book.contributors.map { it.name } == listOf("Robin Hobb") },
        ),
        Edit(
            name = "setBookSeries",
            run = { it.setBookSeries(BOOK, [BookSeriesInput(name = "Farseer", position = 1.0)]) },
            isIn = { book -> book.series.map { it.name } == listOf("Farseer") },
        ),
        Edit(
            name = "setBookChapters",
            run = {
                it.setBookChapters(BOOK, [ChapterInput(id = "c", title = "Edited", startTime = 0L, duration = 10_000L)])
            },
            isIn = { book -> book.chapters.map { it.title } == listOf("Edited") },
        ),
        Edit(
            name = "setBookTierLabels",
            run = { it.setBookTierLabels(BOOK, bookTierLabel = "Volume", partTierLabel = null) },
            isIn = { it.bookTierLabel == "Volume" },
        ),
        Edit(
            name = "setBookGenres",
            run = { it.setBookGenres(BOOK, [BookGenreInput(GenreId("g-new"))]) },
            isIn = { book ->
                book.genres.map { it.id } == listOf("g-new") &&
                    book.fieldProvenance[BookField.GENRES]?.kind == FieldSourceKind.USER
            },
        ),
        Edit(
            name = "deleteBookCover",
            isInSidecar = false,
            run = { it.deleteBookCover(BOOK) },
            isIn = { it.cover == null },
        ),
    ]

private suspend fun BookServiceImpl.rename() = updateBook(BOOK, BookUpdate(title = RIVAL_TITLE)).shouldSucceed()

/**
 * Runs [edit] once for every transaction it opens, on a fresh book each time, with [rival] landing right after
 * that transaction. [check] sees the edit's answer and the book as stored. Returns how many times it landed.
 */
private fun landAfterEachTransaction(
    edit: Edit,
    rival: suspend (BookServiceImpl, BookRepository) -> Unit,
    check: (AppResult<Unit>, BookSyncPayload) -> Unit,
): Int =
    generateSequence(1) { it + 1 }
        .takeWhile { nth ->
            var hasLanded = false
            withEditableBook {
                val [rivalService, repo] = makeBookServiceAndRepo(this)
                val crossed = LandsAfterTransaction(sql, nth) { rival(rivalService, repo) }
                val [service, _] = makeBookServiceAndRepo(SqlTestDatabases(sql = crossed, driver = driver))
                runTest {
                    val result = edit.run(service)
                    hasLanded = crossed.hasLanded
                    if (hasLanded) {
                        withClue("the other request landed after transaction $nth") {
                            check(result, repo.findById(BOOK).shouldNotBeNull())
                        }
                    }
                }
            }
            hasLanded
        }.count()

/**
 * [db], with [rival] starting on another connection while its [nth] transaction is about to commit. The
 * transaction waits for a rival that can finish; one that is locked out finishes after it.
 */
private class RivalArrivesInTransaction(
    private val db: ListenUpDatabase,
    private val nth: Int,
    private val rival: suspend () -> Unit,
) : ListenUpDatabase by db {
    private var opened = 0
    private var running: Job? = null

    override fun <R> transactionWithResult(
        noEnclosing: Boolean,
        bodyWithReturn: TransactionWithReturn<R>.() -> R,
    ): R =
        db.transactionWithResult(noEnclosing) {
            val result = bodyWithReturn()
            if (++opened == nth) {
                val started = CoroutineScope(Dispatchers.IO).launch { rival() }
                running = started
                runBlocking { withTimeoutOrNull(UNBLOCKED_WRITE) { started.join() } }
            }
            result
        }

    suspend fun awaitRival() = running.shouldNotBeNull().join()
}

/** A library with one ten-second book that has a cover beside its audio, and two genres to pick from. */
private fun withEditableBook(
    libraryPath: String = "/tmp/test-library",
    block: SqlTestDatabases.() -> Unit,
) = withSqlDatabase {
    sql.seedTestLibraryAndFolder(folderPath = libraryPath)
    for (genre in ["old", "new"]) {
        val _ =
            driver.execute(
                null,
                "INSERT INTO genres (id, name, slug, path, depth, sort_order, revision, created_at, updated_at) " +
                    "VALUES ('g-$genre', '$genre', '$genre', '/$genre', 0, 0, 0, 0, 0)",
                0,
            )
    }
    runBlocking {
        makeBookRepo(this@withSqlDatabase)
            .upsert(
                bookPayloadFixture(
                    id = BOOK.value,
                    title = "Elantris",
                    cover = CoverPayload(source = CoverSource.FILESYSTEM, hash = "hash"),
                    audioFiles =
                        [
                            BookAudioFilePayload(
                                id = "af1",
                                index = 0,
                                filename = "01.m4b",
                                format = "m4b",
                                codec = "aac",
                                duration = 10_000L,
                                size = 1L,
                            ),
                        ],
                ),
            ).shouldSucceed()
    }
    block()
}

private fun SqlTestDatabases.sidecarWriter(scope: CoroutineScope): SidecarWriter =
    SidecarWriter(
        db = sql,
        assembler = SidecarAssembler(),
        broker = LibraryWriteBroker(SelfWriteRegistry { 0L }, WriteJournal(tempJournalDir()), SqlLibraryRootProvider(sql)),
        writeState = SidecarWriteStateRepository(sql),
        settings = ServerSettingsRepository(sql, RegistrationPolicy.CLOSED),
        layoutLock = LibraryLayoutLock(),
        scope = scope,
    )
