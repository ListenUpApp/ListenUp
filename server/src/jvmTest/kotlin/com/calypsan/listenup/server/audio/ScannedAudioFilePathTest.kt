package com.calypsan.listenup.server.audio

import com.calypsan.listenup.api.sync.CoverPayload
import com.calypsan.listenup.api.sync.CoverSource
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.server.cover.CoverInfo
import com.calypsan.listenup.server.scanner.AudioLibraryFixture
import com.calypsan.listenup.server.scanner.audioLibrary
import com.calypsan.listenup.server.scanner.scannedLibrary
import com.calypsan.listenup.server.testing.shouldSucceed
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeUnique
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.nio.file.Files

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
