package com.calypsan.listenup.server.scanner

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.dto.scanner.ScanResult
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.server.audio.AudioFileLocator
import com.calypsan.listenup.server.embeddedmeta.AudioFormatDetector
import com.calypsan.listenup.server.embeddedmeta.EmbeddedMetadataParser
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
import com.calypsan.listenup.server.testing.testLibrary
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.matchers.nulls.shouldNotBeNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

private const val LIBRARY_ID = "test-library"

/** One temp library that has been scanned into a real database. */
internal class ScannedLibrary(
    val fixture: AudioLibraryFixture,
    val databases: SqlTestDatabases,
    scope: CoroutineScope,
) {
    val repo = databases.newBookRepository()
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

    suspend fun books(): List<BookSyncPayload> =
        databases.sql.booksQueries
            .selectAllLiveIds()
            .executeAsList()
            .map { repo.findById(BookId(it)).shouldNotBeNull() }

    suspend fun onlyBook(): BookSyncPayload = books().single()

    suspend fun bookAt(rootRelPath: String): BookSyncPayload = books().single { it.rootRelPath == rootRelPath }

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

internal fun scannedLibrary(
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

internal fun SqlTestDatabases.newBookRepository(): BookRepository {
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
