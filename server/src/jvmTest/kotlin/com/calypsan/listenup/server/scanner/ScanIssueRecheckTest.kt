package com.calypsan.listenup.server.scanner

import com.calypsan.listenup.api.dto.scan.ScanIssueReason
import com.calypsan.listenup.api.error.ScanError
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.server.services.LibraryLayoutLock
import com.calypsan.listenup.server.services.SqlRecordedBooks
import com.calypsan.listenup.server.testing.SqlTestDatabases
import com.calypsan.listenup.server.testing.seedTestBook
import com.calypsan.listenup.server.testing.seedTestLibraryAndFolder
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.deleteExisting
import kotlin.io.path.div
import kotlin.io.path.moveTo
import kotlin.io.path.writeText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

private val LIBRARY = LibraryId("test-library")
private const val SETTLE_MS = 300L

/** Enough for two issues to be recorded at different times, and so be read in a known order. */
private const val CLOCK_TICK_MS = 5L
private const val PLACE = "Mary Shelley/Frankenstein"

/** What makes a recorded scan issue go away by itself, and what must keep it, over a real library folder. */
class ScanIssueRecheckTest :
    FunSpec({

        /** Whether an issue recorded for [PLACE] is still listed, with the library as [arrange] leaves it. */
        fun isListed(
            reason: ScanIssueReason = ScanIssueReason.NO_RECOGNIZED_AUDIO,
            arrange: SqlTestDatabases.(library: Path) -> Unit,
        ): Boolean {
            var listed = false
            withSqlDatabase {
                val library = tempLibrary()
                sql.seedTestLibraryAndFolder(folderPath = library.toString())
                arrange(library)
                runTest {
                    val issues = ScanIssueRepository(sql, LibraryLayoutLock(), SqlRecordedBooks(sql))
                    issues.record(LIBRARY, PLACE, reason, "detail")
                    listed = issues.listOpen(LIBRARY).isNotEmpty()
                    withClue("an issue that is over is forgotten, not hidden") {
                        issues.pathsWithIssues(LIBRARY).isNotEmpty() shouldBe listed
                    }
                }
            }
            return listed
        }

        test("a folder with files but no audio stays listed") {
            isListed { library -> library.file("$PLACE/cover.jpg") } shouldBe true
        }

        test("a folder whose only audio is a book in a folder below it stays listed") {
            isListed { library ->
                library.file("$PLACE/cover.jpg")
                library.file("$PLACE/Another Book/01.mp3")
            } shouldBe true
        }

        test("a folder that is gone is dropped, whatever was wrong with it") {
            ScanIssueReason.entries.forEach { reason ->
                withClue(reason) {
                    isListed(reason) { library -> library.file("Mary Shelley/The Last Man/01.mp3") } shouldBe false
                }
            }
        }

        test("a folder that has audio by now is dropped, in disc folders too") {
            isListed { library -> library.file("$PLACE/01.mp3") } shouldBe false
            isListed { library -> library.file("$PLACE/CD1/01.mp3") } shouldBe false
        }

        test("audio the scan would not take keeps the issue: a link out of the library, a dangling link, a linked disc folder") {
            val outside = tempLibrary().apply { file("CD1/01.mp3") }
            isListed { library ->
                library.file("$PLACE/cover.jpg")
                val _ = (library / PLACE / "book.mp3").createSymbolicLinkPointingTo(outside / "CD1" / "01.mp3")
            } shouldBe true
            isListed { library ->
                library.file("$PLACE/cover.jpg")
                val _ = (library / PLACE / "book.mp3").createSymbolicLinkPointingTo(outside / "gone.mp3")
            } shouldBe true
            isListed { library ->
                library.file("$PLACE/cover.jpg")
                val _ = (library / PLACE / "CD1").createSymbolicLinkPointingTo(outside / "CD1")
            } shouldBe true
        }

        test("a link to audio inside the library is audio, as it is to the scan") {
            isListed { library ->
                library.file("Mary Shelley/Shared/01.mp3")
                library.file("$PLACE/cover.jpg")
                val _ =
                    (library / PLACE / "01.mp3")
                        .createSymbolicLinkPointingTo(library / "Mary Shelley" / "Shared" / "01.mp3")
            } shouldBe false
        }

        test("extras are dropped once the folder above them holds audio, as they are part of that book now") {
            isListed { library ->
                library.file("$PLACE/notes.pdf")
                library.file("Mary Shelley/CD1/01.mp3")
            } shouldBe false
        }

        test("audio loose in the library folder adopts nothing, nor does audio in a folder alongside") {
            isListed { library ->
                library.file("$PLACE/notes.pdf")
                library.file("loose.mp3")
                library.file("Mary Shelley/The Last Man/01.mp3")
            } shouldBe true
        }

        test("a cancelled read keeps what it had already settled") {
            withSqlDatabase {
                val library = tempLibrary()
                sql.seedTestLibraryAndFolder(folderPath = library.toString())
                library.file("$PLACE/listenup.json")
                runTest {
                    val asked = CompletableDeferred<Unit>()
                    val neverAnswers =
                        RecordedBooks { _, _ ->
                            asked.complete(Unit)
                            awaitCancellation()
                        }
                    val issues = ScanIssueRepository(sql, LibraryLayoutLock(), neverAnswers)
                    issues.record(LIBRARY, "A Folder That Is Gone", ScanIssueReason.NO_RECOGNIZED_AUDIO, null)
                    withContext(Dispatchers.Default) { delay(CLOCK_TICK_MS) }
                    issues.record(LIBRARY, PLACE, ScanIssueReason.NO_RECOGNIZED_AUDIO, null)

                    val read = launch { val _ = issues.listOpen(LIBRARY) }
                    asked.await()
                    read.cancelAndJoin()

                    issues.pathsWithIssues(LIBRARY) shouldBe setOf(PLACE)
                }
            }
        }

        test("another kind of issue is not dropped because the folder has audio") {
            isListed(ScanIssueReason.FILE_UNREADABLE) { library -> library.file("$PLACE/01.mp3") } shouldBe true
        }

        test("a folder left with only the server's listenup.json is dropped") {
            isListed { library -> library.file("$PLACE/listenup.json") } shouldBe false
        }

        test("a book that lost its audio stays listed, though only listenup.json is left in its folder") {
            isListed { library ->
                library.file("$PLACE/listenup.json")
                sql.seedTestBook(bookId = "b1", rootRelPath = PLACE)
            } shouldBe true
        }

        test("an empty library folder looks like a share that is not mounted, so nothing is dropped") {
            isListed { } shouldBe true
        }

        test("a library folder that cannot be read keeps its issues") {
            isListed { library -> library.deleteExisting() } shouldBe true
        }

        test("a scan that walked a book mid-move reports nothing once the move is done") {
            withSqlDatabase {
                val library = tempLibrary()
                sql.seedTestLibraryAndFolder(folderPath = library.toString())
                library.file("$PLACE/cover.jpg")
                library.file("Jules Verne/Notes/cover.jpg")
                runTest {
                    val layoutLock = LibraryLayoutLock()
                    val issues = ScanIssueRepository(sql, layoutLock, SqlRecordedBooks(sql))
                    val moveFinishes = CompletableDeferred<Unit>()
                    val moveStarted = CompletableDeferred<Unit>()
                    val move =
                        launch {
                            layoutLock.withLock {
                                moveStarted.complete(Unit)
                                moveFinishes.await()
                                val _ = (library / PLACE).moveTo(library / "Mary Shelley" / "The Modern Prometheus")
                            }
                        }
                    moveStarted.await()
                    val reconcile =
                        launch {
                            issues.reconcile(
                                libraryId = LIBRARY,
                                folderRoots = [library.toString()],
                                importedRelPaths = [],
                                errors =
                                    [
                                        ScanError.NoRecognizedAudio(path = "$library/$PLACE"),
                                        ScanError.NoRecognizedAudio(path = "$library/Jules Verne/Notes"),
                                    ],
                            )
                        }
                    // Real time: the reads and writes run on real threads.
                    withContext(Dispatchers.Default) { delay(SETTLE_MS) }
                    withClue("nothing is recorded while the move is under way") {
                        issues.pathsWithIssues(LIBRARY).shouldBeEmpty()
                    }
                    moveFinishes.complete(Unit)
                    move.join()
                    reconcile.join()

                    issues.pathsWithIssues(LIBRARY) shouldBe setOf("Jules Verne/Notes")
                }
            }
        }
    })

private fun tempLibrary(): Path = Files.createTempDirectory("scan-issue-recheck-").also { it.toFile().deleteOnExit() }

private fun Path.file(relPath: String) {
    val file = this / relPath
    file.parent.createDirectories()
    file.writeText("x")
}
