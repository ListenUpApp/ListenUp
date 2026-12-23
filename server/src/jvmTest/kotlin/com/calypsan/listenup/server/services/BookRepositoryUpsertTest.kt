@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.dto.scanner.AnalyzedBook
import com.calypsan.listenup.api.dto.scanner.CandidateBook
import com.calypsan.listenup.api.dto.scanner.FileEntry
import com.calypsan.listenup.api.dto.scanner.FileType
import com.calypsan.listenup.api.dto.scanner.TrackEntry
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.BookAudioFilePayload
import com.calypsan.listenup.api.sync.BookChapterPayload
import com.calypsan.listenup.api.sync.BookContributorPayload
import com.calypsan.listenup.api.sync.BookSeriesPayload
import com.calypsan.listenup.api.sync.BookSyncPayload
import com.calypsan.listenup.api.sync.CoverPayload
import com.calypsan.listenup.api.sync.CoverSource
import com.calypsan.listenup.api.sync.SyncEvent
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.bookPayloadFixture
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.shouldSucceed
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeUnique
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

class BookRepositoryUpsertTest :
    FunSpec({

        test("upsert of fresh book inserts row + all children atomically; emits SyncEvent.Created") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val bus = ChangeBus()
                val repo = makeRepo(bus)
                runTest {
                    // Seed the contributor/series catalogue rows the junction-row FKs
                    // require. Direct inserts (not resolveOrCreate) so the global
                    // revision counter and the bus stay untouched — the test asserts
                    // the book's own revision is 1 and its Created event is first.
                    sql.transaction {
                        sql.seedContributor("c1", "Brandon Sanderson")
                        sql.seedContributor("c2", "Michael Kramer")
                        sql.seedSeries("s1", "Stormlight Archive")
                    }
                    val deferred = async { bus.subscribe().first() }
                    advanceUntilIdle()

                    val payload =
                        bookPayloadFixture(
                            id = "b1",
                            title = "Way of Kings",
                            contributors =
                                [
                                    contributor("c1", "Brandon Sanderson", "author"),
                                    contributor("c2", "Michael Kramer", "narrator"),
                                ],
                            series = [series("s1", "Stormlight Archive", 1.0)],
                            chapters =
                                [
                                    chapter("ch1", "Prologue", 1_200_000L, 0L),
                                    chapter("ch2", "Chapter 1", 1_800_000L, 1_200_000L),
                                ],
                            audioFiles = [audioFile("af1", "01.m4b", 162_000_000L, 200_000_000L)],
                            cover = CoverPayload(source = CoverSource.FILESYSTEM, hash = "deadbeef"),
                        )

                    val result = repo.upsert(payload, clientOpId = "op-1")

                    result.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()
                    val saved = result.data
                    saved.id shouldBe "b1"
                    saved.title shouldBe "Way of Kings"
                    saved.contributors.size shouldBe 2
                    saved.series.size shouldBe 1
                    saved.chapters.size shouldBe 2
                    saved.audioFiles.size shouldBe 1
                    saved.revision shouldBe 1L
                    saved.cover?.hash shouldBe "deadbeef"

                    val busEvent = deferred.await()
                    busEvent.repo.domainName shouldBe "books"
                    val event = busEvent.event
                    event.shouldBeInstanceOf<SyncEvent.Created<BookSyncPayload>>()
                    event.id shouldBe "b1"
                    event.clientOpId shouldBe "op-1"
                }
            }
        }

        test("upsert replaces child rows wholesale on second call") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val repo = makeRepo()
                runTest {
                    sql.transaction {
                        sql.seedContributor("c1", "Brandon Sanderson")
                        sql.seedContributor("c2", "Michael Kramer")
                        sql.seedSeries("s1", "Stormlight Archive")
                    }
                    val v1 =
                        bookPayloadFixture(
                            id = "b1",
                            title = "Way of Kings",
                            contributors =
                                [
                                    contributor("c1", "Brandon Sanderson", "author"),
                                    contributor("c2", "Michael Kramer", "narrator"),
                                ],
                            series = [series("s1", "Stormlight Archive", 1.0)],
                            chapters =
                                [
                                    chapter("ch1", "Prologue", 1_000L, 0L),
                                    chapter("ch2", "C1", 1_000L, 1_000L),
                                    chapter("ch3", "C2", 1_000L, 2_000L),
                                    chapter("ch4", "C3", 1_000L, 3_000L),
                                    chapter("ch5", "C4", 1_000L, 4_000L),
                                ],
                            audioFiles = [audioFile("af1", "01.m4b", 5_000L, 1024L)],
                        )
                    repo.upsert(v1)

                    val v2 =
                        bookPayloadFixture(
                            id = "b1",
                            title = "Way of Kings",
                            contributors = [contributor("c1", "Brandon Sanderson", "author")],
                            series = [series("s1", "Stormlight Archive", 1.0)],
                            chapters =
                                [
                                    chapter("nch1", "Prologue", 1_000L, 0L),
                                    chapter("nch2", "C1", 1_000L, 1_000L),
                                    chapter("nch3", "C2", 1_000L, 2_000L),
                                ],
                            audioFiles = [audioFile("af1", "01.m4b", 3_000L, 1024L)],
                        )
                    val result = repo.upsert(v2)

                    result.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()
                    val saved = result.data
                    saved.chapters.size shouldBe 3
                    saved.chapters.map { it.id } shouldBe ["nch1", "nch2", "nch3"]
                    saved.contributors.size shouldBe 1
                    saved.contributors[0].role shouldBe "author"
                }
            }
        }

        test("upsertFromAnalyzed persists and round-trips hasScanWarning") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val repo = makeRepo()
                runTest {
                    val warned =
                        repo.upsertFromAnalyzed(
                            BookId("warned"),
                            LibraryId("test-library"),
                            FolderId("test-folder"),
                            analyzedFixture(rootRelPath = "books/warned", hasScanWarning = true),
                        )
                    warned.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()
                    warned.data.hasScanWarning shouldBe true
                    repo.findById(BookId("warned"))?.hasScanWarning shouldBe true

                    val clean =
                        repo.upsertFromAnalyzed(
                            BookId("clean"),
                            LibraryId("test-library"),
                            FolderId("test-folder"),
                            analyzedFixture(rootRelPath = "books/clean", hasScanWarning = false),
                        )
                    clean.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()
                    clean.data.hasScanWarning shouldBe false
                    repo.findById(BookId("clean"))?.hasScanWarning shouldBe false
                }
            }
        }

        test("findById returns book with null cover when cover_source column holds an unrecognised value") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val repo = makeRepo()
                runTest {
                    // Insert a book row directly with a bogus cover_source value that
                    // is not a valid CoverSource enum constant.  This simulates a
                    // partially-migrated or corrupt row.
                    sql.transaction {
                        sql.booksQueries.insert(
                            id = "corrupt-cover",
                            library_id = "test-library",
                            folder_id = "test-folder",
                            title = "Corrupt Cover Book",
                            sort_title = null,
                            subtitle = null,
                            description = null,
                            publish_year = null,
                            normalization_gain_db = null,
                            publisher = null,
                            language = null,
                            isbn = null,
                            asin = null,
                            abridged = 0L,
                            explicit = 0L,
                            has_scan_warning = 0L,
                            total_duration = 0L,
                            cover_source = "TOTALLY_INVALID_VALUE",
                            cover_path = null,
                            cover_hash = "somehash",
                            field_provenance = "{}",
                            root_rel_path = "books/corrupt-cover",
                            inode = null,
                            scanned_at = 1_730_000_000_000L,
                            book_tier_label = null,
                            part_tier_label = null,
                            revision = 1L,
                            created_at = 0L,
                            updated_at = 0L,
                            deleted_at = null,
                            client_op_id = null,
                        )
                    }

                    val payload = repo.findById(BookId("corrupt-cover"))

                    // The row is readable — corrupt cover_source falls back to null
                    // rather than throwing IllegalArgumentException.
                    payload shouldNotBe null
                    payload!!.title shouldBe "Corrupt Cover Book"
                    payload.cover shouldBe null
                }
            }
        }

        test("batch child writes preserve ordinal order and collapse duplicate contributors/series") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val repo = makeRepo()
                runTest {
                    sql.transaction {
                        sql.seedContributor("c1", "Brandon Sanderson")
                        sql.seedSeries("s1", "Stormlight Archive")
                    }
                    val payload =
                        bookPayloadFixture(
                            id = "b1",
                            title = "Way of Kings",
                            // Same (id, role) twice — distinctBy collapses to one junction row;
                            // without it the (book_id, contributor_id, role) PK aborts the ingest.
                            contributors =
                                [
                                    contributor("c1", "Brandon Sanderson", "author"),
                                    contributor("c1", "B. Sanderson", "author"),
                                ],
                            // Same series id twice — distinctBy collapses to one membership.
                            series =
                                [
                                    series("s1", "Stormlight Archive", 1.0),
                                    series("s1", "Stormlight Archive", 2.0),
                                ],
                            // Multiple audio files — read-back must preserve insertion order via ordinal.
                            audioFiles =
                                [
                                    audioFile("af1", "01.m4b", 1_000L, 1024L),
                                    audioFile("af2", "02.m4b", 2_000L, 2048L),
                                    audioFile("af3", "03.m4b", 3_000L, 3072L),
                                ],
                        )

                    val result = repo.upsert(payload)

                    result.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()
                    val saved = result.data
                    saved.contributors.size shouldBe 1
                    saved.contributors[0].id shouldBe "c1"
                    saved.series.size shouldBe 1
                    saved.series[0].id shouldBe "s1"
                    saved.series[0].sequence shouldBe 1.0
                    saved.audioFiles.map { it.id } shouldBe ["af1", "af2", "af3"]

                    // Re-read through the read path to confirm ordinal order is persisted, not just
                    // echoed from the write payload.
                    val reread = repo.findById(BookId("b1"))
                    reread shouldNotBe null
                    reread!!.audioFiles.map { it.id } shouldBe ["af1", "af2", "af3"]
                }
            }
        }

        test("re-scanning an unchanged book does not bump its revision") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val repo = makeRepo()
                runTest {
                    val analyzed = analyzedFixture(rootRelPath = "books/b-idempotent", hasScanWarning = false)

                    val first =
                        repo.upsertFromAnalyzed(
                            BookId("b-idempotent"),
                            LibraryId("test-library"),
                            FolderId("test-folder"),
                            analyzed,
                        )
                    first.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()
                    val r1 = first.data.revision

                    // Second call with identical analyzed output — must NOT bump.
                    val second =
                        repo.upsertFromAnalyzed(
                            BookId("b-idempotent"),
                            LibraryId("test-library"),
                            FolderId("test-folder"),
                            analyzed,
                        )
                    second.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()
                    second.data.revision shouldBe r1

                    // Cross-check via a fresh read — the stored revision must also be unchanged.
                    val stored = repo.findById(BookId("b-idempotent"))
                    stored shouldNotBe null
                    stored!!.revision shouldBe r1
                }
            }
        }

        test("re-scanning an unchanged, matched book keeps its revision, so the match can still be undone") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val repo = makeRepo()
                runTest {
                    val analyzed = analyzedFixture(rootRelPath = "books/b-matched", hasScanWarning = false)
                    val id = BookId("b-matched")
                    val first = repo.upsertFromAnalyzed(id, LibraryId("test-library"), FolderId("test-folder"), analyzed)
                    first.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()
                    val r1 = first.data.revision
                    sql.matchReceiptsQueries.insert("r1", "book", "b-matched", "u1", 5L, r1, "{}", "[]")
                    repo.findById(id)!!.lastMatch?.receiptId shouldBe "r1"

                    val second = repo.upsertFromAnalyzed(id, LibraryId("test-library"), FolderId("test-folder"), analyzed)
                    second.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()
                    second.data.revision shouldBe r1
                    repo.findById(id)!!.lastMatch?.receiptId shouldBe "r1"
                }
            }
        }

        test("a changed book bumps its revision on re-scan") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val repo = makeRepo()
                runTest {
                    val original = analyzedFixture(rootRelPath = "books/b-changed", hasScanWarning = false)

                    val first =
                        repo.upsertFromAnalyzed(
                            BookId("b-changed"),
                            LibraryId("test-library"),
                            FolderId("test-folder"),
                            original,
                        )
                    first.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()
                    val r1 = first.data.revision

                    // Produce a changed analyzed by altering the title via a different rootRelPath
                    // (the fixture's title is derived from the last segment of rootRelPath).
                    val changed = original.copy(title = "A Different Title")

                    val second =
                        repo.upsertFromAnalyzed(
                            BookId("b-changed"),
                            LibraryId("test-library"),
                            FolderId("test-folder"),
                            changed,
                        )
                    second.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()
                    second.data.revision shouldBeGreaterThan r1
                }
            }
        }

        // Every device keys its downloads by audio-file id: a fresh id on rescan strands each
        // downloaded copy, and the book streams while the app says it is downloaded.
        test("a changed book keeps its audio files' ids on re-scan") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val repo = makeRepo()
                runTest {
                    val original = analyzedFixture(rootRelPath = "books/b-ids", hasScanWarning = false)
                    val first =
                        repo.upsertFromAnalyzed(BookId("b-ids"), LibraryId("test-library"), FolderId("test-folder"), original)
                    first.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()

                    val second =
                        repo.upsertFromAnalyzed(
                            BookId("b-ids"),
                            LibraryId("test-library"),
                            FolderId("test-folder"),
                            original.copy(title = "A Different Title"),
                        )
                    second.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()

                    second.data.audioFiles.map { it.id } shouldBe first.data.audioFiles.map { it.id }
                }
            }
        }

        test("a file added on re-scan gets a new id while the book's existing file keeps its own") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                val repo = makeRepo()
                runTest {
                    val original = analyzedFixture(rootRelPath = "books/b-added", hasScanWarning = false)
                    val first =
                        repo.upsertFromAnalyzed(BookId("b-added"), LibraryId("test-library"), FolderId("test-folder"), original)
                    first.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()
                    val keptId =
                        first.data.audioFiles
                            .single()
                            .id

                    val second =
                        repo.upsertFromAnalyzed(
                            BookId("b-added"),
                            LibraryId("test-library"),
                            FolderId("test-folder"),
                            original.withAudioFile("02.m4b"),
                        )
                    second.shouldBeInstanceOf<AppResult.Success<BookSyncPayload>>()

                    val [kept, added] = second.data.audioFiles
                    kept.filename shouldBe "01.m4b"
                    kept.id shouldBe keptId
                    added.filename shouldBe "02.m4b"
                    added.id shouldNotBe keptId
                }
            }
        }

        // Books scanned before disc folders were part of the stored name hold bare leaf names.
        test("files stored by leaf name keep their ids, in order, when a re-scan names their disc folders") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                makeRepo().shouldCarryIdsOver(
                    stored = ["01.mp3" to "disc-one", "01.mp3" to "disc-two"],
                    rescanned = ["CD1/01.mp3" to "disc-one", "CD2/01.mp3" to "disc-two"],
                )
            }
        }

        test("a file whose stored leaf names are all taken gets a new id") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                makeRepo().shouldCarryIdsOver(
                    stored = ["01.mp3" to "disc-one"],
                    rescanned = ["CD1/01.mp3" to "disc-one", "CD2/01.mp3" to null, "CD2/02.mp3" to null],
                )
            }
        }

        test("a file that kept its stored name keeps its id, though a disc file before it has the same leaf name") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                makeRepo().shouldCarryIdsOver(
                    stored = ["01.mp3" to "loose"],
                    rescanned = ["CD1/01.mp3" to null, "01.mp3" to "loose"],
                )
            }
        }

        test("a file moved from one disc folder to another is a new file, not the one that shared its leaf name") {
            withSqlDatabase {
                sql.seedTestLibraryAndFolder()
                makeRepo().shouldCarryIdsOver(
                    stored = ["CD1/01.mp3" to "disc-one"],
                    rescanned = ["CD2/01.mp3" to null],
                )
            }
        }
    })

