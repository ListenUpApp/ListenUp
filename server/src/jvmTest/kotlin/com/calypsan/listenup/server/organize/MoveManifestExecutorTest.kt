package com.calypsan.listenup.server.organize

import com.calypsan.listenup.api.contractJson
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.embeddedmeta.AudioFormatDetector
import com.calypsan.listenup.server.embeddedmeta.EmbeddedMetadataParser
import com.calypsan.listenup.server.librarywrite.LibraryWriteBroker
import com.calypsan.listenup.server.librarywrite.SelfWriteRegistry
import com.calypsan.listenup.server.librarywrite.SqlLibraryRootProvider
import com.calypsan.listenup.server.librarywrite.WriteJournal
import com.calypsan.listenup.server.librarywrite.tempJournalDir
import com.calypsan.listenup.server.scanner.audioLibrary
import com.calypsan.listenup.server.scanner.metadata.AbsMetadataReader
import com.calypsan.listenup.server.scanner.pipeline.Analyzer
import com.calypsan.listenup.server.scanner.pipeline.Grouper
import com.calypsan.listenup.server.scanner.pipeline.Walker
import com.calypsan.listenup.server.scanner.watcher.FolderWatcher
import com.calypsan.listenup.server.scanner.watcher.StableSizeDebouncer
import com.calypsan.listenup.server.services.BookRepository
import com.calypsan.listenup.server.services.LibraryLayoutLock
import com.calypsan.listenup.server.services.ContributorRepository
import com.calypsan.listenup.server.services.GenreRepository
import com.calypsan.listenup.server.services.IngestOutcome
import com.calypsan.listenup.server.services.SeriesRepository
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.sync.SyncRegistry
import com.calypsan.listenup.server.testing.bookPayloadFixture
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path as IoPath
import kotlin.time.Duration.Companion.milliseconds

/**
 * [MoveManifestExecutor] — the phase's load-bearing component. Files move via
 * [LibraryWriteBroker] (journaled, watcher-suppressed), then the book's `root_rel_path` is
 * rewritten in the same logical step, so the scanner's disk-diff never sees the move at all
 * (spec §5): identity, positions, and collection membership are untouchable by design, not by
 * careful bookkeeping.
 */
