package com.calypsan.listenup.client.data.repository

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.local.db.AudioFileEntity
import com.calypsan.listenup.client.data.local.db.BookEntity
import com.calypsan.listenup.client.data.local.db.DownloadEntity
import com.calypsan.listenup.client.data.local.db.DownloadState
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.RoomTransactionRunner
import com.calypsan.listenup.client.domain.repository.BookRepository
import com.calypsan.listenup.client.download.DownloadEnqueuer
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.FolderId
import com.calypsan.listenup.core.LibraryId
import com.calypsan.listenup.core.Timestamp
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest

/**
 * A rescan on the server can hand a book's audio files new ids while the files themselves are unchanged. The device's
 * finished downloads are keyed by the old ids, so without healing the book streams forever while the app reports it
 * downloaded. These specs pin how a finished download is moved onto the file's current id, and when it is not.
 */
class DownloadRepositoryRelinkTest :
    FunSpec({
        suspend fun withRepository(block: suspend (ListenUpDatabase, DownloadRepositoryImpl) -> Unit) {
            val db = createInMemoryTestDatabase()
            try {
                block(
                    db,
                    DownloadRepositoryImpl(
                        downloadDao = db.downloadDao(),
                        audioFileDao = db.audioFileDao(),
                        bookRepository = RelinkNoBooks,
                        enqueuer = RelinkNoEnqueuer,
                        transactionRunner = RoomTransactionRunner(db),
                    ),
                )
            } finally {
                db.close()
            }
        }

        test("a finished download whose file got a new id is moved onto that id when name and size match") {
            runTest {
                withRepository { db, repository ->
                    db.seedBook("b1", audioFile("b1", index = 0, id = "new-1", filename = "ch1.m4b", size = 100L))
                    db.downloadDao().insert(completed("old-1", "b1", filename = "ch1.m4b", bytes = 100L))

                    repository.relinkOrphanedDownloads(BookId("b1")) shouldBe AppResult.Success(1)

                    repository.getLocalPaths(listOf("new-1")) shouldBe mapOf("new-1" to "/books/b1/old-1")
                    db.downloadDao().getByAudioFileId("old-1").shouldBeNull()
                }
            }
        }

        test("resolving local paths for playback heals the download without being asked") {
            runTest {
                withRepository { db, repository ->
                    db.seedBook("b1", audioFile("b1", index = 0, id = "new-1", filename = "ch1.m4b", size = 100L))
                    db.downloadDao().insert(completed("old-1", "b1", filename = "ch1.m4b", bytes = 100L))

                    repository.getLocalPaths(listOf("new-1")) shouldBe mapOf("new-1" to "/books/b1/old-1")
                }
            }
        }

        test("a file whose size changed is not relinked, so the re-download path applies") {
            runTest {
                withRepository { db, repository ->
                    db.seedBook("b1", audioFile("b1", index = 0, id = "new-1", filename = "ch1.m4b", size = 120L))
                    db.downloadDao().insert(completed("old-1", "b1", filename = "ch1.m4b", bytes = 100L))

                    repository.relinkOrphanedDownloads(BookId("b1")) shouldBe AppResult.Success(0)

                    repository.getLocalPaths(listOf("new-1")) shouldBe emptyMap()
                    db.downloadDao().getByAudioFileId("old-1")?.state shouldBe DownloadState.COMPLETED
                }
            }
        }

        test("a current id that already has its own download row is never relinked onto") {
            runTest {
                withRepository { db, repository ->
                    db.seedBook("b1", audioFile("b1", index = 0, id = "new-1", filename = "ch1.m4b", size = 100L))
                    db.downloadDao().insert(completed("old-1", "b1", filename = "ch1.m4b", bytes = 100L))
                    db.downloadDao().insert(
                        completed("new-1", "b1", filename = "ch1.m4b", bytes = 100L)
                            .copy(state = DownloadState.QUEUED, localPath = null),
                    )

                    repository.relinkOrphanedDownloads(BookId("b1")) shouldBe AppResult.Success(0)

                    db.downloadDao().getByAudioFileId("old-1")?.state shouldBe DownloadState.COMPLETED
                    db.downloadDao().getByAudioFileId("new-1")?.state shouldBe DownloadState.QUEUED
                }
            }
        }

        test("another book's downloads are left alone, even when their name and size match") {
            runTest {
                withRepository { db, repository ->
                    db.seedBook("b1", audioFile("b1", index = 0, id = "new-1", filename = "ch1.m4b", size = 100L))
                    db.seedBook("b2", audioFile("b2", index = 0, id = "b2-new", filename = "ch1.m4b", size = 100L))
                    db.downloadDao().insert(completed("b2-old", "b2", filename = "ch1.m4b", bytes = 100L))

                    repository.relinkOrphanedDownloads(BookId("b1")) shouldBe AppResult.Success(0)

                    db.downloadDao().getByAudioFileId("b2-old")?.bookId shouldBe "b2"
                    db.downloadDao().getForBook("b1") shouldBe emptyList()
                }
            }
        }

        test("in a multi-file book only the files whose ids changed are relinked, each to its own file") {
            runTest {
                withRepository { db, repository ->
                    db.seedBook(
                        "b1",
                        audioFile("b1", index = 0, id = "new-1", filename = "ch1.m4b", size = 100L),
                        audioFile("b1", index = 1, id = "kept-2", filename = "ch2.m4b", size = 200L),
                        audioFile("b1", index = 2, id = "new-3", filename = "ch3.m4b", size = 300L),
                    )
                    db.downloadDao().insertAll(
                        listOf(
                            completed("old-1", "b1", filename = "ch1.m4b", bytes = 100L, index = 0),
                            completed("kept-2", "b1", filename = "ch2.m4b", bytes = 200L, index = 1),
                            completed("old-3", "b1", filename = "ch3.m4b", bytes = 300L, index = 2),
                        ),
                    )

                    repository.relinkOrphanedDownloads(BookId("b1")) shouldBe AppResult.Success(2)

                    repository.getLocalPaths(listOf("new-1", "kept-2", "new-3")) shouldBe
                        mapOf(
                            "new-1" to "/books/b1/old-1",
                            "kept-2" to "/books/b1/kept-2",
                            "new-3" to "/books/b1/old-3",
                        )
                    db.downloadDao().getForBook("b1").map { it.audioFileId to it.fileIndex } shouldBe
                        listOf("new-1" to 0, "kept-2" to 1, "new-3" to 2)
                }
            }
        }

        test("a book is already downloaded only when every current file has a finished download") {
            val orphan = completed("old-1", "b1", filename = "ch1.m4b", bytes = 100L)
            val current = completed("new-1", "b1", filename = "ch1.m4b", bytes = 100L)

            isBookAlreadyDownloaded(listOf(orphan), currentAudioFileIds = listOf("new-1")) shouldBe false
            isBookAlreadyDownloaded(listOf(orphan, current), currentAudioFileIds = listOf("new-1")) shouldBe true
            isBookAlreadyDownloaded(emptyList(), currentAudioFileIds = listOf("new-1")) shouldBe false
        }
    })

