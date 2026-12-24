package com.calypsan.listenup.server.organize

import com.calypsan.listenup.api.error.LibraryWriteError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.server.librarywrite.LibraryRootProvider
import com.calypsan.listenup.server.librarywrite.LibraryWriteBroker
import com.calypsan.listenup.server.librarywrite.SelfWriteRegistry
import com.calypsan.listenup.server.librarywrite.SqlLibraryRootProvider
import com.calypsan.listenup.server.librarywrite.WriteJournal
import com.calypsan.listenup.server.librarywrite.WriteManifest
import com.calypsan.listenup.server.librarywrite.WriteOp
import com.calypsan.listenup.server.librarywrite.isPosix
import com.calypsan.listenup.server.librarywrite.isRootUser
import com.calypsan.listenup.server.librarywrite.makeReadOnly
import com.calypsan.listenup.server.librarywrite.tempJournalDir
import com.calypsan.listenup.server.scanner.AudioLibraryFixture
import com.calypsan.listenup.server.scanner.ScannedLibrary
import com.calypsan.listenup.server.scanner.audioLibrary
import com.calypsan.listenup.server.scanner.scannedLibrary
import com.calypsan.listenup.server.services.LibraryLayoutLock
import com.calypsan.listenup.server.testing.shouldSucceed
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.readText
import kotlinx.coroutines.CancellationException
import kotlinx.io.files.Path

/**
 * Whose files an organize move takes, over real files: a real scan catalogues a temp library, and the
 * real builder, executor, broker and journal organize it. Every file carries its own text, so a tree
 * comparison catches a file that moved, vanished or was overwritten.
 */