class MoveManifestExecutorTest :
    FunSpec({
        val settings = OrganizerSettings(preset = StructurePreset.AUTHOR_TITLE)

        test("happy path: files land at the new location, DB updates, identity is untouched") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-executor-happy-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedCatalog(sql)
                sql.seedTestUser("u1")

                val bookDir = libraryRoot.resolve("messy").also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")
                Files.writeString(bookDir.resolve("02.m4b"), "a")
                Files.writeString(bookDir.resolve("cover.jpg"), "a")

                runTest {
                    val repo = buildBookRepository(sql, driver)
                    repo.upsert(
                        bookPayloadFixture(
                            id = "b1",
                            title = "The Way of Kings",
                            rootRelPath = "messy",
                            contributors = [authorPayload("c1", "Brandon Sanderson")],
                            audioFiles =
                                [
                                    audioFilePayload("af1", "01.m4b"),
                                    audioFilePayload("af2", "02.m4b", index = 1),
                                ],
                        ),
                    )
                    seedPlaybackPosition(sql, userId = "u1", bookId = "b1")
                    seedCollectionMembership(sql, collectionId = "coll1", ownerId = "u1", bookId = "b1")
                    val membershipBefore = collectionIdsForBook(driver, "b1")
                    membershipBefore shouldBe ["coll1"]

                    val plan = OrganizePlanBuilder(sql).build(LibraryId("test-library"), settings)
                    val entry = plan.entries.single()

                    val broker = LibraryWriteBroker(SelfWriteRegistry { 0L }, WriteJournal(tempJournalDir()), SqlLibraryRootProvider(sql))
                    val executor = MoveManifestExecutor(broker, repo, LibraryLayoutLock())
                    val result = executor.execute(entry)

                    result shouldBe AppResult.Success(Unit)

                    val newDir = libraryRoot.resolve("Brandon Sanderson/The Way of Kings")
                    newDir.resolve("01.m4b").toFile().exists() shouldBe true
                    newDir.resolve("02.m4b").toFile().exists() shouldBe true
                    newDir.resolve("cover.jpg").toFile().exists() shouldBe true
                    bookDir.toFile().exists() shouldBe false

                    val row = sql.booksQueries.selectById("b1").executeAsOne()
                    row.root_rel_path shouldBe "Brandon Sanderson/The Way of Kings"
                    row.id shouldBe "b1"

                    val position = sql.playbackPositionsQueries.selectLiveForUserBook("u1", "b1").executeAsOne()
                    position.position_ms shouldBe 42_000L

                    val membershipAfter = collectionIdsForBook(driver, "b1")
                    membershipAfter shouldBe membershipBefore
                }
            }
        }

        test("a listenup.json written after the move was planned goes with the book, and its old folder goes too") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-executor-late-sidecar-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedCatalog(sql)
                val bookDir = libraryRoot.resolve("messy").also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")

                runTest {
                    val repo = buildBookRepository(sql, driver)
                    repo.upsert(
                        bookPayloadFixture(
                            id = "b1",
                            title = "The Way of Kings",
                            rootRelPath = "messy",
                            contributors = [authorPayload("c1", "Brandon Sanderson")],
                            audioFiles = [audioFilePayload("af1", "01.m4b")],
                        ),
                    )
                    val entry =
                        OrganizePlanBuilder(sql).build(LibraryId("test-library"), settings).entries.single()
                    Files.writeString(bookDir.resolve("listenup.json"), "{}")

                    val broker = LibraryWriteBroker(SelfWriteRegistry { 0L }, WriteJournal(tempJournalDir()), SqlLibraryRootProvider(sql))
                    MoveManifestExecutor(broker, repo, LibraryLayoutLock()).execute(entry) shouldBe AppResult.Success(Unit)

                    val newDir = libraryRoot.resolve("Brandon Sanderson/The Way of Kings")
                    newDir.resolve("listenup.json").toFile().exists() shouldBe true
                    bookDir.toFile().exists() shouldBe false
                }
            }
        }

        test("in-place rename: the file is renamed where it stands, the folder survives, the DB follows") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-executor-rename-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedCatalog(sql)

                // Canonical folder under AUTHOR_TITLE, stale filename inside — the rig's case.
                val canonical = "Brandon Sanderson/The Way of Kings"
                val bookDir = libraryRoot.resolve(canonical).also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("The Way - Kings.m4b"), "a")
                Files.writeString(bookDir.resolve("cover.jpg"), "img")

                runTest {
                    val repo = buildBookRepository(sql, driver)
                    repo.upsert(
                        bookPayloadFixture(
                            id = "b1",
                            title = "The Way of Kings",
                            rootRelPath = canonical,
                            contributors = [authorPayload("c1", "Brandon Sanderson")],
                            audioFiles = [audioFilePayload("af1", "The Way - Kings.m4b")],
                        ),
                    )

                    val entry = OrganizePlanBuilder(sql).build(LibraryId("test-library"), settings).entries.single()
                    entry.isRelocation shouldBe false

                    val broker = LibraryWriteBroker(SelfWriteRegistry { 0L }, WriteJournal(tempJournalDir()), SqlLibraryRootProvider(sql))
                    MoveManifestExecutor(broker, repo, LibraryLayoutLock()).execute(entry) shouldBe AppResult.Success(Unit)

                    // EnsureDir was a no-op on an existing dir, MoveFile renamed in place, and
                    // DeleteDirIfEmpty left the still-occupied folder alone.
                    bookDir.toFile().exists() shouldBe true
                    bookDir.resolve("The Way of Kings.m4b").toFile().exists() shouldBe true
                    bookDir.resolve("The Way - Kings.m4b").toFile().exists() shouldBe false
                    bookDir.resolve("cover.jpg").toFile().exists() shouldBe true

                    // moveRootRelPath was handed an UNCHANGED path plus a changed filename: it must
                    // not mistake "no path difference" for a missing row and fail NotFound.
                    val row = sql.booksQueries.selectById("b1").executeAsOne()
                    row.root_rel_path shouldBe canonical
                    sql.bookAudioFilesQueries
                        .selectPrimaryFilenameForBook("b1")
                        .executeAsOne() shouldBe "The Way of Kings.m4b"

                    // And the sweep has converged: a re-plan finds nothing left to do.
                    OrganizePlanBuilder(sql).build(LibraryId("test-library"), settings).entries shouldBe []
                }
            }
        }

        test("retrying a manifest after a broker failure completes cleanly with exactly one copy of every file") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-executor-retry-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedCatalog(sql)

                val bookDir = libraryRoot.resolve("messy").also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")
                Files.writeString(bookDir.resolve("02.m4b"), "a")
                Files.writeString(bookDir.resolve("03.m4b"), "a")

                runTest {
                    val repo = buildBookRepository(sql, driver)
                    repo.upsert(
                        bookPayloadFixture(
                            id = "b1",
                            title = "The Way of Kings",
                            rootRelPath = "messy",
                            contributors = [authorPayload("c1", "Brandon Sanderson")],
                            audioFiles =
                                [
                                    audioFilePayload("af1", "01.m4b"),
                                    audioFilePayload("af2", "02.m4b", index = 1),
                                    audioFilePayload("af3", "03.m4b", index = 2),
                                ],
                        ),
                    )

                    val plan = OrganizePlanBuilder(sql).build(LibraryId("test-library"), settings)
                    val entry = plan.entries.single()

                    // The second file is gone when its turn comes, so the manifest stops after file 1 and
                    // never reaches file 3 or the DB write.
                    val newDir = libraryRoot.resolve("Brandon Sanderson/The Way of Kings")
                    val elsewhere = Files.createTempDirectory("listenup-executor-elsewhere-").resolve("02.m4b")
                    Files.move(bookDir.resolve("02.m4b"), elsewhere)

                    val broker = LibraryWriteBroker(SelfWriteRegistry { 0L }, WriteJournal(tempJournalDir()), SqlLibraryRootProvider(sql))
                    val executor = MoveManifestExecutor(broker, repo, LibraryLayoutLock())

                    val firstAttempt = executor.execute(entry)
                    firstAttempt.shouldBeInstanceOf<AppResult.Failure>()
                    // The DB was never touched — the broker failed before the executor's DB step ran.
                    sql.booksQueries
                        .selectById("b1")
                        .executeAsOne()
                        .root_rel_path shouldBe "messy"

                    newDir.resolve("01.m4b").toFile().exists() shouldBe true
                    Files.move(elsewhere, bookDir.resolve("02.m4b"))

                    val secondAttempt = executor.execute(entry)
                    secondAttempt shouldBe AppResult.Success(Unit)

                    newDir.resolve("01.m4b").toFile().exists() shouldBe true
                    newDir.resolve("02.m4b").toFile().exists() shouldBe true
                    newDir.resolve("03.m4b").toFile().exists() shouldBe true
                    bookDir.toFile().exists() shouldBe false
                    // Exactly one copy — the retry didn't duplicate the already-moved file 1.
                    newDir.toFile().listFiles()?.size shouldBe 3

                    sql.booksQueries
                        .selectById("b1")
                        .executeAsOne()
                        .root_rel_path shouldBe
                        "Brandon Sanderson/The Way of Kings"
                }
            }
        }

        test("a move prunes the series and author folders it emptied, and never the library root") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-executor-prune-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedCatalog(sql)

                // The production shape: an author folder holding one series folder holding one book.
                val oldBookPath = "Arthur C. Clarke/Odyssey/Book 1 - 2001 A Space Odyssey"
                val bookDir = libraryRoot.resolve(oldBookPath).also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")

                runTest {
                    val repo = buildBookRepository(sql, driver)
                    repo.upsert(
                        bookPayloadFixture(
                            id = "b1",
                            title = "The Way of Kings",
                            rootRelPath = oldBookPath,
                            contributors = [authorPayload("c1", "Brandon Sanderson")],
                            audioFiles = [audioFilePayload("af1", "01.m4b")],
                        ),
                    )

                    val entry = OrganizePlanBuilder(sql).build(LibraryId("test-library"), settings).entries.single()
                    val broker = LibraryWriteBroker(SelfWriteRegistry { 0L }, WriteJournal(tempJournalDir()), SqlLibraryRootProvider(sql))
                    MoveManifestExecutor(broker, repo, LibraryLayoutLock()).execute(entry) shouldBe AppResult.Success(Unit)

                    libraryRoot.resolve("Brandon Sanderson/The Way of Kings/The Way of Kings.m4b").toFile().exists() shouldBe true
                    withClue("every folder the move left describing nothing goes, deepest first") {
                        bookDir.toFile().exists() shouldBe false
                        libraryRoot.resolve("Arthur C. Clarke/Odyssey").toFile().exists() shouldBe false
                        libraryRoot.resolve("Arthur C. Clarke").toFile().exists() shouldBe false
                    }
                    withClue("the library folder root is never an ancestor the walk may reach") {
                        libraryRoot.toFile().exists() shouldBe true
                    }
                }
            }
        }

        test("a move leaves every ancestor that still holds a sibling book") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-executor-prune-sibling-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedCatalog(sql)

                val oldBookPath = "Arthur C. Clarke/Odyssey/Book 1 - 2001 A Space Odyssey"
                val bookDir = libraryRoot.resolve(oldBookPath).also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")
                // A sibling the plan does not touch: the user's own, untracked, beside the moved book.
                val sibling =
                    libraryRoot.resolve("Arthur C. Clarke/Odyssey/Book 2 - 2010 Odyssey Two").also { Files.createDirectories(it) }
                Files.writeString(sibling.resolve("01.m4b"), "b")

                runTest {
                    val repo = buildBookRepository(sql, driver)
                    repo.upsert(
                        bookPayloadFixture(
                            id = "b1",
                            title = "The Way of Kings",
                            rootRelPath = oldBookPath,
                            contributors = [authorPayload("c1", "Brandon Sanderson")],
                            audioFiles = [audioFilePayload("af1", "01.m4b")],
                        ),
                    )

                    val entry = OrganizePlanBuilder(sql).build(LibraryId("test-library"), settings).entries.single()
                    val broker = LibraryWriteBroker(SelfWriteRegistry { 0L }, WriteJournal(tempJournalDir()), SqlLibraryRootProvider(sql))
                    MoveManifestExecutor(broker, repo, LibraryLayoutLock()).execute(entry) shouldBe AppResult.Success(Unit)

                    withClue("the sibling still lives in the series folder, so the chain stops there") {
                        bookDir.toFile().exists() shouldBe false
                        sibling.resolve("01.m4b").toFile().readText() shouldBe "b"
                        libraryRoot.resolve("Arthur C. Clarke/Odyssey").toFile().exists() shouldBe true
                        libraryRoot.resolve("Arthur C. Clarke").toFile().exists() shouldBe true
                    }
                }
            }
        }

        test("re-running a pruning manifest after it already landed converges without error") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-executor-prune-rerun-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedCatalog(sql)

                val oldBookPath = "Arthur C. Clarke/Odyssey/Book 1 - 2001 A Space Odyssey"
                val bookDir = libraryRoot.resolve(oldBookPath).also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")

                runTest {
                    val repo = buildBookRepository(sql, driver)
                    repo.upsert(
                        bookPayloadFixture(
                            id = "b1",
                            title = "The Way of Kings",
                            rootRelPath = oldBookPath,
                            contributors = [authorPayload("c1", "Brandon Sanderson")],
                            audioFiles = [audioFilePayload("af1", "01.m4b")],
                        ),
                    )

                    val entry = OrganizePlanBuilder(sql).build(LibraryId("test-library"), settings).entries.single()
                    val broker = LibraryWriteBroker(SelfWriteRegistry { 0L }, WriteJournal(tempJournalDir()), SqlLibraryRootProvider(sql))
                    val executor = MoveManifestExecutor(broker, repo, LibraryLayoutLock())
                    executor.execute(entry) shouldBe AppResult.Success(Unit)

                    // The crash-resume shape: the same entry again, every op already applied but the
                    // path not yet rewritten. The ancestors are gone, so each prune op must skip
                    // rather than fail.
                    val _ = sql.booksQueries.updateRootRelPath(root_rel_path = oldBookPath, revision = 99L, updated_at = 0L, id = "b1")
                    executor.execute(entry) shouldBe AppResult.Success(Unit)

                    val newDir = libraryRoot.resolve("Brandon Sanderson/The Way of Kings")
                    newDir.toFile().listFiles()?.map { it.name } shouldBe ["The Way of Kings.m4b"]
                    libraryRoot.resolve("Arthur C. Clarke").toFile().exists() shouldBe false
                    libraryRoot.toFile().exists() shouldBe true
                    sql.booksQueries
                        .selectById("b1")
                        .executeAsOne()
                        .root_rel_path shouldBe "Brandon Sanderson/The Way of Kings"
                }
            }
        }

        test("watcher silence: executing a manifest fires zero watcher events") {
            withSqlDatabase {
                val libraryRoot = Files.createTempDirectory("listenup-executor-watcher-")
                sql.seedTestLibraryAndFolder(folderPath = libraryRoot.toString())
                seedCatalog(sql)

                val bookDir = libraryRoot.resolve("messy").also { Files.createDirectories(it) }
                Files.writeString(bookDir.resolve("01.m4b"), "a")

                runBlocking {
                    val repo = buildBookRepository(sql, driver)
                    repo.upsert(
                        bookPayloadFixture(
                            id = "b1",
                            title = "The Way of Kings",
                            rootRelPath = "messy",
                            contributors = [authorPayload("c1", "Brandon Sanderson")],
                            audioFiles = [audioFilePayload("af1", "01.m4b")],
                        ),
                    )

                    val plan = OrganizePlanBuilder(sql).build(LibraryId("test-library"), settings)
                    val entry = plan.entries.single()

                    val registry = SelfWriteRegistry { System.currentTimeMillis() }
                    val broker =
                        LibraryWriteBroker(
                            registry,
                            WriteJournal(tempJournalDir()),
                            SqlLibraryRootProvider(sql),
                            suppressionTtlMs = 30_000,
                        )
                    val executor = MoveManifestExecutor(broker, repo, LibraryLayoutLock())

                    withSuppressingWatcher(libraryRoot.toString(), registry) { watcher ->
                        val emissions = mutableListOf<IoPath>()
                        val collector =
                            launch(start = CoroutineStart.UNDISPATCHED) {
                                watcher.events.collect { emissions.add(it) }
                            }

                        val result = executor.execute(entry)
                        result shouldBe AppResult.Success(Unit)
                        delay(1_500) // settle window + inotify latency

                        withClue("organize move must never wake the watcher. emissions: $emissions") {
                            emissions.size shouldBe 0
                        }

                        collector.cancel()
                    }
                }
            }
        }

        test("identity invariant: a real rescan of the new location resolves to the SAME bookId, not a new one") {
            audioLibrary { book("messy") { tracks(count = 2) { "0$it.m4b" } } }.use { fixture ->
                withSqlDatabase {
                    sql.seedTestLibraryAndFolder(folderPath = fixture.root.toString())
                    seedCatalog(sql)

                    runTest {
                        val repo = buildBookRepository(sql, driver)
                        repo.upsert(
                            bookPayloadFixture(
                                id = "b1",
                                title = "The Way of Kings",
                                rootRelPath = "messy",
                                contributors = [authorPayload("c1", "Brandon Sanderson")],
                                audioFiles =
                                    [
                                        audioFilePayload("af1", "01.m4b"),
                                        audioFilePayload("af2", "02.m4b", index = 1),
                                    ],
                            ),
                        )

                        val plan = OrganizePlanBuilder(sql).build(LibraryId("test-library"), settings)
                        val entry = plan.entries.single()
                        val broker =
                            LibraryWriteBroker(
                                SelfWriteRegistry { 0L },
                                WriteJournal(tempJournalDir()),
                                SqlLibraryRootProvider(sql),
                            )
                        val executor = MoveManifestExecutor(broker, repo, LibraryLayoutLock())
                        executor.execute(entry) shouldBe AppResult.Success(Unit)

                        // A REAL Walker -> Grouper -> Analyzer pass over the moved library root — exactly
                        // what a normal rescan would produce, no organizer knowledge involved.
                        val libraryPath = IoPath(fixture.root.toString())
                        val metadataReader = AbsMetadataReader(contractJson)
                        val embeddedParser = EmbeddedMetadataParser(detector = AudioFormatDetector(), parsers = [])
                        val files = Walker().walk(libraryPath)
                        val candidates = Grouper().group(files)
                        val analyzer = Analyzer(libraryPath, metadataReader, embeddedParser)
                        val analyzed = analyzer.analyze(candidates).toList().mapNotNull { it.getOrNull() }

                        val movedBook = analyzed.single { it.candidate.rootRelPath == entry.toRootRelPath }

                        // The natural-key path-lookup in resolveOrInsert must hit on the FIRST branch —
                        // the whole point of updating the DB in the same logical step as the disk move —
                        // so the same bookId comes back and wasNew is false. If the organizer's DB write
                        // had been skipped, this would instead fall through to the inode-match branch
                        // (still same-book, thanks to the scanner's own move-detection) or, worse, mint a
                        // brand-new UUID.
                        val outcome =
                            repo.resolveOrInsert(
                                libraryId = LibraryId("test-library"),
                                folderId = FolderId("test-folder"),
                                analyzed = movedBook,
                                pendingCover = null,
                                systemCollectionId = null,
                                contributorIds = null,
                                seriesIds = null,
                            )

                        val success = outcome.shouldBeInstanceOf<AppResult.Success<IngestOutcome>>()
                        success.data.bookId shouldBe BookId("b1")
                        success.data.wasNew shouldBe false
                    }
                }
            }
        }
    })

