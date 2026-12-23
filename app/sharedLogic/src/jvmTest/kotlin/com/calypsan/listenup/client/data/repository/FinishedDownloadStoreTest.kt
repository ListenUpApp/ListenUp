package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.dto.PreparedAudioFile
import com.calypsan.listenup.api.dto.PreparedPlayback
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.valueOrNull
import com.calypsan.listenup.client.data.local.db.AudioFileEntity
import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.client.data.local.db.DownloadEntity
import com.calypsan.listenup.client.data.local.db.DownloadState
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.images.StoragePaths
import com.calypsan.listenup.client.domain.model.AudioFile
import com.calypsan.listenup.client.domain.model.BookDownloadStatus
import com.calypsan.listenup.client.domain.model.DownloadPauseReason
import com.calypsan.listenup.client.download.DownloadFileManager
import com.calypsan.listenup.client.download.DownloadService
import com.calypsan.listenup.client.download.FakePlaybackPrepareRepository
import com.calypsan.listenup.client.playback.PlaybackTimelineBuilder
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import dev.mokkery.answering.calls
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import java.io.File
import java.nio.file.Files

/**
 * A device that loses power can keep the row that calls a download finished and lose the end of the file. These specs
 * pin that such a file is never played or counted as downloaded, that its download starts over, and that a whole file is
 * never mistaken for one.
 */
