package com.calypsan.listenup.server.audio

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.scanner.ScanResult
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.api.sync.CoverPayload
import com.calypsan.listenup.api.sync.CoverSource
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.server.cover.CoverInfo
import com.calypsan.listenup.server.embeddedmeta.AudioFormatDetector
import com.calypsan.listenup.server.embeddedmeta.EmbeddedMetadataParser
import com.calypsan.listenup.server.scanner.AudioLibraryFixture
import com.calypsan.listenup.server.scanner.Scanner
import com.calypsan.listenup.server.scanner.audioLibrary
import com.calypsan.listenup.server.scanner.metadata.AbsMetadataReader
import com.calypsan.listenup.server.services.BookPersister
import com.calypsan.listenup.server.services.BookRepository
import com.calypsan.listenup.server.services.ContributorRepository
import com.calypsan.listenup.server.services.GenreRepository
import com.calypsan.listenup.server.services.LibraryLayoutLock
import com.calypsan.listenup.server.services.LibraryRegistry
import com.calypsan.listenup.server.services.LibraryRepository
import com.calypsan.listenup.server.services.SeriesRepository
import com.calypsan.listenup.server.services.inertCollectionService
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.CollectionBookRepository
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.testLibrary
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeUnique
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

private const val LIBRARY_ID = "test-library"

/**
 * A real scan of real files, joined to everything that later looks for those files: whatever shape a
 * book has on disk, each of its audio files must resolve to the file that was scanned.
 */
class ScannedAudioFilePathTest :
    FunSpec({
        fun discBook(): AudioLibraryFixture =
            audioLibrary {
                audio("Book/CD1/01.mp3", sizeBytes = 1L)
                audio("Book/CD2/01.mp3", sizeBytes = 2L)
            }

        test("each file of a multi-disc book resolves to its own disc") {
            scannedLibrary(discBook()) {
                val book = onlyBook()

                book.audioFiles.map { it.id }.shouldBeUnique()
                locatedFiles(book) shouldBe ["Book/CD1/01.mp3", "Book/CD2/01.mp3"]
            }
        }

        test("a file loose in the library root resolves to itself") {
            scannedLibrary(audioLibrary { audio("Book.m4b") }) {
                locatedFiles(onlyBook()) shouldBe ["Book.m4b"]
            }
        }

        test("the files of a flat book resolve inside its folder") {
            scannedLibrary(audioLibrary { book("Author/Book") { tracks(count = 2) { "0$it.mp3" } } }) {
                locatedFiles(onlyBook()) shouldBe ["Author/Book/01.mp3", "Author/Book/02.mp3"]
            }
        }

        test("a folder that shares its name with the file inside it is not mistaken for a loose file") {
            scannedLibrary(audioLibrary { audio("Book.m4b/Book.m4b") }) {
                locatedFiles(onlyBook()) shouldBe ["Book.m4b/Book.m4b"]
            }
        }

        test("artwork embedded in the first disc's file, or in a loose file, is found") {
            [discBook() to "Book/CD1/01.mp3", audioLibrary { audio("Book.m4b") } to "Book.m4b"]
                .forEach { [fixture, expected] ->
                    scannedLibrary(fixture) {
                        val book = onlyBook()
                        repo.upsert(book.copy(cover = CoverPayload(CoverSource.EMBEDDED, hash = "h"))).shouldSucceed()

                        val cover = repo.coverInfo(BookId(book.id)).shouldBeInstanceOf<CoverInfo.Embedded>()

                        relativeToRoot(cover.audioFilePath) shouldBe expected
                    }
                }
        }

        test("a multi-disc book moved after the walk saw it survives the stale walk") {
            scannedLibrary(discBook()) {
                val book = onlyBook()
                val walked = walk()
                Files.move(fixture.root.resolve("Book"), fixture.root.resolve("Moved"))
                repo.moveRootRelPath(BookId(book.id), "Moved").shouldSucceed()

                persister.persist(walked)

                onlyBook().id shouldBe book.id
                locatedFiles(onlyBook()) shouldBe ["Moved/CD1/01.mp3", "Moved/CD2/01.mp3"]
            }
        }

        test("a rescan repairs a multi-disc book stored by leaf name once, keeping every file's id") {
            scannedLibrary(discBook()) {
                val scanned = onlyBook()
                val storedByLeafName =
                    scanned.copy(audioFiles = scanned.audioFiles.map { it.copy(filename = "01.mp3") })
                repo.upsert(storedByLeafName).shouldSucceed()

                scan()
                val repaired = onlyBook()
                repaired.audioFiles.map { it.filename } shouldBe ["CD1/01.mp3", "CD2/01.mp3"]
                repaired.audioFiles.map { it.id } shouldBe scanned.audioFiles.map { it.id }

                scan()
                onlyBook().revision shouldBe repaired.revision
            }
        }
    })

