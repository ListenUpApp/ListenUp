package com.calypsan.listenup.server.organize

import com.calypsan.listenup.api.BookService
import com.calypsan.listenup.api.ScannerService
import com.calypsan.listenup.api.dto.BookUpdate
import com.calypsan.listenup.api.dto.scan.ScanIssueReason
import com.calypsan.listenup.api.error.ScanError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.embeddedmeta.fixtures.buildMp3File
import com.calypsan.listenup.server.module
import com.calypsan.listenup.server.scanner.ScanIssueRepository
import com.calypsan.listenup.server.scanner.ScanOrchestrator
import com.calypsan.listenup.server.services.LibraryLayoutLock
import com.calypsan.listenup.server.services.LibraryRegistry
import com.calypsan.listenup.server.testing.authedService
import com.calypsan.listenup.server.testing.setupRootUser
import com.calypsan.listenup.server.testing.useIsolatedTestConfig
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.div
import kotlin.io.path.isRegularFile
import kotlin.io.path.relativeTo
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.ktor.ext.inject

/**
 * An edited book the organizer moves must not come back to the admin as a folder with a problem.
 *
 * Everything is real: the server, the library on disk, the file watcher, the edit over RPC, and the
 * two follow-ups an edit owes, the move and the `listenup.json` rewrite, at their production delays.
 * The one thing arranged is that the move has to wait, by holding the lock a scan holds while it saves.
 * A slow disk or a book of many files delays it the same way.
 */
class EditedBookLeavesNoIssueE2ETest :
    FunSpec({

        test("a move that outlasts the listenup.json delay leaves nothing behind and raises no issue") {
            withLibraryServer({ timeMachine() }) { library, token ->
                val layoutLock by application.inject<LibraryLayoutLock>()
                val bookId = awaitBookId()
                val scanner = authedService<ScannerService>(token)

                coroutineScope {
                    val scanSaving = launch { layoutLock.withLock { delay(MOVE_HELD_UP_MS) } }
                    authedService<BookService>(token)
                        .updateBook(BookId(bookId), BookUpdate(title = "Time Travels"))
                        .shouldBeInstanceOf<AppResult.Success<Unit>>()
                    scanSaving.join()
                }
                awaitPath(bookId, "H. G. Wells/Time Travels")
                // Not asserted here: where the file went instead is what the checks below report.
                val _ =
                    withTimeoutOrNull(SIDECAR_GRACE_MS) {
                        while ("H. G. Wells/Time Travels/listenup.json" !in library.files()) delay(POLL_MS)
                    }
                scanNow()

                withClue("the inbox after the next scan") {
                    scanner.listScanIssues() shouldBe AppResult.Success([])
                }
                library.files() shouldContainExactlyInAnyOrder
                    [
                        "H. G. Wells/Time Travels/Time Travels.mp3",
                        "H. G. Wells/Time Travels/cover.jpg",
                        "H. G. Wells/Time Travels/listenup.json",
                    ]
                Files.exists(library / "H. G. Wells" / "The Time Machine") shouldBe false
            }
        }

        test("a folder that really has no audio is reported, and an issue whose folder is gone is not") {
            val setUp: Path.() -> Unit = {
                timeMachine()
                (this / "Jules Verne" / "Notes").createDirectories()
                (this / "Jules Verne" / "Notes" / "cover.jpg").writeText("img")
            }
            withLibraryServer(setUp) { _, token ->
                val _ = awaitBookId()
                val issues by application.inject<ScanIssueRepository>()
                val registry by application.inject<LibraryRegistry>()
                scanNow()
                // What a server that ran an earlier version has in its database.
                issues.record(
                    registry.currentLibrary(),
                    "H. G. Wells/An Old Title",
                    ScanIssueReason.NO_RECOGNIZED_AUDIO,
                    "found: listenup.json",
                )

                val listed = authedService<ScannerService>(token).listScanIssues()

                listed.shouldBeInstanceOf<AppResult.Success<*>>()
                (listed as AppResult.Success).data.map { it.rootRelPath } shouldBe ["Jules Verne/Notes"]
            }
        }
    })

private const val AWAIT_MS = 30_000L
private const val POLL_MS = 100L

/** Longer than the 5 s after an edit at which `listenup.json` is written. */
private const val MOVE_HELD_UP_MS = 6_500L
private const val SIDECAR_GRACE_MS = 3_000L

private fun withLibraryServer(
    setUp: Path.() -> Unit,
    block: suspend ApplicationTestBuilder.(library: Path, token: String) -> Unit,
) {
    val library = Files.createTempDirectory("edited-book-e2e-")
    try {
        library.setUp()
        testApplication {
            useIsolatedTestConfig(libraryPath = library.toString(), watchEnabled = true)
            application { module() }
            block(library, setupRootUser().token)
        }
    } finally {
        library.toFile().deleteRecursively()
    }
}

/** One book at its canonical path, so an edit to its title moves it. */
private fun Path.timeMachine() {
    val book = (this / "H. G. Wells" / "The Time Machine").createDirectories()
    (book / "The Time Machine.mp3").writeBytes(
        buildMp3File {
            id3v2(version = 4) {
                textFrame("TIT2", "The Time Machine")
                textFrame("TPE1", "H. G. Wells")
            }
            mpegFrames(durationSeconds = 5)
        },
    )
    (book / "cover.jpg").writeText("img")
}

private fun Path.files(): List<String> =
    Files.walk(this).use { paths ->
        paths.filter { it.isRegularFile() }.map { it.relativeTo(this).toString() }.toList()
    }

private suspend fun ApplicationTestBuilder.scanNow() {
    val orchestrator by application.inject<ScanOrchestrator>()
    val registry by application.inject<LibraryRegistry>()
    withTimeout(AWAIT_MS) {
        var scan = orchestrator.scanLibrary(registry.currentLibrary())
        // The scan the server runs as it starts can still be under way.
        while ((scan as? AppResult.Failure)?.error is ScanError.AlreadyRunning) {
            delay(POLL_MS)
            scan = orchestrator.scanLibrary(registry.currentLibrary())
        }
        scan.shouldBeInstanceOf<AppResult.Success<*>>()
    }
}

private suspend fun ApplicationTestBuilder.awaitBookId(): String {
    val db by application.inject<ListenUpDatabase>()
    val registry by application.inject<LibraryRegistry>()
    return withTimeout(AWAIT_MS) {
        val libraryId = registry.currentLibrary().value

        fun find(): String? {
            val books = db.booksQueries.selectLiveIdsAndPathsForLibrary(libraryId).executeAsList()
            return books.firstOrNull()?.id
        }
        var id = find()
        while (id == null) {
            delay(POLL_MS)
            id = find()
        }
        id
    }
}

private suspend fun ApplicationTestBuilder.awaitPath(
    bookId: String,
    path: String,
) {
    val db by application.inject<ListenUpDatabase>()
    withTimeout(AWAIT_MS) {
        fun current() = db.booksQueries.selectById(bookId).executeAsOne()
        while (current().root_rel_path != path) delay(POLL_MS)
    }
}
