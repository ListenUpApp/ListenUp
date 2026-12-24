package com.calypsan.listenup.server.organize

import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.server.db.DatabaseUnderLoad
import com.calypsan.listenup.server.db.HANG_LIMIT
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.scanner.ScannedLibrary
import com.calypsan.listenup.server.scanner.audioLibrary
import com.calypsan.listenup.server.scanner.newBookRepository
import com.calypsan.listenup.server.scanner.scannedLibrary
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.bookPayloadFixture
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.shouldSucceed
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * A plan reads the database once and then works from what it read: a slow drive must hold up neither
 * other writers nor a restore, and no answer may change halfway through a plan.
 */
class OrganizePlanSnapshotTest :
    FunSpec({
        val settings = OrganizerSettings(preset = StructurePreset.AUTHOR_TITLE)
        val libraryId = LibraryId("test-library")

        test("planning a library looks at no file while a transaction is open") {
            scannedLibrary(audioLibrary { audio("Messy/One.m4b", sizeBytes = 11) }) {
                repo.upsert(onlyBook().copy(contributors = [], title = "Renamed")).shouldSucceed()

                val plan = OrganizePlanBuilder(databaseWithoutDisk()).build(libraryId, settings)

                plan.entries.map { it.toRootRelPath } shouldBe ["Unknown Author/Renamed"]
            }
        }

        test("planning one book looks at no file while a transaction is open") {
            scannedLibrary(audioLibrary { audio("Messy/One.m4b", sizeBytes = 11) }) {
                val book = onlyBook()
                repo.upsert(book.copy(contributors = [], title = "Renamed")).shouldSucceed()

                val entry = OrganizePlanBuilder(databaseWithoutDisk()).buildForBook(BookId(book.id), settings)

                entry.shouldNotBeNull().toRootRelPath shouldBe "Unknown Author/Renamed"
            }
        }

        test("a restore asked for while a library is being planned goes ahead, and the plan is finished without the database") {
            val hasRead = CountDownLatch(1)
            var onTransactionEnd = {}
            DatabaseUnderLoad(wrapDriver = { WatchedTransactions(it, onEnd = { onTransactionEnd() }) }).use { database ->
                val root = Files.createTempDirectory("listenup-plan-restore-")
                Files.writeString(Files.createDirectories(root.resolve("messy")).resolve("01.m4b"), "a")
                database.db.seedTestLibraryAndFolder(folderPath = root.toString())
                runTest {
                    SqlTestDatabases(database.db, database.handle.sqlDriver)
                        .newBookRepository()
                        .upsert(bookPayloadFixture(id = "b1", title = "Renamed", rootRelPath = "messy"))
                        .shouldSucceed()
                    onTransactionEnd = hasRead::countDown

                    // The plan resumes on this test's own thread, which goes nowhere until it is awaited.
                    val plan = async { OrganizePlanBuilder(database.db).build(libraryId, settings) }
                    runCurrent()
                    hasRead.await(HANG_LIMIT.inWholeSeconds, TimeUnit.SECONDS) shouldBe true
                    database.handle.closePool(HANG_LIMIT) shouldBe true

                    plan.await().entries.map { it.toRootRelPath } shouldBe ["Unknown Author/Renamed"]
                }
            }
        }

        test("neither plan gives out a path that a deleted book still holds") {
            scannedLibrary(
                audioLibrary {
                    audio("Gone/Gone.m4b", sizeBytes = 11)
                    audio("Messy/One.m4b", sizeBytes = 12)
                },
            ) {
                val gone = bookAt("Gone")
                repo.moveRootRelPath(BookId(gone.id), "Unknown Author/Renamed").shouldSucceed()
                repo.softDelete(BookId(gone.id)).shouldSucceed()
                val book = onlyBook()
                repo.upsert(book.copy(contributors = [], title = "Renamed")).shouldSucceed()
                val builder = OrganizePlanBuilder(databases.sql)

                val fromLibrary = builder.build(libraryId, settings).entries.single()
                val fromBook = builder.buildForBook(BookId(book.id), settings).shouldNotBeNull()

                fromLibrary.toRootRelPath shouldBe "Unknown Author/Renamed (2)"
                fromBook.toRootRelPath shouldBe fromLibrary.toRootRelPath
            }
        }
    })

/** The library's database, taking the library's files away for as long as any transaction on it is open. */
private fun ScannedLibrary.databaseWithoutDisk(): ListenUpDatabase {
    val away = fixture.root.resolveSibling("${fixture.root.fileName}-away")
    return ListenUpDatabase(
        WatchedTransactions(
            driver = databases.driver,
            onBegin = { Files.move(fixture.root, away) },
            onEnd = { Files.move(away, fixture.root) },
        ),
    )
}

/** [driver], reporting when an outermost transaction begins and when it has ended. */
private class WatchedTransactions(
    private val driver: SqlDriver,
    private val onBegin: () -> Unit = {},
    private val onEnd: () -> Unit,
) : SqlDriver by driver {
    override fun newTransaction(): QueryResult<Transacter.Transaction> {
        val nested = driver.currentTransaction() != null
        val transaction = driver.newTransaction().value
        if (!nested) {
            onBegin()
            transaction.afterCommit(onEnd)
            transaction.afterRollback(onEnd)
        }
        return QueryResult.Value(transaction)
    }
}
