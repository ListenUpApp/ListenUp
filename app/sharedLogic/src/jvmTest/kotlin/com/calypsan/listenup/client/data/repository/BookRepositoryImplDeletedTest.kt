package com.calypsan.listenup.client.data.repository

import app.cash.turbine.test
import com.calypsan.listenup.client.data.local.db.DownloadEntity
import com.calypsan.listenup.client.data.local.db.DownloadState
import com.calypsan.listenup.client.data.local.db.HeldBookFixture
import com.calypsan.listenup.client.data.local.db.ListenUpDatabase
import com.calypsan.listenup.client.data.local.db.awaitItemMatching
import com.calypsan.listenup.client.data.local.db.withHeldBookDb
import com.calypsan.listenup.client.download.DownloadEnqueuer
import com.calypsan.listenup.client.test.db.realBookRepository
import com.calypsan.listenup.core.BookId
import dev.mokkery.mock
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first

/**
 * Deleted and withdrawn books over real Room: the id-addressed list (Up next, the widgets, tag, mood and genre pages,
 * Hardcover settings) leaves them out and takes them back, while the downloads keep listing them.
 */
class BookRepositoryImplDeletedTest :
    FunSpec({
        suspend fun seedHereDeletedAndWithdrawn(db: ListenUpDatabase) {
            ["here", "deleted", "withdrawn"].forEach { HeldBookFixture.seedBook(db, it) }
            db.bookDao().softDelete(BookId("deleted"), deletedAt = 3_000L, revision = 2L)
            db.bookDao().tombstoneByIds(["withdrawn"], now = 3_000L)
        }

        fun download(
            bookId: String,
            state: DownloadState,
        ) = DownloadEntity(
            audioFileId = "file-$bookId",
            bookId = bookId,
            filename = "$bookId.m4b",
            fileIndex = 0,
            state = state,
            localPath = null,
            totalBytes = 1_000L,
            downloadedBytes = if (state == DownloadState.COMPLETED) 1_000L else 100L,
            queuedAt = 0L,
            startedAt = null,
            completedAt = null,
            errorMessage = null,
        )

        fun downloads(db: ListenUpDatabase) =
            DownloadRepositoryImpl(
                downloadDao = db.downloadDao(),
                audioFileDao = db.audioFileDao(),
                bookRepository = realBookRepository(db),
                enqueuer = mock<DownloadEnqueuer>(),
            )

        test("the id-addressed list leaves out a deleted and a withdrawn book, and takes one back") {
            withHeldBookDb { db ->
                seedHereDeletedAndWithdrawn(db)
                realBookRepository(db).observeBookListItems(["here", "deleted", "withdrawn"]).test {
                    awaitItem().map { it.id.value } shouldBe ["here"]

                    HeldBookFixture.seedBook(db, "deleted")

                    awaitItemMatching { it.size == 2 }.map { it.id.value } shouldContainExactlyInAnyOrder
                        ["here", "deleted"]
                    cancelAndIgnoreRemainingEvents()
                }
            }
        }

        test("a deleted book's download is still listed, so it can be removed from the device") {
            withHeldBookDb { db ->
                seedHereDeletedAndWithdrawn(db)
                db.downloadDao().insertAll(
                    ["here", "deleted", "withdrawn"].map { download(it, DownloadState.COMPLETED) },
                )

                downloads(db).observeDownloadedBooks().first().map { it.bookId } shouldContainExactlyInAnyOrder
                    ["here", "deleted", "withdrawn"]
            }
        }

        test("a deleted book's unfinished download is still listed") {
            withHeldBookDb { db ->
                seedHereDeletedAndWithdrawn(db)
                db.downloadDao().insertAll([download("deleted", DownloadState.PAUSED)])

                downloads(db).observeInProgressBooks().first().map { it.bookId } shouldContainExactly ["deleted"]
            }
        }
    })
