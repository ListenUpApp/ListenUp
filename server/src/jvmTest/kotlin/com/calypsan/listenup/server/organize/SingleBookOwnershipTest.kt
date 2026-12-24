package com.calypsan.listenup.server.organize

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.scanner.AudioLibraryFixture
import com.calypsan.listenup.server.scanner.ScannedLibrary
import com.calypsan.listenup.server.scanner.audioLibrary
import com.calypsan.listenup.server.scanner.scannedLibrary
import com.calypsan.listenup.server.testing.shouldSucceed
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import kotlinx.io.files.Path

/**
 * Planning one edited book looks at that book and whatever can overlap it, and still reaches the
 * answers a look at the whole library would.
 *
 * Every audio file here has a size of its own, as real ones do.
 */
class SingleBookOwnershipTest :
    FunSpec({
        val settings = OrganizerSettings(preset = StructurePreset.AUTHOR_TITLE)

        test("an edit that leaves a book where it is asks about no other book") {
            scannedLibrary(shelfOfBooks()) {
                val asked = RecordingDriver(databases.driver)
                repo.upsert(bookAt("Unknown Author/One").copy(contributors = [], description = "Edited")).shouldSucceed()

                val plan = OrganizePlanBuilder(ListenUpDatabase(asked)).buildForBook(BookId(bookAt("Unknown Author/One").id), settings)

                plan shouldBe null
                asked.questionsAboutOtherBooks() shouldBe []
            }
        }

        test("an edit that moves a book does not ask about the whole library") {
            scannedLibrary(shelfOfBooks()) {
                val asked = RecordingDriver(databases.driver)
                repo.upsert(bookAt("Unknown Author/One").copy(contributors = [], title = "Renamed")).shouldSucceed()

                val plan = OrganizePlanBuilder(ListenUpDatabase(asked)).buildForBook(BookId(bookAt("Unknown Author/One").id), settings)

                plan.shouldNotBeNull().toRootRelPath shouldBe "Unknown Author/Renamed"
                asked.wholeLibraryReads() shouldBe 0
            }
        }

        test("every layout gets the answers a look at the whole library gives") {
            scannedLibrary(everyLayout()) {
                addRowsThatOverlap()
                val root = Path(fixture.root.toString())
                val library = databases.sql.readLibraryOwnership()
                val books = books()
                val targets = books.map { Path(root(it), it.rootRelPath) } + Path(root, "Nobody/New")

                for (book in books) {
                    withClue("${book.folderId.value}:${book.rootRelPath}") {
                        val single = SingleBookOwnership(databases.sql)
                        single.filesOf(book, root(book)) shouldBe library.filesOf(book, root(book))
                        targets.filter { single.isTakenFrom(book, it) } shouldBe targets.filter { library.isTakenFrom(book, it) }
                    }
                }
                withClue("the layouts must include books that keep something from each other, or this proves nothing") {
                    suspend fun namesOf(relPath: String): List<String> {
                        val book = books.single { it.rootRelPath == relPath }
                        return library.filesOf(book, root(book)).map { it.name }
                    }

                    namesOf("Parent") shouldBe ["Parent.m4b", "notes.txt"]
                    namesOf("Outer") shouldBe ["Outer.m4b"]
                    namesOf("Host") shouldBe ["Host.m4b"]
                    namesOf("Rehost") shouldBe ["Rehost.m4b"]
                    namesOf("Keeper") shouldBe ["Keeper.m4b"]
                    namesOf("Plain") shouldBe []
                    namesOf("Solo") shouldBe []
                    namesOf("Dune") shouldBe ["Dune.m4b"]
                }
            }
        }
    })

private fun shelfOfBooks(): AudioLibraryFixture =
    audioLibrary {
        audio("Unknown Author/One/One.m4b", sizeBytes = 11)
        audio("Unknown Author/Two/Two.m4b", sizeBytes = 12)
        audio("Unknown Author/Three/Three.m4b", sizeBytes = 13)
    }

