@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.calypsan.listenup.server.sidecar

import com.calypsan.listenup.api.dto.auth.RegistrationPolicy
import com.calypsan.listenup.server.io.hashBytesSha256
import com.calypsan.listenup.server.librarywrite.LibraryWriteBroker
import com.calypsan.listenup.server.librarywrite.isPosix
import com.calypsan.listenup.server.librarywrite.makeReadOnly
import com.calypsan.listenup.server.librarywrite.SelfWriteRegistry
import com.calypsan.listenup.server.librarywrite.SqlLibraryRootProvider
import com.calypsan.listenup.server.librarywrite.WriteJournal
import com.calypsan.listenup.server.services.LibraryLayoutLock
import com.calypsan.listenup.server.settings.ServerSettingsRepository
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.seedTestBook
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.withSqlDatabase
import com.calypsan.listenup.server.librarywrite.bytesAt
import com.calypsan.listenup.server.librarywrite.writeExternally
import io.kotest.assertions.withClue
import io.kotest.matchers.string.shouldContain
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

/** The debounce window used across these tests — short is irrelevant, time is virtual. */
private const val WINDOW_MS = 5_000L

private const val SETTLE_MS = 300L

/**
 * Tests for [SidecarWriter] — the per-book debounced write-through pipeline: curation-dirty
 * signal → debounce → assemble → broker write → hash record. Virtual time via [runTest]
 * drives the debounce; the broker writes to a real temp library folder.
 */