private val RelinkNoBooks: BookRepository = mock()

private object RelinkNoEnqueuer : DownloadEnqueuer {
    override suspend fun enqueue(entity: DownloadEntity): AppResult<Unit> = AppResult.Success(Unit)
}

private suspend fun ListenUpDatabase.seedBook(
    id: String,
    vararg files: AudioFileEntity,
) {
    bookDao().upsert(
        BookEntity(
            id = BookId(id),
            libraryId = LibraryId("test-library"),
            folderId = FolderId("test-folder"),
            title = "Test $id",
            sortTitle = "Test $id",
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
        ),
    )
    audioFileDao().upsertAll(files.toList())
}

private fun audioFile(
    bookId: String,
    index: Int,
    id: String,
    filename: String,
    size: Long,
): AudioFileEntity =
    AudioFileEntity(
        bookId = BookId(bookId),
        index = index,
        id = id,
        filename = filename,
        format = "m4b",
        codec = "aac",
        duration = 1_000L,
        size = size,
    )

private fun completed(
    id: String,
    bookId: String,
    filename: String,
    bytes: Long,
    index: Int = 0,
): DownloadEntity =
    DownloadEntity(
        audioFileId = id,
        bookId = bookId,
        filename = filename,
        fileIndex = index,
        state = DownloadState.COMPLETED,
        localPath = "/books/$bookId/$id",
        totalBytes = bytes,
        downloadedBytes = bytes,
        queuedAt = 0L,
        startedAt = 0L,
        completedAt = 1L,
        errorMessage = null,
    )