class FinishedDownloadStoreTest :
    FunSpec({
        test("a finished download whose file is whole plays from disk") {
            onDevice {
                finished("f1", bytesOnDisk = 100, totalBytes = 100)

                store.localPaths(["f1"]) shouldBe mapOf("f1" to pathOf("f1"))
                store.releaseCutShort() shouldBe 0
                row("f1").state shouldBe DownloadState.COMPLETED
            }
        }

        test("a file cut short is not handed to the player, and its download starts over") {
            onDevice {
                finished("f1", bytesOnDisk = 33, totalBytes = 138)
                finished("f2", bytesOnDisk = 50, totalBytes = 50)

                store.localPaths(["f1", "f2"]) shouldBe mapOf("f2" to pathOf("f2"))

                row("f1").shouldStartOver()
                row("f2").state shouldBe DownloadState.COMPLETED
                repository
                    .observeBookStatus(BookId(BOOK))
                    .first()
                    .shouldBeInstanceOf<BookDownloadStatus.Paused>()
                    .reason shouldBe DownloadPauseReason.INTERRUPTED
            }
        }

        test("pressing play on a book cut short streams it instead of failing on the local file") {
            onDevice {
                finished("f1", bytesOnDisk = 33, totalBytes = 138)
                val downloads = mock<DownloadService>()
                everySuspend { downloads.getLocalPaths(any()) } calls { store.localPaths(["f1"]) }

                val built =
                    PlaybackTimelineBuilder(downloads, signingRepository("f1")).build(
                        bookId = BookId(BOOK),
                        domainAudioFiles = [playable("f1", size = 138)],
                        serverUrl = "https://server",
                    )

                val timeline = built.valueOrNull().shouldNotBeNull().timeline
                timeline.isFullyDownloaded shouldBe false
                timeline.files.single().playbackUri shouldBe "https://server/audio/f1"
            }
        }

        test("the check at start-up releases every download cut short and leaves the whole ones alone") {
            onDevice {
                finished("cut", bytesOnDisk = 33, totalBytes = 138)
                finished("empty", bytesOnDisk = 0, totalBytes = 138)
                finished("whole", bytesOnDisk = 50, totalBytes = 50)

                store.releaseCutShort() shouldBe 2

                row("cut").shouldStartOver()
                row("empty").shouldStartOver()
                row("whole").state shouldBe DownloadState.COMPLETED
                File(pathOf("whole")).length() shouldBe 50
            }
        }

        test("a whole download stays finished when the server's file has since changed size") {
            onDevice {
                finished("f1", bytesOnDisk = 100, totalBytes = 100, librarySize = 120)

                store.releaseCutShort() shouldBe 0
                store.localPaths(["f1"]) shouldBe mapOf("f1" to pathOf("f1"))
            }
        }

        test("a whole download stays finished when its row recorded the wrong size but the library's matches") {
            onDevice {
                finished("f1", bytesOnDisk = 100, totalBytes = 40, librarySize = 100)

                store.releaseCutShort() shouldBe 0
                store.localPaths(["f1"]) shouldBe mapOf("f1" to pathOf("f1"))
            }
        }

        test("a file larger than every size we know is not cut short: it plays and is left alone") {
            onDevice {
                finished("f1", bytesOnDisk = 150, totalBytes = 100, librarySize = 120)

                store.releaseCutShort() shouldBe 0
                store.localPaths(["f1"]) shouldBe mapOf("f1" to pathOf("f1"))
            }
        }

        test("a file between the size it was sent at and the library's size is still cut short") {
            onDevice {
                finished("f1", bytesOnDisk = 110, totalBytes = 100, librarySize = 120)

                store.releaseCutShort() shouldBe 1
                row("f1").shouldStartOver()
            }
        }

        test("a file that arrived at a size nobody expected is not fetched again at every start") {
            onDevice {
                finished("f1", bytesOnDisk = 90, totalBytes = 100)
                db.downloadDao().updateState("f1", DownloadState.DOWNLOADING)

                repository.markCompleted("f1", pathOf("f1"), sizeBytes = 90, completedAt = 2L) shouldBe
                    AppResult.Success(true)

                store.releaseCutShort() shouldBe 0
                store.localPaths(["f1"]) shouldBe mapOf("f1" to pathOf("f1"))
            }
        }

        test("a file whose size nobody recorded is trusted unless it is empty") {
            onDevice {
                finished("f1", bytesOnDisk = 100, totalBytes = 0, librarySize = null)
                finished("f2", bytesOnDisk = 0, totalBytes = 0, librarySize = null)

                store.localPaths(["f1", "f2"]) shouldBe mapOf("f1" to pathOf("f1"))
            }
        }

        test("a missing file is found when it is played, and never by the check at start-up") {
            onDevice {
                finished("f1", bytesOnDisk = null, totalBytes = 100)

                store.releaseCutShort() shouldBe 0
                row("f1").state shouldBe DownloadState.COMPLETED

                store.localPaths(["f1"]) shouldBe emptyMap()
                row("f1").state shouldBe DownloadState.FAILED
            }
        }

        test("a file the server has since re-keyed waits for the play that moves it, and only then starts over") {
            onDevice {
                finished("old", bytesOnDisk = 33, totalBytes = 138, librarySize = null)
                db.audioFileDao().upsertAll([libraryFile("new", index = 0, size = 138).copy(filename = "old.m4b")])

                // Released now, it could never be moved to its new id, and the server no longer has the old one.
                store.releaseCutShort() shouldBe 0
                row("old").state shouldBe DownloadState.COMPLETED

                store.localPaths(["new"]) shouldBe emptyMap()
                db.downloadDao().getByAudioFileId("old").shouldBeNull()
                row("new").shouldStartOver()
            }
        }

        test("nothing is released before the library has synced") {
            onDevice {
                db.bookDao().deleteAll()
                finished("f1", bytesOnDisk = 33, totalBytes = 138, librarySize = null)

                store.releaseCutShort() shouldBe 0
                row("f1").state shouldBe DownloadState.COMPLETED
            }
        }

        test("a withdrawn book is left alone: the server would refuse its files") {
            onDevice {
                finished("f1", bytesOnDisk = 33, totalBytes = 138)
                db.bookDao().upsert(book().copy(deletedAt = 5L))
                db.audioFileDao().upsertAll([libraryFile("f1", index = 0, size = 138)])

                store.releaseCutShort() shouldBe 0
                row("f1").state shouldBe DownloadState.COMPLETED
            }
        }

        test("a book held for review is left alone: it may not be downloaded") {
            onDevice {
                finished("f1", bytesOnDisk = 33, totalBytes = 138)
                HeldBookFixture.seedSystemCollections(db)
                db.collectionBookDao().upsert(HeldBookFixture.membership(HeldBookFixture.INBOX, BOOK))

                store.releaseCutShort() shouldBe 0
                row("f1").state shouldBe DownloadState.COMPLETED
            }
        }

        test("a download removed in the meantime is not brought back") {
            onDevice {
                finished("f1", bytesOnDisk = 33, totalBytes = 138)
                db.downloadDao().markDeletedForBook(BOOK)

                db.downloadDao().releaseCutShort("f1") shouldBe 0
                row("f1").state shouldBe DownloadState.DELETED
            }
        }

        test("paths are resolved to where the app's files are now before they are checked") {
            onDevice {
                finished("f1", bytesOnDisk = 100, totalBytes = 100, storedPath = "moved/f1")
                val relocated =
                    FinishedDownloadStore(db.downloadDao(), repository, fileManager, resolvePath = { pathOf("f1") })

                relocated.localPaths(["f1"]) shouldBe mapOf("f1" to pathOf("f1"))
                relocated.releaseCutShort() shouldBe 0
            }
        }
    })