private fun everyLayout(): AudioLibraryFixture =
    audioLibrary {
        audio("Parent/Parent.m4b", sizeBytes = 11)
        raw("Parent/notes.txt", "notes")
        audio("Parent/Child/Child.m4b", sizeBytes = 12)
        audio("Dune/Dune.m4b", sizeBytes = 13)
        audio("Dune Messiah/Dune Messiah.m4b", sizeBytes = 14)
        audio("Discs/CD1/01.mp3", sizeBytes = 15)
        audio("Discs/CD2/01.mp3", sizeBytes = 16)
        audio("Loose.m4b", sizeBytes = 17)
        audio("Outer/Outer.m4b", sizeBytes = 18)
        audio("Host/Host.m4b", sizeBytes = 19)
        audio("Rehost/Rehost.m4b", sizeBytes = 20)
        audio("Plain/Plain.m4b", sizeBytes = 21)
        audio("Keeper/Keeper.m4b", sizeBytes = 24)
        audio("Solo/Solo.m4b", sizeBytes = 22)
        audio("CD1/01.mp3", sizeBytes = 23)
    }

/** Books no scan would file this way: in an overlapping library folder, or stored at a path that runs through a link. */
private suspend fun ScannedLibrary.addRowsThatOverlap() {
    val _ =
        databases.sql.libraryFoldersQueries.insert(
            id = "shelf",
            library_id = "test-library",
            root_path = fixture.root.resolve("Outer/Shelf").toString(),
            created_at = 0L,
            revision = 0L,
            updated_at = 0L,
            deleted_at = null,
            client_op_id = null,
        )
    fixture.audio("Outer/Shelf/Inner/Inner.m4b", sizeBytes = 31)
    addRow("shelf", "Inner", "Inner.m4b", size = 31)

    link("Alias", to = "Host")
    fixture.audio("Host/Guest/Guest.m4b", sizeBytes = 32)
    addRow("test-folder", "Alias/Guest", "Guest.m4b", size = 32)

    // Its audio changed after it was recorded, so its size gives nothing away.
    link("Alias2", to = "Rehost")
    fixture.audio("Rehost/Guest/Guest.m4b", sizeBytes = 33)
    addRow("test-folder", "Alias2/Guest", "Guest.m4b", size = 34)

    // Its audio is gone, and only its cover is left to be taken.
    link("Alias3", to = "Keeper")
    val _ = fixture.raw("Keeper/Guest/cover.jpg", "cover")
    addRow("test-folder", "Alias3/Guest", "Guest.m4b", size = 35)

    link("Twin", to = "Plain")
    addRow("test-folder", "Twin", "Plain.m4b", size = 21)

    link("Shortcut.m4b", to = "Solo/Solo.m4b")
    addRow("test-folder", "Shortcut.m4b", "Shortcut.m4b", size = 22)
}

private fun ScannedLibrary.link(
    relPath: String,
    to: String,
) {
    val _ = Files.createSymbolicLink(fixture.root.resolve(relPath), fixture.root.resolve(to))
}

private suspend fun ScannedLibrary.addRow(
    folderId: String,
    rootRelPath: String,
    filename: String,
    size: Long,
) {
    val template = bookAt("Dune")
    repo
        .upsert(
            template.copy(
                id = "$folderId:$rootRelPath",
                folderId = FolderId(folderId),
                title = rootRelPath,
                rootRelPath = rootRelPath,
                audioFiles = template.audioFiles.map { it.copy(id = "$folderId:$rootRelPath", filename = filename, size = size) },
            ),
        ).shouldSucceed()
}

private fun ScannedLibrary.root(book: BookSyncPayload): String =
    databases.sql.libraryFoldersQueries
        .selectById(book.folderId.value)
        .executeAsOne()
        .root_path

/** [driver], remembering every query it is asked. */
private class RecordingDriver(
    private val driver: SqlDriver,
) : SqlDriver by driver {
    private val queries = mutableListOf<String>()

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        queries += sql
        return driver.executeQuery(identifier, sql, mapper, parameters, binders)
    }

    /** Queries over books that do not name the book they are about. */
    fun questionsAboutOtherBooks(): List<String> =
        queries.filter { sql -> FROM_BOOKS.containsMatchIn(sql) && !NAMES_ITS_BOOK.containsMatchIn(sql) }

    /** How often every live book was read: a query over books bounded by nothing but their being live. */
    fun wholeLibraryReads(): Int = queries.count { ALL_LIVE_BOOKS.containsMatchIn(it) }
}

private val FROM_BOOKS = Regex("""\b(FROM|JOIN) books\b""")
private val NAMES_ITS_BOOK = Regex("""WHERE (books\.)?id (=|IN)""")
private val ALL_LIVE_BOOKS = Regex("""FROM books\s+WHERE (books\.)?deleted_at IS NULL""")
