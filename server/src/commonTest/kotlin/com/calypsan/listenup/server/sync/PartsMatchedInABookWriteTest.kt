package com.calypsan.listenup.server.sync

import com.calypsan.listenup.api.dto.readingorder.ReadingOrderPartChapter
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookChapterPayload
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.api.sync.ChapterSource
import com.calypsan.listenup.api.sync.ReadingOrderPartSyncPayload
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.ReadingOrderEntryId
import com.calypsan.listenup.server.db.MigrationRunner
import com.calypsan.listenup.server.db.sqldelight.DriverFactory
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.io.deleteRecursively
import com.calypsan.listenup.server.services.BookRepository
import com.calypsan.listenup.server.services.ContributorRepository
import com.calypsan.listenup.server.services.GenreRepository
import com.calypsan.listenup.server.services.SeriesRepository
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.random.Random
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory

private const val MINUTE = 60_000L

/** A book of ten-minute chapters after a preface of [prefaceMs], as a scan stores it; without a preface when that is 0. */
private fun tales(
    prefaceMs: Long = 0,
    totalDuration: Long = prefaceMs + 30 * MINUTE,
    chapterSource: ChapterSource = ChapterSource.EMBEDDED,
): BookSyncPayload {
    val preface = BookChapterPayload(id = "", title = "Preface", duration = prefaceMs, startTime = 0)
    val stories =
        ["The Clockmaker", "Winter Bees", "The Last Lamp"].mapIndexed { i, title ->
            BookChapterPayload(id = "", title = title, duration = 10 * MINUTE, startTime = prefaceMs + i * 10 * MINUTE)
        }
    return BookSyncPayload(
        id = "tales",
        libraryId = LibraryId("library"),
        folderId = FolderId("folder"),
        title = "Tales",
        sortTitle = "Tales",
        subtitle = null,
        description = null,
        publishYear = null,
        publisher = null,
        language = null,
        isbn = null,
        asin = null,
        abridged = false,
        explicit = false,
        hasScanWarning = false,
        totalDuration = totalDuration,
        cover = null,
        rootRelPath = "tales",
        inode = null,
        scannedAt = 1L,
        contributors = [],
        series = [],
        audioFiles = [],
        chapters = if (prefaceMs > 0) [preface] + stories else stories,
        chapterSource = chapterSource,
        revision = 0L,
        updatedAt = 0L,
        createdAt = 0L,
        deletedAt = null,
    )
}

/**
 * Parts are found again in a transaction inside the book write's own, and each platform's driver nests transactions in
 * its own way. So this runs on the JVM and native, against a real database file.
 */
class PartsMatchedInABookWriteTest :
    FunSpec({
        test("a book write moves the parts of the book along, whoever wrote its chapters") {
            val home = Path(SystemTemporaryDirectory, "parts-${Random.nextLong().toString(16)}")
            SystemFileSystem.createDirectories(home)
            val dbPath = Path(home, "listenup.db").toString()
            val _ = MigrationRunner(dbPath).migrate()
            val driver = DriverFactory().createDriver(dbPath)
            try {
                for (row in [
                    "INSERT INTO libraries(id, name, created_at, updated_at, revision) VALUES ('library', 'L', 1, 1, 0)",
                    "INSERT INTO library_folders(id, library_id, root_path, created_at, updated_at, revision) " +
                        "VALUES ('folder', 'library', '/tmp/library', 1, 1, 0)",
                    "INSERT INTO users(id, email, email_normalized, password_hash, role, display_name, status, created_at, " +
                        "updated_at) VALUES ('jess', 'j@x', 'j@x', 'x', 'ROOT', 'Jess', 'ACTIVE', 1, 1)",
                ]) {
                    driver.execute(identifier = null, sql = row, parameters = 0)
                }
                val db = ListenUpDatabase(driver)
                val bus = ChangeBus()
                val registry = SyncRegistry()
                val series = SeriesRepository(db = db, bus = bus, registry = registry)
                val parts = ReadingOrderPartRepository(db = db, bus = bus, registry = registry, driver = driver)
                val books =
                    BookRepository(
                        db = db,
                        bus = bus,
                        registry = registry,
                        driver = driver,
                        contributorRepository = ContributorRepository(db = db, bus = bus, registry = registry),
                        seriesRepository = series,
                        genreRepository = GenreRepository(db = db, bus = bus, registry = registry),
                        readingOrderPartRepository = parts,
                    )
                val coast = series.resolveOrCreate("Lantern Coast")
                driver.execute(
                    identifier = null,
                    sql =
                        "INSERT INTO reading_orders (id, series_id, name, normalized_name, created_by, created_at, " +
                            "updated_at, revision) VALUES ('ro', '${coast.value}', 'O', 'o', 'jess', 1, 1, 1)",
                    parameters = 0,
                )

                suspend fun store(book: BookSyncPayload) = books.upsert(book).shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()

                suspend fun part() = parts.findAny(ReadingOrderEntryId("p1")).shouldNotBeNull()

                store(tales())
                parts
                    .upsert(
                        ReadingOrderPartSyncPayload(
                            id = "p1",
                            readingOrderId = "ro",
                            bookId = "tales",
                            position = 0,
                            name = "Winter",
                            first = ReadingOrderPartChapter(2, "Winter Bees", 10 * MINUTE),
                            last = ReadingOrderPartChapter(3, "The Last Lamp", 20 * MINUTE),
                            endMs = 30 * MINUTE,
                            chaptersLost = false,
                            revision = 0L,
                            updatedAt = 0L,
                            createdAt = 0L,
                            deletedAt = null,
                        ),
                    ).shouldBeInstanceOf<AppResult.Success<ReadingOrderPartSyncPayload>>()

                store(tales(prefaceMs = 5 * MINUTE))
                part().let { part ->
                    [part.first.number, part.last.number, part.endMs] shouldBe [3, 4, 35 * MINUTE]
                }

                store(tales(prefaceMs = 5 * MINUTE, chapterSource = ChapterSource.USER))
                store(tales(totalDuration = 36 * MINUTE))
                part().let { part ->
                    [part.first.number, part.last.number, part.endMs] shouldBe [3, 4, 36 * MINUTE]
                }
            } finally {
                driver.close()
                deleteRecursively(home)
            }
        }
    })