private const val BOOK = "b1"

private class Device(
    val db: ListenUpDatabase,
    root: File,
) {
    val fileManager =
        DownloadFileManager(
            storagePaths =
                object : StoragePaths {
                    override val filesDir: Path = Path(root.absolutePath)
                },
        )
    val repository =
        DownloadRepositoryImpl(
            downloadDao = db.downloadDao(),
            audioFileDao = db.audioFileDao(),
            bookRepository = mock(),
            enqueuer = mock(),
        )
    val store = FinishedDownloadStore(db.downloadDao(), repository, fileManager)
    private var files = 0

    fun pathOf(id: String): String = fileManager.getAudioFilePath(BOOK, id, "$id.m4b", isTemp = false).toString()

    suspend fun row(id: String): DownloadEntity = db.downloadDao().getByAudioFileId(id).shouldNotBeNull()

    /** A download recorded finished, with [bytesOnDisk] of it on disk (null for no file). */
    suspend fun finished(
        id: String,
        bytesOnDisk: Int?,
        totalBytes: Long,
        librarySize: Long? = totalBytes,
        storedPath: String = pathOf(id),
    ) {
        val index = files++
        bytesOnDisk?.let { File(pathOf(id)).writeBytes(ByteArray(it)) }
        librarySize?.let { db.audioFileDao().upsertAll([libraryFile(id, index, it)]) }
        db.downloadDao().insert(
            DownloadEntity(
                audioFileId = id,
                bookId = BOOK,
                filename = "$id.m4b",
                fileIndex = index,
                state = DownloadState.COMPLETED,
                localPath = storedPath,
                totalBytes = totalBytes,
                downloadedBytes = totalBytes,
                queuedAt = 0L,
                startedAt = 0L,
                completedAt = 1L,
                errorMessage = null,
                retryCount = 2,
            ),
        )
    }
}

private fun onDevice(block: suspend Device.() -> Unit) =
    runTest {
        val db = createInMemoryTestDatabase()
        val root = Files.createTempDirectory("finished-downloads").toFile()
        try {
            db.bookDao().upsert(book())
            Device(db, root).block()
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }

/** Waiting to resume by itself from the first byte, with a fresh retry budget. */
private fun DownloadEntity.shouldStartOver() {
    state shouldBe DownloadState.PAUSED
    pauseReason shouldBe DownloadPauseReason.INTERRUPTED
    downloadedBytes shouldBe 0L
    retryCount shouldBe 0
    localPath.shouldBeNull()
    completedAt.shouldBeNull()
}

private fun signingRepository(vararg ids: String) =
    FakePlaybackPrepareRepository(
        AppResult.Success(
            PreparedPlayback(
                bookId = BOOK,
                audioFiles =
                    ids.mapIndexed { index, id ->
                        PreparedAudioFile(
                            fileId = id,
                            index = index,
                            url = "/audio/$id",
                            format = "m4b",
                            durationMs = 1_000L,
                            sizeBytes = 138L,
                        )
                    },
                resumePosition = null,
            ),
        ),
    )

private fun playable(
    id: String,
    size: Long,
) = AudioFile(
    id = id,
    index = 0,
    filename = "$id.m4b",
    format = "m4b",
    codec = "aac",
    duration = 1_000L,
    size = size,
)

private fun libraryFile(
    id: String,
    index: Int,
    size: Long,
) = AudioFileEntity(
    bookId = BookId(BOOK),
    index = index,
    id = id,
    filename = "$id.m4b",
    format = "m4b",
    codec = "aac",
    duration = 1_000L,
    size = size,
)

private fun book() =
    BookEntity(
        id = BookId(BOOK),
        libraryId = LibraryId("test-library"),
        folderId = FolderId("test-folder"),
        title = "Project Hail Mary",
        sortTitle = "Project Hail Mary",
        subtitle = null,
        coverHash = null,
        totalDuration = 0L,
        description = null,
        publishYear = null,
        publisher = null,
        language = null,
        isbn = null,
        asin = null,
        abridged = false,
        createdAt = Timestamp(1L),
        updatedAt = Timestamp(1L),
    )