class OrganizeOwnFilesTest :
    FunSpec({
        fun parentWithChild() =
            audioLibrary {
                raw("Parent/Parent.m4b", "parent")
                raw("Parent/notes.txt", "parent's notes")
                raw("Parent/Child/Child.m4b", "the child")
                raw("Parent/Child/cover.jpg", "the child's cover")
            }

        test("organizing a book leaves the book nested in its folder alone, and that one can be organized after it") {
            unattributedLibrary(parentWithChild()) {
                val organizer = Organizer(this)
                val parent = bookAt("Parent")
                val child = bookAt("Parent/Child")

                organizer.organize(parent) shouldBe AppResult.Success(Unit)

                tree() shouldBe
                    mapOf(
                        "Unknown Author/Parent/Parent.m4b" to "parent",
                        "Unknown Author/Parent/notes.txt" to "parent's notes",
                        "Parent/Child/Child.m4b" to "the child",
                        "Parent/Child/cover.jpg" to "the child's cover",
                    )
                bookAt("Parent/Child") shouldBe child
                locatedFiles(child) shouldBe ["Parent/Child/Child.m4b"]
                locatedFiles(bookAt("Unknown Author/Parent")) shouldBe ["Unknown Author/Parent/Parent.m4b"]

                organizer.organize(child) shouldBe AppResult.Success(Unit)

                locatedFiles(bookAt("Unknown Author/Child")) shouldBe ["Unknown Author/Child/Child.m4b"]
                Files.exists(fixture.root.resolve("Parent")) shouldBe false
            }
        }

        test("a whole-library pass moves a book and the book nested in it each with its own files") {
            unattributedLibrary(parentWithChild()) {
                Organizer(this).organizeLibrary().forEach { it shouldBe AppResult.Success(Unit) }

                tree() shouldBe
                    mapOf(
                        "Unknown Author/Parent/Parent.m4b" to "parent",
                        "Unknown Author/Parent/notes.txt" to "parent's notes",
                        "Unknown Author/Child/Child.m4b" to "the child",
                        "Unknown Author/Child/cover.jpg" to "the child's cover",
                    )
            }
        }

        test("a book whose folder is the library root is never moved") {
            unattributedLibrary(
                audioLibrary {
                    raw("CD1/01.mp3", "disc one")
                    raw("CD2/01.mp3", "disc two")
                    raw("Other/Other.m4b", "the other book")
                },
            ) {
                val organizer = Organizer(this)
                val before = tree()
                val rootBook = bookAt("")

                organizer.planFor(rootBook) shouldBe null
                organizer.planLibrary().map { it.fromRootRelPath } shouldBe ["Other"]
                tree() shouldBe before
            }
        }

        test("a loose file moves into its own folder, leaving the root and the other loose book as they were") {
            unattributedLibrary(
                audioLibrary {
                    raw("Loose.m4b", "loose")
                    raw("Second.m4b", "the second book")
                    raw("cover.jpg", "shared cover")
                },
            ) {
                repo.upsert(bookAt("Loose.m4b").copy(title = "Loose")).shouldSucceed()

                Organizer(this).organize(bookAt("Loose.m4b")) shouldBe AppResult.Success(Unit)

                tree() shouldBe
                    mapOf(
                        "Unknown Author/Loose/Loose.m4b" to "loose",
                        "Second.m4b" to "the second book",
                        "cover.jpg" to "shared cover",
                    )
                locatedFiles(bookAt("Unknown Author/Loose")) shouldBe ["Unknown Author/Loose/Loose.m4b"]
                locatedFiles(bookAt("Second.m4b")) shouldBe ["Second.m4b"]
            }
        }

        test("a book in an overlapping library folder keeps its files, and so does that folder") {
            unattributedLibrary(audioLibrary { raw("Outer/Outer.m4b", "outer") }) {
                fixture.raw("Outer/Shelf/Inner/Inner.m4b", "the inner book")
                fixture.raw("Outer/Shelf/arriving.m4b", "not scanned yet")
                addLibraryFolder("shelf", "Outer/Shelf")
                val outer = bookAt("Outer")
                val inner =
                    outer.copy(
                        id = "inner",
                        folderId = FolderId("shelf"),
                        title = "Inner",
                        rootRelPath = "Inner",
                        audioFiles = outer.audioFiles.map { it.copy(id = "inner-1", filename = "Inner.m4b") },
                    )
                repo.upsert(inner).shouldSucceed()

                Organizer(this).organize(outer) shouldBe AppResult.Success(Unit)

                tree() shouldBe
                    mapOf(
                        "Unknown Author/Outer/Outer.m4b" to "outer",
                        "Outer/Shelf/Inner/Inner.m4b" to "the inner book",
                        "Outer/Shelf/arriving.m4b" to "not scanned yet",
                    )
            }
        }

        test("two library folders that name one directory leave its files where they are") {
            unattributedLibrary(audioLibrary { raw("Shelf/Book/Book.m4b", "book") }) {
                addLibraryFolder("shelf", "Shelf")
                val seenFromRoot = bookAt("Shelf/Book")
                repo
                    .upsert(seenFromRoot.copy(id = "twin", folderId = FolderId("shelf"), rootRelPath = "Book", audioFiles = []))
                    .shouldSucceed()

                Organizer(this).planLibrary() shouldBe []
            }
        }

        test("a folder that only shares the start of its name with another book's is not inside it") {
            unattributedLibrary(
                audioLibrary {
                    raw("Dune/Dune.m4b", "dune")
                    raw("Dune Messiah/Dune Messiah.m4b", "messiah")
                },
            ) {
                Organizer(this).planLibrary().associate { it.fromRootRelPath to it.files.map { move -> move.from.name } } shouldBe
                    mapOf("Dune" to ["Dune.m4b"], "Dune Messiah" to ["Dune Messiah.m4b"])
            }
        }

        test("another book's folder reached through a link is not moved") {
            unattributedLibrary(
                audioLibrary {
                    raw("Book/Book.m4b", "book")
                    raw("Neighbour/Neighbour.m4b", "neighbour")
                },
            ) {
                Files.createSymbolicLink(fixture.root.resolve("Book/link"), fixture.root.resolve("Neighbour"))

                Organizer(this).organize(bookAt("Book")) shouldBe AppResult.Success(Unit)

                fixture.root.resolve("Neighbour/Neighbour.m4b").readText() shouldBe "neighbour"
                locatedFiles(bookAt("Unknown Author/Book")) shouldBe ["Unknown Author/Book/Book.m4b"]
            }
        }

        test("a book catalogued inside another after the plan was made stops that plan's move") {
            unattributedLibrary(audioLibrary { raw("Parent/Parent.m4b", "parent") }) {
                fixture.raw("Parent/Late/Late.m4b", "arrived late")
                val organizer = Organizer(this)
                val stalePlan = organizer.planFor(bookAt("Parent")).shouldNotBeNull()
                scan()
                val before = tree()

                organizer
                    .execute(stalePlan)
                    .shouldBeInstanceOf<AppResult.Failure>()
                    .error
                    .shouldBeInstanceOf<LibraryWriteError.Unavailable>()

                tree() shouldBe before
                locatedFiles(bookAt("Parent/Late")) shouldBe ["Parent/Late/Late.m4b"]
            }
        }

        test("a book is not planned while one of its audio files is missing") {
            unattributedLibrary(audioLibrary { book("Book") { tracks(count = 2) { "0$it.mp3" } } }) {
                Files.delete(fixture.root.resolve("Book/02.mp3"))

                Organizer(this).planLibrary() shouldBe []
            }
        }

        test("a book does not move into a folder another book is still in, even one about to leave it") {
            unattributedLibrary(
                audioLibrary {
                    raw("Unknown Author/One/One.m4b", "first")
                    raw("Unknown Author/Two/Two.m4b", "second")
                },
            ) {
                val first = bookAt("Unknown Author/One")
                val second = bookAt("Unknown Author/Two")
                repo.upsert(first.copy(title = "Two")).shouldSucceed()
                repo.upsert(second.copy(title = "Three")).shouldSucceed()

                Organizer(this).organizeLibrary().forEach { it shouldBe AppResult.Success(Unit) }

                tree() shouldBe
                    mapOf(
                        "Unknown Author/Two (2)/Two (2).m4b" to "first",
                        "Unknown Author/Three/Three.m4b" to "second",
                    )
            }
        }

        test("a book settled at a numbered path is left there by the next pass") {
            unattributedLibrary(
                audioLibrary {
                    raw("a/Same.m4b", "one")
                    raw("b/Same.m4b", "two")
                },
            ) {
                books().forEach { repo.upsert(it.copy(title = "Same")).shouldSucceed() }
                val organizer = Organizer(this)
                organizer.organizeLibrary().forEach { it shouldBe AppResult.Success(Unit) }

                organizer.planLibrary() shouldBe []
            }
        }

        test("a move saved by an earlier version for a book with another book inside it does nothing at boot") {
            unattributedLibrary(parentWithChild()) {
                val before = tree()

                Organizer(this).recoverMoveFromEarlierVersion(bookAt("Parent"), to = "Unknown Author/Parent")

                tree() shouldBe before
            }
        }

        test("a move saved by an earlier version for a book at the library root does nothing at boot") {
            unattributedLibrary(
                audioLibrary {
                    raw("CD1/01.mp3", "disc one")
                    raw("CD2/01.mp3", "disc two")
                    raw("Other/Other.m4b", "the other book")
                    raw("Loose.m4b", "loose")
                },
            ) {
                val before = tree()

                Organizer(this).recoverMoveFromEarlierVersion(bookAt(""), to = "Unknown Author/Library")

                tree() shouldBe before
            }
        }

        test("a move this version was interrupted in is finished at boot") {
            unattributedLibrary(audioLibrary { book("Book") { tracks(count = 3) { "0$it.mp3" } } }) {
                val journalDir = tempJournalDir()
                val interrupted = Organizer(this, journalDir, stopsAfter = 3)
                shouldThrow<CancellationException> { interrupted.organize(onlyBook()) }
                withClue("the interruption must fall inside the move, or this proves nothing") {
                    tree().keys.map { it.substringBefore('/') }.toSet() shouldBe setOf("Book", "Unknown Author")
                }

                Organizer(this, journalDir).recoverAtBoot()

                tree().keys shouldBe setOf("Unknown Author/Book/01.mp3", "Unknown Author/Book/02.mp3", "Unknown Author/Book/03.mp3")
                WriteJournal(journalDir).listPending() shouldBe []
            }
        }

        test("a move that failed and was reported is not carried out on whatever a later boot finds there")
            .config(enabled = isPosix() && !isRootUser()) {
                unattributedLibrary(twoDiscs("Book")) {
                    val journalDir = tempJournalDir()
                    failHalfway(Organizer(this, journalDir), readOnly = "Unknown Author/Book/CD2")
                    Files.writeString(fixture.root.resolve("Book/CD2/01.mp3"), "another book by now")
                    val before = tree()

                    Organizer(this, journalDir).recoverAtBoot()

                    tree() shouldBe before
                }
            }

        test("a file already in the way of any of a book's files stops the whole move before it starts") {
            unattributedLibrary(twoDiscs("Book")) {
                val _ = fixture.raw("Unknown Author/Book/CD2/01.mp3", "in the way")
                val before = tree()

                Organizer(this).organize(onlyBook()).shouldBeInstanceOf<AppResult.Failure>()

                tree() shouldBe before
                Files.exists(fixture.root.resolve("Unknown Author/Book/CD1")) shouldBe false
                onlyBook().rootRelPath shouldBe "Book"
            }
        }

        test("two of a book's files bound for one name stop the whole move before it starts") {
            unattributedLibrary(
                audioLibrary {
                    raw("rip/audio.m4b", "book")
                    raw("rip/A cover.jpg", "cover")
                },
            ) {
                repo.upsert(onlyBook().copy(title = "Book")).shouldSucceed()
                // Added since the scan, with the very name the book's own audio file is about to get.
                val _ = fixture.raw("rip/Book.m4b", "a second copy")
                val before = tree()

                Organizer(this).organize(onlyBook()).shouldBeInstanceOf<AppResult.Failure>()

                tree() shouldBe before
                onlyBook().rootRelPath shouldBe "rip"
            }
        }

        test("every file of a multi-disc book lands under its disc folder, and the old folders go") {
            unattributedLibrary(
                audioLibrary {
                    raw("Book/CD1/01.mp3", "disc one")
                    raw("Book/CD2/01.mp3", "disc two!")
                    raw("Book/cover.jpg", "cover")
                },
            ) {
                Organizer(this).organize(onlyBook()) shouldBe AppResult.Success(Unit)

                tree() shouldBe
                    mapOf(
                        "Unknown Author/Book/CD1/01.mp3" to "disc one",
                        "Unknown Author/Book/CD2/01.mp3" to "disc two!",
                        "Unknown Author/Book/cover.jpg" to "cover",
                    )
                locatedFiles(onlyBook()) shouldBe ["Unknown Author/Book/CD1/01.mp3", "Unknown Author/Book/CD2/01.mp3"]
                Files.exists(fixture.root.resolve("Book")) shouldBe false
            }
        }

        test("a move that fails halfway is finished by the next run once the cause is gone")
            .config(enabled = isPosix() && !isRootUser()) {
                unattributedLibrary(twoDiscs("Book")) {
                    val organizer = Organizer(this)
                    failHalfway(organizer, readOnly = "Unknown Author/Book/CD2")
                    withClue("half moved: the stored path still names the old folder") {
                        tree() shouldBe mapOf("Unknown Author/Book/CD1/01.mp3" to "disc one", "Book/CD2/01.mp3" to "disc two!")
                        onlyBook().rootRelPath shouldBe "Book"
                    }

                    organizer.organize(onlyBook()) shouldBe AppResult.Success(Unit)

                    locatedFiles(onlyBook()) shouldBe ["Unknown Author/Book/CD1/01.mp3", "Unknown Author/Book/CD2/01.mp3"]
                }
            }

        test("a half-moved book whose one audio file was already renamed is finished with its new name")
            .config(enabled = isPosix() && !isRootUser()) {
                unattributedLibrary(
                    audioLibrary {
                        raw("rip/audio.m4b", "book")
                        raw("rip/extras/notes.txt", "notes")
                    },
                ) {
                    repo.upsert(onlyBook().copy(title = "Book")).shouldSucceed()
                    val organizer = Organizer(this)
                    failHalfway(organizer, readOnly = "Unknown Author/Book/extras")
                    tree().keys shouldBe setOf("Unknown Author/Book/Book.m4b", "rip/extras/notes.txt")

                    organizer.organize(onlyBook()) shouldBe AppResult.Success(Unit)

                    locatedFiles(onlyBook()) shouldBe ["Unknown Author/Book/Book.m4b"]
                }
            }

        test("a move into a subfolder of the book's own folder is finished without moving what already arrived")
            .config(enabled = isPosix() && !isRootUser()) {
                unattributedLibrary(twoDiscs("Unknown Author")) {
                    repo.upsert(onlyBook().copy(title = "Book")).shouldSucceed()
                    val organizer = Organizer(this)
                    failHalfway(organizer, readOnly = "Unknown Author/Book/CD2")
                    tree().keys shouldBe setOf("Unknown Author/Book/CD1/01.mp3", "Unknown Author/CD2/01.mp3")

                    organizer.organize(onlyBook()) shouldBe AppResult.Success(Unit)

                    tree().keys shouldBe setOf("Unknown Author/Book/CD1/01.mp3", "Unknown Author/Book/CD2/01.mp3")
                }
            }

        test("a book whose files all arrived is stored at its new path even when tidying the old folder failed")
            .config(enabled = isPosix() && !isRootUser()) {
                unattributedLibrary(audioLibrary { raw("Shelf/Book/Book.m4b", "book") }) {
                    val shelf = fixture.root.resolve("Shelf")
                    makeReadOnly(Path(shelf.toString()))
                    try {
                        Organizer(this).organize(onlyBook()) shouldBe AppResult.Success(Unit)
                    } finally {
                        Files.setPosixFilePermissions(shelf, PosixFilePermissions.fromString("rwx------"))
                    }

                    locatedFiles(onlyBook()) shouldBe ["Unknown Author/Book/Book.m4b"]
                }
            }
    })