private suspend fun withSuppressingWatcher(
    libraryRoot: String,
    registry: SelfWriteRegistry,
    block: suspend (FolderWatcher) -> Unit,
) {
    val supervisor = SupervisorJob()
    val scope = CoroutineScope(supervisor + Dispatchers.Default)
    val watcher =
        FolderWatcher(
            libraryRoot = IoPath(libraryRoot),
            scope = scope,
            debouncer = StableSizeDebouncer(settle = 50.milliseconds, poll = 25.milliseconds),
            selfWrites = registry,
        )
    try {
        watcher.start()
        delay(150)
        block(watcher)
    } finally {
        watcher.close()
        scope.cancel()
    }
}

/**
 * Every LIVE `collection_books.collection_id` for [bookId], via a raw query — no
 * `selectByBookId` query exists on `CollectionBooksQueries` (its lookups are keyed by the
 * synthetic `id`, not by book), so this reads the column set directly for the before/after
 * membership comparison.
 */
private fun collectionIdsForBook(
    driver: app.cash.sqldelight.db.SqlDriver,
    bookId: String,
): List<String> {
    val result = mutableListOf<String>()
    driver.executeQuery(
        identifier = null,
        sql = "SELECT collection_id FROM collection_books WHERE book_id = ? AND deleted_at IS NULL ORDER BY collection_id",
        parameters = 1,
        binders = { bindString(0, bookId) },
        mapper = { cursor ->
            while (cursor.next().value) {
                cursor.getString(0)?.let { result += it }
            }
            app.cash.sqldelight.db.QueryResult
                .Value(Unit)
        },
    )
    return result
}

