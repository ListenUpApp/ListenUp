package com.calypsan.listenup.server.organize

import com.calypsan.listenup.api.error.LibraryWriteError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.server.librarywrite.LibraryWriteBroker
import com.calypsan.listenup.server.librarywrite.SelfWriteRegistry
import com.calypsan.listenup.server.librarywrite.SqlLibraryRootProvider
import com.calypsan.listenup.server.librarywrite.WriteJournal
import com.calypsan.listenup.server.librarywrite.tempJournalDir
import com.calypsan.listenup.server.scanner.ScannedLibrary
import com.calypsan.listenup.server.scanner.audioLibrary
import com.calypsan.listenup.server.scanner.scannedLibrary
import com.calypsan.listenup.server.services.LibraryLayoutLock
import com.calypsan.listenup.server.testing.shouldSucceed
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf

/**
 * A move waits its turn behind every book planned before it, and the database it was planned from can
 * change meanwhile: an edit, a scan, or a restore that replaces every row. A move the database no longer
 * agrees with is refused before any file is touched, so a book's files and its row never part.
 */
class MoveAgainstChangedDatabaseTest :
    FunSpec({
        test("a move is refused when another book has taken the path since it was planned") {
            refusedAfter(reason = "is held by book") { move ->
                repo.moveRootRelPath(BookId(bookAt("Other").id), move.toRootRelPath).shouldSucceed()
            }
        }

        test("a move is refused when a deleted book has come to hold the path since it was planned") {
            refusedAfter(reason = "is held by book") { move ->
                val other = BookId(bookAt("Other").id)
                repo.moveRootRelPath(other, move.toRootRelPath).shouldSucceed()
                repo.softDelete(other).shouldSucceed()
            }
        }

        test("a move is refused when the book is stored somewhere else than it was planned from") {
            refusedAfter(reason = "no longer stored at") { move ->
                repo.moveRootRelPath(BookId(move.bookId), "Elsewhere").shouldSucceed()
            }
        }

        test("a move is refused when the book is in another library folder than it was planned from") {
            refusedAfter(reason = "no longer stored at") { move ->
                addLibraryFolder(id = "shelf", relPath = "Shelf")
                change("UPDATE books SET folder_id = 'shelf' WHERE id = '${move.bookId}'")
            }
        }

        test("a move is refused when the book was deleted after it was planned") {
            refusedAfter(reason = "no longer in the library") { move ->
                repo.softDelete(BookId(move.bookId)).shouldSucceed()
            }
        }

        test("a move is refused when the database no longer knows the book") {
            refusedAfter(reason = "no longer in the library") { move ->
                change("DELETE FROM books WHERE id = '${move.bookId}'")
            }
        }
    })

/** Plans a move, lets [change] alter the database, and checks that the move is then refused with every file and row left alone. */
private fun refusedAfter(
    reason: String,
    change: suspend ScannedLibrary.(MovePlanEntry) -> Unit,
) = scannedLibrary(
    audioLibrary {
        audio("Messy/One.m4b", sizeBytes = 11)
        audio("Other/Other.m4b", sizeBytes = 12)
    },
) {
    val book = bookAt("Messy")
    repo.upsert(book.copy(contributors = [], title = "Renamed")).shouldSucceed()
    val move =
        OrganizePlanBuilder(databases.sql)
            .buildForBook(BookId(book.id), OrganizerSettings(preset = StructurePreset.AUTHOR_TITLE))
            .shouldNotBeNull()
    change(move)
    val filesBefore = tree()
    val storedBefore = storedPath(book)

    val result = executor().execute(move)

    withClue("no file has moved") { tree() shouldBe filesBefore }
    storedPath(book) shouldBe storedBefore
    val error = result.shouldBeInstanceOf<AppResult.Failure>().error.shouldBeInstanceOf<LibraryWriteError.Unavailable>()
    error.debugInfo.shouldNotBeNull() shouldContain reason
}

private fun ScannedLibrary.executor(): MoveManifestExecutor =
    MoveManifestExecutor(
        broker =
            LibraryWriteBroker(
                SelfWriteRegistry { 0L },
                WriteJournal(tempJournalDir()),
                SqlLibraryRootProvider(databases.sql),
            ),
        bookRepository = repo,
        layoutLock = LibraryLayoutLock(),
    )

private fun ScannedLibrary.storedPath(book: BookSyncPayload): String? =
    databases.sql.booksQueries
        .selectById(book.id)
        .executeAsOneOrNull()
        ?.root_rel_path

private fun ScannedLibrary.change(statement: String) {
    val _ = databases.driver.execute(identifier = null, sql = statement, parameters = 0)
}