private val settings = OrganizerSettings(preset = StructurePreset.AUTHOR_TITLE)

private fun twoDiscs(folder: String): AudioLibraryFixture =
    audioLibrary {
        raw("$folder/CD1/01.mp3", "disc one")
        raw("$folder/CD2/01.mp3", "disc two!")
    }

/**
 * Organizes the only book while its destination folder [readOnly] takes no files, which nothing can
 * tell before the first of them is refused, and then makes that folder writable again.
 */
private suspend fun ScannedLibrary.failHalfway(
    organizer: Organizer,
    readOnly: String,
) {
    val folder = Files.createDirectories(fixture.root.resolve(readOnly))
    makeReadOnly(Path(folder.toString()))
    try {
        organizer.organize(onlyBook()).shouldBeInstanceOf<AppResult.Failure>()
    } finally {
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"))
    }
}

/**
 * A scanned library whose books have no author, so each one's canonical folder is
 * `Unknown Author/<title>` and never the folder it is already in: the scanner reads an author out of
 * the folder above a book.
 */
private fun unattributedLibrary(
    fixture: AudioLibraryFixture,
    block: suspend ScannedLibrary.() -> Unit,
) = scannedLibrary(fixture) {
    books().forEach { repo.upsert(it.copy(contributors = [])).shouldSucceed() }
    block()
}