class SidecarWriterTest :
    FunSpec({

        fun tempLibraryDir(): String = Files.createTempDirectory("sidecar-writer-test-").toString()

        /** Seeds a book the way a scan finds one: a DB row AND the folder its audio lives in. */
        fun SqlTestDatabases.seedBookInFolder(
            libraryDir: String,
            bookId: String,
            folder: String,
        ) {
            sql.seedTestBook(bookId = bookId, rootRelPath = folder)
            SystemFileSystem.createDirectories(Path(libraryDir, folder))
        }

        fun SqlTestDatabases.writer(
            scope: CoroutineScope,
            libraryDir: String,
            layoutLock: LibraryLayoutLock = LibraryLayoutLock(),
        ): SidecarWriter =
            SidecarWriter(
                db = sql,
                assembler = SidecarAssembler(),
                broker =
                    LibraryWriteBroker(
                        registry = SelfWriteRegistry { 0L },
                        journal = WriteJournal(Path(Files.createTempDirectory("sidecar-journal-").toString())),
                        // The real provider, reading the folder seeded below — so these tests prove
                        // the writer's paths survive containment rather than bypassing it.
                        libraryRoots = SqlLibraryRootProvider(sql),
                    ),
                writeState = SidecarWriteStateRepository(sql),
                settings = ServerSettingsRepository(sql, RegistrationPolicy.CLOSED),
                layoutLock = layoutLock,
                scope = scope,
                debounceMs = WINDOW_MS,
            ).also { sql.seedTestLibraryAndFolder(folderPath = libraryDir) }

        test("two markDirty calls within the window coalesce to one write after the window") {
            withSqlDatabase {
                runTest {
                    val lib = tempLibraryDir()
                    val writer = writer(backgroundScope, lib)
                    seedBookInFolder(lib, bookId = "book1", folder = "MyBook")
                    val target = Path(lib, "MyBook", "listenup.json")

                    writer.markDirty("book1")
                    advanceTimeBy(3_000L)
                    writer.markDirty("book1") // restarts the window — the first pending write is cancelled

                    // t = 5.5s: past the FIRST window but only 2.5s into the second — nothing written yet.
                    advanceTimeBy(2_500L)
                    SystemFileSystem.exists(target) shouldBe false

                    // t = 8.5s: past the second window — the single coalesced write has landed.
                    advanceTimeBy(3_000L)
                    writer.awaitQuiescent()
                    SystemFileSystem.exists(target) shouldBe true
                }
            }
        }

        test("the written bytes parse back to the assembled sidecar and the state row records the hash") {
            withSqlDatabase {
                runTest {
                    val lib = tempLibraryDir()
                    val writer = writer(backgroundScope, lib)
                    seedBookInFolder(lib, bookId = "book1", folder = "MyBook")

                    writer.markDirty("book1")
                    advanceTimeBy(WINDOW_MS + 1)
                    writer.awaitQuiescent()

                    val target = Path(lib, "MyBook", "listenup.json")
                    val bytes = SystemFileSystem.source(target).buffered().use { it.readByteArray() }
                    val parsed = SidecarJson.parseOrNull(bytes)
                    parsed.shouldNotBeNull()
                    parsed.metadata.title shouldBe "Test Book book1"

                    val state = SidecarWriteStateRepository(sql).findByBookId("book1")
                    state.shouldNotBeNull()
                    state.contentHashHex shouldBe hashBytesSha256(bytes)
                }
            }
        }

        test("a tagged book's sidecar carries the tag names, sorted") {
            withSqlDatabase {
                runTest {
                    val lib = tempLibraryDir()
                    val writer = writer(backgroundScope, lib)
                    seedBookInFolder(lib, bookId = "book1", folder = "MyBook")
                    sql.transaction {
                        sql.tagsQueries.insert("t1", "zeta", "zeta", 1L, 1L, 1L, null, null)
                        sql.tagsQueries.insert("t2", "alpha", "alpha", 1L, 1L, 1L, null, null)
                        sql.bookTagsQueries.insert("book1:t1", "book1", "t1", 1L, 1L, 1L, null, null)
                        sql.bookTagsQueries.insert("book1:t2", "book1", "t2", 1L, 1L, 1L, null, null)
                    }

                    writer.markDirty("book1")
                    advanceTimeBy(WINDOW_MS + 1)
                    writer.awaitQuiescent()

                    val target = Path(lib, "MyBook", "listenup.json")
                    val bytes = SystemFileSystem.source(target).buffered().use { it.readByteArray() }
                    val parsed = SidecarJson.parseOrNull(bytes)
                    parsed.shouldNotBeNull()
                    parsed.metadata.tags shouldContainExactly ["alpha", "zeta"]
                }
            }
        }

        test("an unchanged book is not rewritten — same bytes, so the file is left untouched") {
            withSqlDatabase {
                runTest {
                    val lib = tempLibraryDir()
                    val writer = writer(backgroundScope, lib)
                    seedBookInFolder(lib, bookId = "book1", folder = "MyBook")
                    val target = Path(lib, "MyBook", "listenup.json")

                    writer.markDirty("book1")
                    advanceTimeBy(WINDOW_MS + 1)
                    writer.awaitQuiescent()
                    val firstWrite = SystemFileSystem.metadataOrNull(target)?.size
                    firstWrite.shouldNotBeNull()

                    // Mark it again with nothing changed. The assembled bytes hash to what the state
                    // row already records, so the write must be skipped outright — this is what keeps
                    // scan-triggered maintenance from rewriting a whole library on every pass.
                    writeExternally(target, "SENTINEL — must survive an unchanged flush".encodeToByteArray())
                    writer.markDirty("book1")
                    advanceTimeBy(WINDOW_MS + 1)
                    writer.awaitQuiescent()

                    withClue("an unchanged flush must not touch the file at all") {
                        bytesAt(target).decodeToString() shouldBe "SENTINEL — must survive an unchanged flush"
                    }
                }
            }
        }

        test("a CHANGED book is rewritten — the skip guard must not wedge the writer shut") {
            withSqlDatabase {
                runTest {
                    val lib = tempLibraryDir()
                    val writer = writer(backgroundScope, lib)
                    seedBookInFolder(lib, bookId = "book1", folder = "MyBook")
                    val target = Path(lib, "MyBook", "listenup.json")

                    writer.markDirty("book1")
                    advanceTimeBy(WINDOW_MS + 1)
                    writer.awaitQuiescent()

                    // The control for the test above: change the book so the assembled bytes differ,
                    // and the guard must let the write through. A guard that always skipped would
                    // pass the unchanged test and silently break the feature.
                    sql.transaction {
                        sql.tagsQueries.insert("t1", "brandnew", "brandnew", 1L, 1L, 1L, null, null)
                        sql.bookTagsQueries.insert("book1:t1", "book1", "t1", 1L, 1L, 1L, null, null)
                    }
                    writer.markDirty("book1")
                    advanceTimeBy(WINDOW_MS + 1)
                    writer.awaitQuiescent()

                    withClue("a real change must still be written") {
                        bytesAt(target).decodeToString() shouldContain "brandnew"
                    }
                }
            }
        }

        test("backfillStaleSidecars queues every live book that has no sidecar yet") {
            withSqlDatabase {
                runTest {
                    val lib = tempLibraryDir()
                    val writer = writer(backgroundScope, lib)
                    seedBookInFolder(lib, bookId = "book1", folder = "BookOne")
                    seedBookInFolder(lib, bookId = "book2", folder = "BookTwo")

                    writer.backfillStaleSidecars()
                    advanceTimeBy(WINDOW_MS + 1)
                    writer.awaitQuiescent()

                    SystemFileSystem.exists(Path(lib, "BookOne", "listenup.json")) shouldBe true
                    SystemFileSystem.exists(Path(lib, "BookTwo", "listenup.json")) shouldBe true

                    // Second pass: everything is current, so nothing is queued and nothing is written.
                    writeExternally(Path(lib, "BookOne", "listenup.json"), "UNTOUCHED".encodeToByteArray())
                    writer.backfillStaleSidecars()
                    advanceTimeBy(WINDOW_MS + 1)
                    writer.awaitQuiescent()

                    withClue("a steady-state backfill must be a no-op") {
                        bytesAt(Path(lib, "BookOne", "listenup.json")).decodeToString() shouldBe "UNTOUCHED"
                    }
                }
            }
        }

        // 2026-09-25: a test library trashed while its server was down came back on the next start as
        // a tree of folders holding nothing but listenup.json — the startup backfill wrote a sidecar
        // for every book the DB still knew, creating each missing folder (and the root) to do it.
        // A missing folder is the scanner's news to deliver, not the sidecar writer's to undo.
        test("a book whose folder is gone gets no sidecar, and its folder is not recreated") {
            withSqlDatabase {
                runTest {
                    val lib = tempLibraryDir()
                    val writer = writer(backgroundScope, lib)
                    sql.seedTestBook(bookId = "book1", rootRelPath = "Deleted While Down")

                    writer.backfillStaleSidecars()
                    advanceTimeBy(WINDOW_MS + 1)
                    writer.awaitQuiescent()

                    SystemFileSystem.exists(Path(lib, "Deleted While Down")) shouldBe false
                    SidecarWriteStateRepository(sql).findByBookId("book1").shouldBeNull()
                    withClue("a folder that is gone is not a write failure to retry") {
                        writer.pendingBookIds().shouldBeEmpty()
                    }
                }
            }
        }

        test("sidecar_writes_enabled=false makes markDirty a no-op — no write, no state row") {
            withSqlDatabase {
                runTest {
                    val lib = tempLibraryDir()
                    val writer = writer(backgroundScope, lib)
                    seedBookInFolder(lib, bookId = "book1", folder = "MyBook")
                    ServerSettingsRepository(sql, RegistrationPolicy.CLOSED)
                        .setValue("sidecar_writes_enabled", "false")

                    writer.markDirty("book1")
                    advanceTimeBy(WINDOW_MS + 1)
                    writer.awaitQuiescent()

                    SystemFileSystem.exists(Path(lib, "MyBook", "listenup.json")) shouldBe false
                    SidecarWriteStateRepository(sql).findByBookId("book1").shouldBeNull()
                }
            }
        }

        test("a file-rooted (single-file) book skips the write entirely — no park, no retry churn") {
            withSqlDatabase {
                runTest {
                    val lib = tempLibraryDir()
                    val writer = writer(backgroundScope, lib)
                    // A bare audio file at the library root: the Grouper sets rootRelPath to the
                    // FILE path itself, so the resolved "book dir" is a regular file.
                    sql.seedTestBook(bookId = "book1", rootRelPath = "book1.m4b")
                    SystemFileSystem.sink(Path(lib, "book1.m4b")).buffered().use { it.write(byteArrayOf(1)) }

                    writer.markDirty("book1")
                    advanceTimeBy(WINDOW_MS + 1)
                    writer.awaitQuiescent()

                    // v1 posture: single-file books don't get sidecars — skip, don't park.
                    writer.pendingBookIds().shouldBeEmpty()
                    SidecarWriteStateRepository(sql).findByBookId("book1").shouldBeNull()
                    SystemFileSystem.exists(Path(lib, "book1.m4b", "listenup.json")) shouldBe false

                    // The retry sweep therefore has nothing to pick up — a no-op, not a loop.
                    writer.retryPending()
                    writer.pendingBookIds().shouldBeEmpty()
                }
            }
        }

        test("a write that comes due while the book is moving goes to the folder it moved to") {
            withSqlDatabase {
                runTest {
                    val lib = tempLibraryDir()
                    val layoutLock = LibraryLayoutLock()
                    val writer = writer(backgroundScope, lib, layoutLock)
                    seedBookInFolder(lib, bookId = "book1", folder = "Old Title")

                    layoutLock.withLock {
                        writer.markDirty("book1")
                        advanceTimeBy(WINDOW_MS + 1)
                        // Real time: the write's database reads run on real threads.
                        withContext(Dispatchers.Default) { delay(SETTLE_MS) }
                        // The move: files first, then the path in the database, as MoveManifestExecutor does.
                        SystemFileSystem.createDirectories(Path(lib, "New Title"))
                        val _ =
                            sql.booksQueries.updateRootRelPath(
                                root_rel_path = "New Title",
                                revision = 2L,
                                updated_at = 2L,
                                id = "book1",
                            )
                    }
                    writer.awaitQuiescent()

                    SystemFileSystem.exists(Path(lib, "Old Title", "listenup.json")) shouldBe false
                    SystemFileSystem.exists(Path(lib, "New Title", "listenup.json")) shouldBe true
                }
            }
        }

        test("a write that waited for the lock holds what the book is when it lands, not when it came due") {
            withSqlDatabase {
                runTest {
                    val lib = tempLibraryDir()
                    val layoutLock = LibraryLayoutLock()
                    val writer = writer(backgroundScope, lib, layoutLock)
                    seedBookInFolder(lib, bookId = "book1", folder = "MyBook")

                    layoutLock.withLock {
                        writer.markDirty("book1")
                        advanceTimeBy(WINDOW_MS + 1)
                        // Real time: the write's database reads run on real threads.
                        withContext(Dispatchers.Default) { delay(SETTLE_MS) }
                        // A tag edit does not queue a write of its own, so this one has to carry it.
                        sql.transaction {
                            sql.tagsQueries.insert("t1", "gothic", "gothic", 1L, 1L, 1L, null, null)
                            sql.bookTagsQueries.insert("book1:t1", "book1", "t1", 1L, 1L, 1L, null, null)
                        }
                    }
                    writer.awaitQuiescent()

                    val written =
                        SystemFileSystem
                            .source(Path(lib, "MyBook", "listenup.json"))
                            .buffered()
                            .use { it.readByteArray() }
                    SidecarJson
                        .parseOrNull(written)
                        .shouldNotBeNull()
                        .metadata.tags shouldContainExactly ["gothic"]
                }
            }
        }

        test("however many writes are due, a delete or a move waits behind only one of them") {
            withSqlDatabase {
                runTest {
                    val lib = tempLibraryDir()
                    val layoutLock = LibraryLayoutLock()
                    val writer = writer(backgroundScope, lib, layoutLock)
                    val books = ["book1", "book2", "book3", "book4"]
                    books.forEach { seedBookInFolder(lib, bookId = it, folder = it) }

                    fun written() = books.count { SystemFileSystem.exists(Path(lib, it, "listenup.json")) }

                    val writtenBeforeTheMove = CompletableDeferred<Int>()
                    layoutLock.withLock {
                        books.forEach { writer.markDirty(it) }
                        advanceTimeBy(WINDOW_MS + 1)
                        // The first write has to be in line before the move is; on a busy machine that takes longer.
                        withContext(Dispatchers.Default) { delay(4 * SETTLE_MS) }
                        backgroundScope.launch { layoutLock.withLock { writtenBeforeTheMove.complete(written()) } }
                        withContext(Dispatchers.Default) { delay(SETTLE_MS) }
                    }

                    writtenBeforeTheMove.await() shouldBe 1
                    writer.awaitQuiescent()
                    written() shouldBe books.size
                }
            }
        }

        test("a broker failure parks the book in the pending set; retryPending flushes it on recovery") {
            if (!isPosix()) return@test
            withSqlDatabase {
                runTest {
                    val lib = tempLibraryDir()
                    val writer = writer(backgroundScope, lib)
                    seedBookInFolder(lib, bookId = "book1", folder = "MyBook")
                    // A read-only book directory makes the broker's staged write fail typed.
                    val bookDir =
                        java.nio.file.Path
                            .of(lib, "MyBook")
                    Files.createDirectories(bookDir)
                    makeReadOnly(Path(bookDir.toString()))

                    writer.markDirty("book1")
                    advanceTimeBy(WINDOW_MS + 1)
                    writer.awaitQuiescent()

                    SidecarWriteStateRepository(sql).findByBookId("book1").shouldBeNull()
                    writer.pendingBookIds() shouldContainExactly setOf("book1")

                    // Recovery: restore write permission, retry.
                    Files.setPosixFilePermissions(
                        bookDir,
                        java.nio.file.attribute.PosixFilePermissions
                            .fromString("rwxr-xr-x"),
                    )
                    writer.retryPending()

                    SystemFileSystem.exists(Path(lib, "MyBook", "listenup.json")) shouldBe true
                    SidecarWriteStateRepository(sql).findByBookId("book1").shouldNotBeNull()
                    writer.pendingBookIds().shouldBeEmpty()
                }
            }
        }
    })
