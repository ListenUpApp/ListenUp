package com.calypsan.listenup.client.data.local.db.migration

import androidx.sqlite.execSQL
import com.calypsan.listenup.client.data.local.db.MIGRATION_35_36
import com.calypsan.listenup.client.test.db.createMigrationTestHelper
import com.calypsan.listenup.client.test.db.withStatement
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * Validates v35 → v36 (#962): `reading_order_books` is keyed by its entry id (`syncId`), so every row keeps its
 * columns and one book may hold two entries in an order.
 */
class ReadingOrderEntryIdsMigrationTest :
    FunSpec({
        test("MIGRATION_35_36 keeps every entry, keys the table on syncId, and validates against 36.json") {
            val helper = createMigrationTestHelper()
            try {
                val v35 = helper.createDatabase(version = 35)
                v35.execSQL(
                    "INSERT INTO reading_order_books (readingOrderId, bookId, syncId, position, revision, createdAt, " +
                        "deletedAt) VALUES ('ro', 'b1', 'e1', 0, 2, 10, NULL), ('ro', 'b2', 'e2', 1, 3, 11, 14)",
                )
                v35.close()

                val v36 = helper.runMigrationsAndValidate(version = 36, migrations = [MIGRATION_35_36])

                v36.withStatement(
                    "SELECT syncId, readingOrderId, bookId, position, revision, createdAt, deletedAt " +
                        "FROM reading_order_books ORDER BY syncId",
                ) { s ->
                    s.step() shouldBe true
                    [s.getText(0), s.getText(1), s.getText(2)] shouldBe ["e1", "ro", "b1"]
                    [s.getLong(3), s.getLong(4), s.getLong(5)] shouldBe [0L, 2L, 10L]
                    s.isNull(6) shouldBe true
                    s.step() shouldBe true
                    [s.getText(0), s.getText(1), s.getText(2)] shouldBe ["e2", "ro", "b2"]
                    [s.getLong(3), s.getLong(4), s.getLong(5), s.getLong(6)] shouldBe [1L, 3L, 11L, 14L]
                    s.step() shouldBe false
                }
                v36.execSQL(
                    "INSERT INTO reading_order_books (readingOrderId, bookId, syncId, position, revision, createdAt) " +
                        "VALUES ('ro', 'b1', 'e3', 2, 0, 20)",
                )
                v36.withStatement("SELECT COUNT(*) FROM reading_order_books WHERE readingOrderId = 'ro' AND bookId = 'b1'") { s ->
                    s.step() shouldBe true
                    s.getLong(0) shouldBe 2
                }
            } finally {
                helper.close()
            }
        }
    })