private fun seedCollectionMembership(
    sql: ListenUpDatabase,
    collectionId: String,
    ownerId: String,
    bookId: String,
) {
    sql.transaction {
        val _ =
            sql.collectionsQueries.insert(
                id = collectionId,
                library_id = "test-library",
                owner_id = ownerId,
                name = "Test Collection",
                type = "CUSTOM",
                created_at = 1L,
                updated_at = 1L,
                revision = 0L,
                deleted_at = null,
                client_op_id = null,
            )
        val _ =
            sql.collectionBooksQueries.insert(
                id = "$collectionId:$bookId",
                collection_id = collectionId,
                book_id = bookId,
                created_at = 1L,
                updated_at = 1L,
                revision = 0L,
                deleted_at = null,
                client_op_id = null,
            )
    }
}

private fun seedPlaybackPosition(
    sql: ListenUpDatabase,
    userId: String,
    bookId: String,
) {
    sql.transaction {
        val _ =
            sql.playbackPositionsQueries.insert(
                id = "$userId:$bookId",
                user_id = userId,
                book_id = bookId,
                position_ms = 42_000L,
                last_played_at = 1L,
                finished = 0L,
                playback_speed = 1.0,
                volume_boost_db = 0.0,
                measured_gain_db = null,
                finished_at = null,
                has_custom_speed = 0L,
                has_custom_boost = 0L,
                current_chapter_id = null,
                revision = 0L,
                created_at = 1L,
                updated_at = 1L,
                deleted_at = null,
                client_op_id = null,
            )
    }
}

/** Seeds the `contributors`/`book_series` catalogue rows the junction-row FKs require. */
private fun seedCatalog(sql: ListenUpDatabase) {
    sql.transaction {
        val _ =
            sql.contributorsQueries.insert(
                id = "c1",
                normalized_name = "brandon sanderson",
                name = "Brandon Sanderson",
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
}

private fun buildBookRepository(
    sql: ListenUpDatabase,
    driver: app.cash.sqldelight.db.SqlDriver,
): BookRepository {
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
    )
}

private fun authorPayload(
    id: String,
    name: String,
) = com.calypsan.listenup.api.sync
    .BookContributorPayload(id = id, name = name, sortName = null, role = "author", creditedAs = null)

private fun audioFilePayload(
    id: String,
    filename: String,
    index: Int = 0,
) = com.calypsan.listenup.api.sync.BookAudioFilePayload(
    id = id,
    index = index,
    filename = filename,
    format = "m4b",
    codec = "aac",
    duration = 1_000L,
    size = 1_000L,
)