/**
 * The real organizer over [library]. With [stopsAfter] the server dies after that many file
 * operations: the broker asks for the library roots before each one, so refusing to answer cancels
 * the move exactly there, with its journal entry still on disk.
 */
private class Organizer(
    private val library: ScannedLibrary,
    private val journalDir: Path = tempJournalDir(),
    stopsAfter: Int = Int.MAX_VALUE,
) {
    private val sql = library.databases.sql
    private val builder = OrganizePlanBuilder(sql)
    private var operations = 0
    private val roots =
        LibraryRootProvider {
            if (operations++ >= stopsAfter) throw CancellationException("the server stopped")
            SqlLibraryRootProvider(sql).roots()
        }
    private val broker = LibraryWriteBroker(SelfWriteRegistry { 0L }, WriteJournal(journalDir), roots)
    private val executor = MoveManifestExecutor(broker, library.repo, LibraryLayoutLock())

    suspend fun planFor(book: BookSyncPayload): MovePlanEntry? = builder.buildForBook(BookId(book.id), settings)

    suspend fun planLibrary(): List<MovePlanEntry> = builder.build(LibraryId("test-library"), settings).entries

    suspend fun execute(entry: MovePlanEntry): AppResult<Unit> = executor.execute(entry)

    suspend fun organize(book: BookSyncPayload): AppResult<Unit> = execute(planFor(book).shouldNotBeNull())

    suspend fun organizeLibrary(): List<AppResult<Unit>> = planLibrary().map { execute(it) }

    suspend fun recoverAtBoot() = broker.recoverJournal()

    /**
     * Boots over the journal entry an earlier version would have left for moving [book]: everything
     * beneath its folder, whoever owns it. The destination folders are created here because their
     * absence was the only thing that ever stopped such an entry.
     */
    suspend fun recoverMoveFromEarlierVersion(
        book: BookSyncPayload,
        to: String,
    ) {
        val root = library.fixture.root
        val from = root.resolve(book.rootRelPath)
        val files =
            root
                .toFile()
                .walk()
                .filter { it.isFile && it.toPath().startsWith(from) }
                .toList()
        val moves =
            files.map { file ->
                val target = root.resolve(to).resolve(from.relativize(file.toPath()))
                Files.createDirectories(target.parent)
                WriteOp.MoveFile(Path(file.path), Path(target.toString()))
            }
        WriteJournal(journalDir).persist(
            WriteManifest(
                opId = "organize-move-${book.id}",
                ops =
                    buildList {
                        add(WriteOp.EnsureDir(Path(root.resolve(to).toString())))
                        addAll(moves)
                        add(WriteOp.DeleteDirIfEmpty(Path(from.toString())))
                    },
            ),
        )
        recoverAtBoot()
    }
}

/** Every regular file in the library, by path relative to its root, with its text. Links are left out. */
internal fun ScannedLibrary.tree(): Map<String, String> =
    Files.walk(fixture.root).use { paths ->
        paths
            .filter { Files.isRegularFile(it) }
            .toList()
            .associate { fixture.root.relativize(it).toString() to it.readText() }
    }

internal fun ScannedLibrary.addLibraryFolder(
    id: String,
    relPath: String,
) {
    val _ =
        databases.sql.libraryFoldersQueries.insert(
            id = id,
            library_id = "test-library",
            root_path = fixture.root.resolve(relPath).toString(),
            created_at = 0L,
            revision = 0L,
            updated_at = 0L,
            deleted_at = null,
            client_op_id = null,
        )
}
