package com.calypsan.listenup.client.data.local.db.migration

import androidx.sqlite.execSQL
import com.calypsan.listenup.client.data.local.db.MIGRATION_36_37
import com.calypsan.listenup.client.test.db.createMigrationTestHelper
import com.calypsan.listenup.client.test.db.withStatement
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * Validates v36 → v37 (#1728): the tables for parts of books and the marks on them, and what a saved place says about
 * parts. Places, entries, cursors and edits still waiting to be sent stay as they were.
 */
class ReadingOrderPartsMigrationTest :
    FunSpec({
        test("MIGRATION_36_37 adds parts and marks, keeps everything stored, and validates against 37.json") {
            val helper = createMigrationTestHelper()
            try {
                val v36 = helper.createDatabase(version = 36)
                v36.execSQL(
                    "INSERT INTO playback_positions (bookId, positionMs, playbackSpeed, hasCustomSpeed, volumeBoostDb, " +
                        "hasCustomBoost, updatedAt, lastPlayedAt, isFinished, finishedAt, revision, " +
                        "finishedCardDismissedAt) VALUES ('b1', 61000, 1.25, 1, 0, 0, 70, 69, 1, 68, 4, 71)",
                )
                v36.execSQL(
                    "INSERT INTO reading_order_books (readingOrderId, bookId, syncId, position, revision, createdAt) " +
                        "VALUES ('ro', 'b1', 'e1', 0, 2, 10)",
                )
                v36.execSQL("INSERT INTO sync_cursor (domainName, revision) VALUES ('playback_positions', 12)")
                v36.execSQL(
                    "INSERT INTO pending_operation (clientOpId, domainName, entityId, opType, payload, enqueuedAt, " +
                        "failureCount, ownerUserId, mayHaveLanded) " +
                        "VALUES ('op', 'playback_positions', 'b1', 'upsert', '{}', 5, 0, 'u1', 0)",
                )
                v36.close()

                val v37 = helper.runMigrationsAndValidate(version = 37, migrations = [MIGRATION_36_37])

                v37.withStatement(
                    "SELECT positionMs, lastPlayedAt, isFinished, finishedAt, finishedCardDismissedAt, " +
                        "readingOrderEntryId, listeningCountsFrom, partsQuestionAt FROM playback_positions",
                ) { s ->
                    s.step() shouldBe true
                    (0..4).map(s::getLong) shouldBe [61_000L, 69L, 1L, 68L, 71L]
                    (5..7).map(s::isNull) shouldBe [true, true, true]
                    s.step() shouldBe false
                }
                v37.withStatement("SELECT syncId, bookId FROM reading_order_books") { s ->
                    s.step() shouldBe true
                    [s.getText(0), s.getText(1)] shouldBe ["e1", "b1"]
                }
                v37.withStatement("SELECT clientOpId FROM pending_operation") { s ->
                    s.step() shouldBe true
                    s.getText(0) shouldBe "op"
                }
                // Only the positions had a cursor, and it stays: the new lists start from nothing.
                v37.withStatement("SELECT domainName, revision FROM sync_cursor") { s ->
                    s.step() shouldBe true
                    s.getText(0) shouldBe "playback_positions"
                    s.getLong(1) shouldBe 12L
                    s.step() shouldBe false
                }
            } finally {
                helper.close()
            }
        }
    })
