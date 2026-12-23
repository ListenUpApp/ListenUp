package com.calypsan.listenup.client.data.local.db

import com.calypsan.listenup.client.domain.model.DownloadPauseReason
import com.calypsan.listenup.client.download.DownloadStopReason
import com.calypsan.listenup.client.download.DownloadTransport
import com.calypsan.listenup.client.test.db.createInMemoryTestDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * Regression tests for [DownloadDao] queries. Running against a real in-memory
 * [ListenUpDatabase] ensures Room's generated SQL and the type-converter round-trip
 * are both exercised.
 */
class DownloadDaoTest :
    FunSpec({
        fun entity(
            audioFileId: String,
            bookId: String = "book-1",
            state: DownloadState = DownloadState.QUEUED,
            startedAt: Long? = null,
        ) = DownloadEntity(
            audioFileId = audioFileId,
            bookId = bookId,
            filename = "$audioFileId.mp3",
            fileIndex = 0,
            state = state,
            localPath = null,
            totalBytes = 1000L,
            downloadedBytes = 0L,
            queuedAt = 0L,
            startedAt = startedAt,
            completedAt = null,
            errorMessage = null,
            retryCount = 0,
        )

        test("getIncomplete returns rows not COMPLETED and not DELETED") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll(
                        [
                            entity("file-1", state = DownloadState.QUEUED),
                            entity("file-2", state = DownloadState.DOWNLOADING),
                            entity("file-3", state = DownloadState.COMPLETED),
                            entity("file-4", state = DownloadState.DELETED),
                            entity("file-5", state = DownloadState.PAUSED),
                        ],
                    )
                    val incomplete = dao.getIncomplete()
                    // Expect: file-1, file-2, file-5 (QUEUED, DOWNLOADING, PAUSED)
                    // Reject: file-3 (COMPLETED), file-4 (DELETED)
                    incomplete.size shouldBe 3
                    incomplete.map { it.audioFileId }.toSet() shouldBe setOf("file-1", "file-2", "file-5")
                }
            } finally {
                db.close()
            }
        }

        test("markPausedIfNotTerminal is a no-op on terminal rows but pauses an active row (B7)") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll(
                        [
                            entity("file-cancelled", state = DownloadState.CANCELLED),
                            entity("file-deleted", state = DownloadState.DELETED),
                            entity("file-completed", state = DownloadState.COMPLETED),
                            entity("file-active", state = DownloadState.DOWNLOADING),
                        ],
                    )

                    // A late worker-cleanup pause must NOT clobber a terminal state.
                    dao.markPausedIfNotTerminal("file-cancelled", DownloadPauseReason.INTERRUPTED)
                    dao.markPausedIfNotTerminal("file-deleted", DownloadPauseReason.INTERRUPTED)
                    dao.markPausedIfNotTerminal("file-completed", DownloadPauseReason.INTERRUPTED)
                    // ...but a genuinely in-flight row still pauses (e.g. auth-failure pause).
                    dao.markPausedIfNotTerminal("file-active", DownloadPauseReason.INTERRUPTED)

                    val byId = dao.observeAll().first().associateBy { it.audioFileId }
                    byId.getValue("file-cancelled").state shouldBe DownloadState.CANCELLED
                    byId.getValue("file-deleted").state shouldBe DownloadState.DELETED
                    byId.getValue("file-completed").state shouldBe DownloadState.COMPLETED
                    byId.getValue("file-active").state shouldBe DownloadState.PAUSED
                }
            } finally {
                db.close()
            }
        }

        test("getIncomplete excludes FAILED rows past the retry budget but keeps retriable ones (B10b)") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll(
                        [
                            entity("failed-exhausted", state = DownloadState.FAILED).copy(retryCount = 3),
                            entity("failed-retriable", state = DownloadState.FAILED).copy(retryCount = 1),
                            entity("queued", state = DownloadState.QUEUED),
                            entity("downloading", state = DownloadState.DOWNLOADING),
                        ],
                    )

                    val incomplete = dao.getIncomplete()
                    // The exhausted FAILED row no longer churns on every startup; the retriable one still resumes.
                    incomplete.map { it.audioFileId }.toSet() shouldBe
                        setOf("failed-retriable", "queued", "downloading")
                }
            } finally {
                db.close()
            }
        }

        test("getLocalPath returns localPath for COMPLETED rows only") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll(
                        [
                            entity("file-1", state = DownloadState.COMPLETED).copy(localPath = "/path/to/file-1"),
                            entity("file-2", state = DownloadState.DOWNLOADING).copy(localPath = "/path/to/file-2"),
                        ],
                    )
                    dao.getLocalPath("file-1") shouldBe "/path/to/file-1"
                    // For non-COMPLETED rows, query should return null even if localPath is set.
                    dao.getLocalPath("file-2") shouldBe null
                }
            } finally {
                db.close()
            }
        }

        test("markDeletedForBook transitions all rows for a book to DELETED") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll(
                        [
                            entity("file-1", bookId = "book-1", state = DownloadState.COMPLETED)
                                .copy(localPath = "/path"),
                            entity("file-2", bookId = "book-1", state = DownloadState.DOWNLOADING),
                            entity("file-3", bookId = "book-2", state = DownloadState.QUEUED), // different book
                        ],
                    )
                    dao.markDeletedForBook("book-1")
                    val all = dao.observeAll().first()
                    val byId = all.associateBy { it.audioFileId }
                    byId.getValue("file-1").state shouldBe DownloadState.DELETED
                    byId.getValue("file-2").state shouldBe DownloadState.DELETED
                    byId.getValue("file-1").localPath shouldBe null // should be cleared
                    byId.getValue("file-3").state shouldBe DownloadState.QUEUED // book-2 unaffected
                }
            } finally {
                db.close()
            }
        }

        test("deleteDeletedRecordsForBook removes only DELETED rows, preserving COMPLETED downloads") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll(
                        [
                            entity("file-1", bookId = "book-1", state = DownloadState.COMPLETED)
                                .copy(localPath = "/path/to/file-1"),
                            entity("file-2", bookId = "book-1", state = DownloadState.DELETED),
                            entity("file-3", bookId = "book-1", state = DownloadState.QUEUED),
                            entity("file-4", bookId = "book-2", state = DownloadState.DELETED), // other book
                        ],
                    )

                    dao.deleteDeletedRecordsForBook("book-1")

                    val remaining = dao.observeAll().first().associateBy { it.audioFileId }
                    // Only book-1's DELETED tombstone is gone.
                    remaining.keys shouldBe setOf("file-1", "file-3", "file-4")
                    // The COMPLETED download and its local file path survive (offline copy stays playable).
                    remaining.getValue("file-1").state shouldBe DownloadState.COMPLETED
                    remaining.getValue("file-1").localPath shouldBe "/path/to/file-1"
                    dao.getLocalPath("file-1") shouldBe "/path/to/file-1"
                    // Other book's tombstone is untouched.
                    remaining.getValue("file-4").state shouldBe DownloadState.DELETED
                }
            } finally {
                db.close()
            }
        }

        test("hasDeletedRecords returns true if any DELETED row exists for a book") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll(
                        [
                            entity("file-1", bookId = "book-1", state = DownloadState.DELETED),
                            entity("file-2", bookId = "book-2", state = DownloadState.COMPLETED),
                        ],
                    )
                    dao.hasDeletedRecords("book-1") shouldBe true
                    dao.hasDeletedRecords("book-2") shouldBe false
                    dao.hasDeletedRecords("book-3") shouldBe false // non-existent book
                }
            } finally {
                db.close()
            }
        }

        test("claimForTransfer claims a startable row once") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll([entity("file-1", state = DownloadState.QUEUED)])

                    dao.claimForTransfer("file-1", startedAt = 42L) shouldBe 1
                    val claimed = dao.getByAudioFileId("file-1")!!
                    claimed.state shouldBe DownloadState.DOWNLOADING
                    claimed.startedAt shouldBe 42L

                    dao.claimForTransfer("file-1", startedAt = 43L) shouldBe 0
                }
            } finally {
                db.close()
            }
        }

        test("claimForTransfer claims FAILED and PAUSED rows") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll(
                        [
                            entity("file-failed", state = DownloadState.FAILED),
                            entity("file-paused", state = DownloadState.PAUSED),
                        ],
                    )

                    dao.claimForTransfer("file-failed", startedAt = 1L) shouldBe 1
                    dao.claimForTransfer("file-paused", startedAt = 1L) shouldBe 1
                }
            } finally {
                db.close()
            }
        }

        test("claimForTransfer refuses COMPLETED, CANCELLED, DELETED and DOWNLOADING rows") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    val refused =
                        [
                            DownloadState.COMPLETED,
                            DownloadState.CANCELLED,
                            DownloadState.DELETED,
                            DownloadState.DOWNLOADING,
                        ]
                    dao.insertAll(refused.map { entity("file-$it", state = it) })

                    refused.forEach { state ->
                        dao.claimForTransfer("file-$state", startedAt = 1L) shouldBe 0
                        dao.getByAudioFileId("file-$state")!!.state shouldBe state
                    }
                    dao.claimForTransfer("no-such-file", startedAt = 1L) shouldBe 0
                }
            } finally {
                db.close()
            }
        }

        test("a finished file's row holds the size of the file, and late progress does not change it") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll([entity("file-1", state = DownloadState.DOWNLOADING)])

                    dao.markCompleted("file-1", "/done/file.mp3", sizeBytes = 900L, completedAt = 99L) shouldBe 1
                    dao.updateProgress("file-1", downloaded = 400L, total = 1000L)

                    val row = dao.getByAudioFileId("file-1")!!
                    row.totalBytes shouldBe 900L
                    row.downloadedBytes shouldBe 900L
                }
            } finally {
                db.close()
            }
        }

        test("markPausedIfNotTerminal records why the row paused, keeping its progress") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll([entity("file-1", state = DownloadState.DOWNLOADING)])
                    dao.updateProgress("file-1", downloaded = 400L, total = 1000L)

                    dao.markPausedIfNotTerminal("file-1", DownloadPauseReason.NETWORK_LOST)

                    val row = dao.getByAudioFileId("file-1")!!
                    row.state shouldBe DownloadState.PAUSED
                    row.pauseReason shouldBe DownloadPauseReason.NETWORK_LOST
                    row.downloadedBytes shouldBe 400L
                    row.retryCount shouldBe 0
                }
            } finally {
                db.close()
            }
        }

        test("markFailedIfNotTerminal fails an active row and bumps retryCount") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll([entity("file-1", state = DownloadState.DOWNLOADING)])

                    dao.markFailedIfNotTerminal("file-1", "boom")

                    val row = dao.getByAudioFileId("file-1")!!
                    row.state shouldBe DownloadState.FAILED
                    row.errorMessage shouldBe "boom"
                    row.retryCount shouldBe 1
                }
            } finally {
                db.close()
            }
        }

        test("markFailedIfNotTerminal leaves CANCELLED, DELETED and COMPLETED rows alone") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    val terminal = [DownloadState.CANCELLED, DownloadState.DELETED, DownloadState.COMPLETED]
                    dao.insertAll(terminal.map { entity("file-$it", state = it) })

                    terminal.forEach { state ->
                        dao.markFailedIfNotTerminal("file-$state", "late error")
                        val row = dao.getByAudioFileId("file-$state")!!
                        row.state shouldBe state
                        row.errorMessage shouldBe null
                        row.retryCount shouldBe 0
                    }
                }
            } finally {
                db.close()
            }
        }

        test("releasing an orphan pauses a transferring file to resume, once, and touches nothing else") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll(
                        [
                            entity("file-live", state = DownloadState.DOWNLOADING).copy(downloadedBytes = 40L),
                            entity("file-queued", state = DownloadState.QUEUED),
                            entity("file-cancelled", state = DownloadState.CANCELLED),
                        ],
                    )

                    dao.getDownloading().map { it.audioFileId } shouldBe ["file-live"]
                    dao.releaseOrphan("file-live") shouldBe 1
                    dao.releaseOrphan("file-live") shouldBe 0
                    dao.releaseOrphan("file-queued") shouldBe 0
                    dao.releaseOrphan("file-cancelled") shouldBe 0

                    val released = dao.getByAudioFileId("file-live")!!
                    released.state shouldBe DownloadState.PAUSED
                    released.pauseReason shouldBe DownloadPauseReason.INTERRUPTED
                    released.downloadedBytes shouldBe 40L
                    dao.getByAudioFileId("file-queued")!!.state shouldBe DownloadState.QUEUED
                    dao.getByAudioFileId("file-cancelled")!!.state shouldBe DownloadState.CANCELLED
                }
            } finally {
                db.close()
            }
        }

        test("markCompleted does not overwrite a row the user cancelled or deleted") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    val terminal = [DownloadState.CANCELLED, DownloadState.DELETED]
                    dao.insertAll(terminal.map { entity("file-$it", state = it) })

                    terminal.forEach { state ->
                        dao.markCompleted("file-$state", "/late/file.mp3", sizeBytes = 1000L, completedAt = 99L) shouldBe 0
                        val row = dao.getByAudioFileId("file-$state")!!
                        row.state shouldBe state
                        row.localPath shouldBe null
                        row.completedAt shouldBe null
                    }
                }
            } finally {
                db.close()
            }
        }

        test("markCompleted completes a DOWNLOADING or QUEUED row") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    val live = [DownloadState.DOWNLOADING, DownloadState.QUEUED]
                    dao.insertAll(live.map { entity("file-$it", state = it) })

                    live.forEach { state ->
                        dao.markCompleted("file-$state", "/done/file.mp3", sizeBytes = 1000L, completedAt = 99L) shouldBe 1
                        val row = dao.getByAudioFileId("file-$state")!!
                        row.state shouldBe DownloadState.COMPLETED
                        row.localPath shouldBe "/done/file.mp3"
                        row.completedAt shouldBe 99L
                    }
                }
            } finally {
                db.close()
            }
        }
        test("a dying run's pause never turns the person's pause into a wait") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll([entity("file-1", state = DownloadState.DOWNLOADING), entity("file-2")])
                    dao.pauseBookForUser("book-1") shouldBe 2
                    dao.markPausedIfNotTerminal("file-1", DownloadPauseReason.INTERRUPTED)

                    dao.getByAudioFileId("file-1")?.pauseReason shouldBe DownloadPauseReason.PAUSED_BY_YOU
                    dao.nextForRun("book-1", MAX_DOWNLOAD_RETRIES) shouldBe null
                    dao.claimForRun("file-2", startedAt = 1L, maxRetries = MAX_DOWNLOAD_RETRIES) shouldBe 0
                }
            } finally {
                db.close()
            }
        }

        test("a run picks queued, system-paused and retryable files in file order, and never an exhausted one") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll(
                        [
                            entity("exhausted", state = DownloadState.FAILED).copy(fileIndex = 0, retryCount = 3),
                            entity("waiting", state = DownloadState.PAUSED).copy(fileIndex = 2),
                            entity("retryable", state = DownloadState.FAILED).copy(fileIndex = 1, retryCount = 1),
                        ],
                    )
                    dao.markPausedIfNotTerminal("waiting", DownloadPauseReason.NETWORK_LOST)

                    dao.nextForRun("book-1", MAX_DOWNLOAD_RETRIES)?.audioFileId shouldBe "retryable"
                    dao.claimForRun("retryable", startedAt = 1L, maxRetries = MAX_DOWNLOAD_RETRIES) shouldBe 1
                    dao.nextForRun("book-1", MAX_DOWNLOAD_RETRIES)?.audioFileId shouldBe "waiting"
                    dao.booksWithRunnableFiles(MAX_DOWNLOAD_RETRIES) shouldBe ["book-1"]
                }
            } finally {
                db.close()
            }
        }

        test("the stop history keeps the newest 200 and counts every stop on the row") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll([entity("file-1")])
                    repeat(205) { index ->
                        dao.recordStop("file-1", DownloadStopReason.QUOTA, code = 10, at = index.toLong(), transport = null)
                        db.downloadStopEventDao().insertStopEvent(
                            DownloadStopEventEntity(
                                at = index.toLong(),
                                bookId = "book-1",
                                audioFileId = "file-1",
                                reason = DownloadStopReason.QUOTA,
                                reasonCode = 10,
                                bytesAtStop = 0,
                                totalBytes = 1000,
                                transport = DownloadTransport.UIDT,
                                foreground = true,
                                sdkInt = 35,
                                standbyBucket = null,
                                powerSave = null,
                                deviceIdle = null,
                                ignoringBatteryOptimizations = null,
                                notificationsEnabled = null,
                                wifiOnly = true,
                                networkMetered = false,
                            ),
                        )
                        db.downloadStopEventDao().pruneStopEvents(MAX_DOWNLOAD_STOP_EVENTS)
                    }

                    val events = db.downloadStopEventDao().recentStopEvents(limit = 1_000)
                    events.size shouldBe 200
                    events.first().at shouldBe 204L
                    events.last().at shouldBe 5L
                    dao.getByAudioFileId("file-1")?.stopCount shouldBe 205
                }
            } finally {
                db.close()
            }
        }

        test("a failure records its code but never undoes a cancel") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll([entity("live"), entity("cancelled", state = DownloadState.CANCELLED)])
                    dao.recordFailure("live", "Download failed.", "TRANSPORT_SERVER_5XX")
                    dao.recordFailure("cancelled", "Download failed.", "TRANSPORT_SERVER_5XX")

                    dao.getByAudioFileId("live")?.lastErrorCode shouldBe "TRANSPORT_SERVER_5XX"
                    dao.getByAudioFileId("live")?.retryCount shouldBe 1
                    dao.getByAudioFileId("cancelled")?.state shouldBe DownloadState.CANCELLED
                }
            } finally {
                db.close()
            }
        }

        test("discarding a book forgets every file but keeps the explicit-delete tombstones") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll(
                        [
                            entity("done", state = DownloadState.COMPLETED).copy(localPath = "/x"),
                            entity("moving", state = DownloadState.DOWNLOADING),
                            entity("tomb", state = DownloadState.DELETED),
                        ],
                    )
                    dao.discardBook("book-1")

                    dao.getByAudioFileId("done")?.state shouldBe DownloadState.CANCELLED
                    dao.getByAudioFileId("done")?.localPath shouldBe null
                    dao.getByAudioFileId("moving")?.state shouldBe DownloadState.CANCELLED
                    dao.getByAudioFileId("tomb")?.state shouldBe DownloadState.DELETED
                }
            } finally {
                db.close()
            }
        }

        // The notification's "1 more queued": a book stopped by the system still waits its turn, so it still counts.
        test("the queue behind a book counts books waiting on the system, not those the person paused or that failed") {
            val db = createInMemoryTestDatabase()
            val dao = db.downloadDao()
            try {
                runTest {
                    dao.insertAll(
                        [
                            entity("current", bookId = "current", state = DownloadState.DOWNLOADING),
                            entity("queued", bookId = "queued"),
                            entity("lost", bookId = "lost", state = DownloadState.DOWNLOADING),
                            entity("stopped", bookId = "stopped", state = DownloadState.DOWNLOADING),
                            entity("yours", bookId = "yours", state = DownloadState.DOWNLOADING),
                            entity("failed", bookId = "failed", state = DownloadState.FAILED),
                            entity("done", bookId = "done", state = DownloadState.COMPLETED),
                        ],
                    )
                    dao.markPausedIfNotTerminal("lost", DownloadPauseReason.NETWORK_LOST)
                    dao.markPausedIfNotTerminal("stopped", DownloadPauseReason.INTERRUPTED)
                    dao.markPausedIfNotTerminal("yours", DownloadPauseReason.PAUSED_BY_YOU)

                    dao.countOtherActiveBooks("current") shouldBe 3
                }
            } finally {
                db.close()
            }
        }
    })