/**
 * Stores a book whose audio files are [stored] (name to id), replaces them with [rescanned] as a scan
 * does (without ids), and expects each to come back under its paired id: null means a new one.
 */
private fun BookRepository.shouldCarryIdsOver(
    stored: List<Pair<String, String>>,
    rescanned: List<Pair<String, String?>>,
) = runTest {
    fun bookWith(files: List<Pair<String, String>>) =
        bookPayloadFixture(
            id = "b-discs",
            title = "Discs",
            rootRelPath = "books/b-discs",
            audioFiles =
                files.mapIndexed { index, [name, id] ->
                    audioFile(id = id, filename = name, duration = 1L, size = 1L, format = "mp3", index = index)
                },
        )
    upsert(bookWith(stored)).shouldSucceed()
    upsert(bookWith(rescanned.map { [name, _] -> name to "" })).shouldSucceed()

    val ids = findById(BookId("b-discs"))!!.audioFiles.map { it.id }
    val storedIds = stored.map { [_, id] -> id }
    ids.map { id -> id.takeIf { it in storedIds } } shouldBe rescanned.map { [_, id] -> id }
    ids.shouldBeUnique()
}

/** [this] with one more audio file, [name], after the existing ones. */
private fun AnalyzedBook.withAudioFile(name: String): AnalyzedBook {
    val file =
        FileEntry(
            relPath = "${candidate.rootRelPath}/$name",
            name = name,
            ext = "m4b",
            size = 2048L,
            mtimeMs = 0L,
            inode = null,
            fileType = FileType.AUDIO,
        )
    return copy(candidate = candidate.copy(files = candidate.files + file), tracks = tracks + TrackEntry(file = file))
}