/** One temp library that has been scanned into a real database. */
private class ScannedLibrary(
    val fixture: AudioLibraryFixture,
    private val databases: SqlTestDatabases,
    scope: CoroutineScope,
) {
    val repo = databases.bookRepository()
    val persister = databases.persister(repo, scope)
    private val locator = AudioFileLocator(databases.sql)

    /** Walks the library as a freshly started server would: with no earlier scan to compare against. */
    suspend fun walk(): ScanResult =
        Scanner(
            library = testLibrary(id = LIBRARY_ID, folders = [fixture.root.toString()]),
            metadataReader = AbsMetadataReader(contractJson),
            embeddedMetadataParser = EmbeddedMetadataParser(detector = AudioFormatDetector(), parsers = []),
            eventBus = MutableSharedFlow(replay = 64, extraBufferCapacity = 64),
            scanResultBus = MutableSharedFlow(replay = 1),
        ).runFullScan()

    suspend fun scan() = persister.persist(walk())

    suspend fun onlyBook(): BookSyncPayload {
        val id =
            databases.sql.booksQueries
                .selectAllLiveIds()
                .executeAsList()
                .single()
        return repo.findById(BookId(id)).shouldNotBeNull()
    }

    /** Where each of [book]'s audio files resolves to, relative to the library root; null for one that is not there. */
    suspend fun locatedFiles(book: BookSyncPayload): List<String?> =
        book.audioFiles.map { file ->
            locator
                .locate(book.id, file.id)
                ?.takeIf { SystemFileSystem.metadataOrNull(it.path)?.size == file.size }
                ?.let { relativeToRoot(it.path) }
        }

    fun relativeToRoot(path: Path): String = path.toString().removePrefix("${fixture.root}/")
}

private fun scannedLibrary(
    fixture: AudioLibraryFixture,
    block: suspend ScannedLibrary.() -> Unit,
) {
    fixture.use {
        withSqlDatabase {
            sql.seedTestLibraryAndFolder(libraryId = LIBRARY_ID, folderPath = fixture.root.toString())
            runTest {
                ScannedLibrary(fixture, this@withSqlDatabase, this).run {
                    scan()
                    block()
                }
            }
        }
    }
}

private fun SqlTestDatabases.bookRepository(): BookRepository {
    val bus = ChangeBus()
    val registry = SyncRegistry()
    return BookRepository(
        db = sql,
        driver = driver,
        bus = bus,
        registry = registry,
        contributorRepository = ContributorRepository(sql, bus, registry),
        seriesRepository = SeriesRepository(sql, bus, registry),
        genreRepository = GenreRepository(sql, bus, registry),
        collectionBookRepository = CollectionBookRepository(db = sql, bus = bus, registry = registry, driver = driver),
    )
}

private fun SqlTestDatabases.persister(
    repo: BookRepository,
    scope: CoroutineScope,
): BookPersister =
    BookPersister(
        ingest = repo,
        libraryRegistry = LibraryRegistry(sql),
        libraryRepository = LibraryRepository(sql, ChangeBus(), SyncRegistry()),
        collectionService = inertCollectionService(),
        sql = sql,
        scanResultBus = MutableSharedFlow<ScanResult>(),
        eventBus = MutableSharedFlow(),
        changeBus = ChangeBus(),
        scope = scope,
        layoutLock = LibraryLayoutLock(),
    )
