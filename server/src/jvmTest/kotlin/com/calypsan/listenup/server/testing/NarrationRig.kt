package com.calypsan.listenup.server.testing

import com.calypsan.listenup.api.dto.scanner.AnalyzedBook
import com.calypsan.listenup.api.dto.scanner.CandidateBook
import com.calypsan.listenup.api.dto.scanner.FileEntry
import com.calypsan.listenup.api.dto.scanner.FileType
import com.calypsan.listenup.api.dto.scanner.TrackEntry
import com.calypsan.listenup.api.metadata.BookField
import com.calypsan.listenup.api.metadata.FieldProvenance
import com.calypsan.listenup.api.metadata.FieldSourceKind
import com.calypsan.listenup.api.sync.BookContributorPayload
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.server.api.BookServiceImpl
import com.calypsan.listenup.server.api.ContributorServiceImpl
import com.calypsan.listenup.server.auth.PermissionPolicy
import com.calypsan.listenup.server.cover.CoverStorage
import com.calypsan.listenup.server.librarywrite.testBroker
import com.calypsan.listenup.server.api.BookAccessPolicy
import com.calypsan.listenup.server.services.BookRepository
import com.calypsan.listenup.server.services.ContributorRepository
import com.calypsan.listenup.server.services.GenreRepository
import com.calypsan.listenup.server.services.SeriesRepository
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.SyncRegistry

/** Books, their credits and the services that edit both, over one database: what a book's narration is tested with. */
internal class NarrationRig(
    db: SqlTestDatabases,
) {
    private val bus = ChangeBus()
    private val registry = SyncRegistry()
    val contributors = ContributorRepository(db.sql, bus, registry)
    private val series = SeriesRepository(db.sql, bus, registry)
    private val genres = GenreRepository(db.sql, bus, registry)
    val books =
        BookRepository(
            db = db.sql,
            driver = db.driver,
            bus = bus,
            registry = registry,
            contributorRepository = contributors,
            seriesRepository = series,
            genreRepository = genres,
        )
    val bookService =
        BookServiceImpl(
            repo = books,
            contributorRepo = contributors,
            seriesRepo = series,
            coverStorage = CoverStorage(testBroker()),
            genreRepo = genres,
            accessPolicy = BookAccessPolicy(db.sql, db.driver),
            permissionPolicy = PermissionPolicy(db.sql),
            principal = rootPrincipal(),
        )
    val contributorService =
        ContributorServiceImpl(
            contributorRepo = contributors,
            bookRepo = books,
            sqlDb = db.sql,
            principal = rootPrincipal(),
        )

    init {
        db.sql.seedTestLibraryAndFolder()
    }

    /** Stores a book as an earlier server would have: every name a contributor, the AI voice's too. */
    suspend fun store(
        id: String,
        title: String = "Dracula",
        authors: List<String> = ["Bram Stoker"],
        narrators: List<String> = [],
        narratedByAi: Boolean = false,
        editedByHand: Set<BookField> = emptySet(),
    ): BookSyncPayload {
        suspend fun credits(
            names: List<String>,
            role: String,
        ) = names.map { BookContributorPayload(contributors.resolveOrCreate(it, null).value, it, null, role, null) }
        return books
            .upsert(
                bookPayloadFixture(
                    id = id,
                    title = title,
                    contributors = credits(authors, "author") + credits(narrators, "narrator"),
                ).copy(
                    narratedByAi = narratedByAi,
                    fieldProvenance = editedByHand.associateWith { FieldProvenance(FieldSourceKind.USER, at = 1L) },
                ),
            ).shouldSucceed()
    }

    suspend fun book(id: String): BookSyncPayload = checkNotNull(books.findById(BookId(id)))

    /** Scans the book in the folder [path], whose files name these people, one book at a time. */
    suspend fun scan(
        path: String,
        authors: List<String> = ["Bram Stoker"],
        narrators: List<String> = [],
        narratedByAi: Boolean? = null,
    ): BookSyncPayload {
        val scanned = scanned(path, authors, narrators, narratedByAi)
        val outcome = books.resolveOrInsert(LIBRARY, FOLDER, scanned).shouldSucceed()
        return book(outcome.bookId.value)
    }

    /** What the scanner reads from the folder [path]. */
    fun scanned(
        path: String,
        authors: List<String> = ["Bram Stoker"],
        narrators: List<String> = [],
        narratedByAi: Boolean? = null,
    ): AnalyzedBook {
        val file =
            FileEntry(
                relPath = "$path/01.m4b",
                name = "01.m4b",
                ext = "m4b",
                size = 1024L,
                mtimeMs = 0L,
                inode = path.hashCode().toLong(),
                fileType = FileType.AUDIO,
            )
        return AnalyzedBook(
            candidate = CandidateBook(rootRelPath = path, isFile = false, files = [file]),
            title = "Dracula",
            authors = authors,
            narrators = narrators,
            tracks = [TrackEntry(file = file)],
            narratedByAi = narratedByAi,
        )
    }

    companion object {
        val LIBRARY = LibraryId("test-library")
        val FOLDER = FolderId("test-folder")
    }
}

/** The names credited as narrators, in order. */
internal val BookSyncPayload.narratorNames: List<String>
    get() = contributors.filter { it.role == "narrator" }.map { it.name }

/** The names credited as authors, in order. */
internal val BookSyncPayload.authorNames: List<String>
    get() = contributors.filter { it.role == "author" }.map { it.name }

/** Whether somebody set [field] by hand. */
internal fun BookSyncPayload.isEditedByHand(field: BookField): Boolean =
    fieldProvenance[field]?.kind == FieldSourceKind.USER