// --- Fixtures ---------------------------------------------------------------

private fun SqlTestDatabases.makeRepo(bus: ChangeBus = ChangeBus()): BookRepository {
    val syncRegistry = SyncRegistry()
    return BookRepository(
        db = sql,
        driver = driver,
        bus = bus,
        registry = syncRegistry,
        contributorRepository = ContributorRepository(sql, bus, syncRegistry),
        seriesRepository = SeriesRepository(sql, bus, syncRegistry),
        genreRepository = GenreRepository(sql, bus, syncRegistry),
    )
}

private fun ListenUpDatabase.seedContributor(
    id: String,
    name: String,
) {
    val _ =
        contributorsQueries.insert(
            id = id,
            normalized_name = name.lowercase().trim(),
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

/** Seeds one `book_series` row directly — see [seedContributor]. */
private fun ListenUpDatabase.seedSeries(
    id: String,
    name: String,
) {
    val _ =
        seriesQueries.insert(
            id = id,
            normalized_name = name.lowercase().trim(),
            name = name,
            sort_name = null,
            revision = 0L,
            created_at = 0L,
            updated_at = 0L,
            deleted_at = null,
            client_op_id = null,
            asin = null,
            description = null,
            cover_path = null,
        )
}

/**
 * Builds a minimal [AnalyzedBook] anchored at [rootRelPath] with one audio file,
 * carrying the supplied [hasScanWarning] advisory flag.
 */
private fun analyzedFixture(
    rootRelPath: String,
    hasScanWarning: Boolean,
): AnalyzedBook {
    val file =
        FileEntry(
            relPath = "$rootRelPath/01.m4b",
            name = "01.m4b",
            ext = "m4b",
            size = 1024L,
            mtimeMs = 0L,
            inode = null,
            fileType = FileType.AUDIO,
        )
    return AnalyzedBook(
        candidate =
            CandidateBook(
                rootRelPath = rootRelPath,
                isFile = false,
                files = [file],
            ),
        title = rootRelPath.substringAfterLast('/'),
        tracks = [TrackEntry(file = file)],
        hasScanWarning = hasScanWarning,
    )
}

private fun contributor(
    id: String,
    name: String,
    role: String,
    sortName: String? = null,
    creditedAs: String? = null,
): BookContributorPayload =
    BookContributorPayload(
        id = id,
        name = name,
        sortName = sortName,
        role = role,
        creditedAs = creditedAs,
    )

private fun series(
    id: String,
    name: String,
    sequence: Double?,
): BookSeriesPayload =
    BookSeriesPayload(
        id = id,
        name = name,
        sequence = sequence,
    )

private fun chapter(
    id: String,
    title: String,
    duration: Long,
    startTime: Long,
): BookChapterPayload =
    BookChapterPayload(
        id = id,
        title = title,
        duration = duration,
        startTime = startTime,
    )

private fun audioFile(
    id: String,
    filename: String,
    duration: Long,
    size: Long,
    format: String = "m4b",
    codec: String = "aac",
    index: Int = 0,
): BookAudioFilePayload =
    BookAudioFilePayload(
        id = id,
        index = index,
        filename = filename,
        format = format,
        codec = codec,
        duration = duration,
        size = size,
    )
