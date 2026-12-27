package com.calypsan.listenup.client.data.local.db.migration

import androidx.sqlite.execSQL
import com.calypsan.listenup.client.data.local.db.MIGRATION_37_38
import com.calypsan.listenup.client.test.db.createMigrationTestHelper
import com.calypsan.listenup.client.test.db.withStatement
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * Validates v37 → v38: `books` gains `narratedByAi`. Every book starts unmarked, and only the `books` cursor is
 * rewound, so a book the server marked while this device ran an older app is read again.
 */
class BookNarratedByAiMigrationTest :
    FunSpec({
        test("MIGRATION_37_38 keeps every book, unmarked, and reads the library again") {
            val helper = createMigrationTestHelper()
            try {
                val v37 = helper.createDatabase(version = 37)
                v37.execSQL(
                    "INSERT INTO books (id, libraryId, folderId, title, totalDuration, abridged, revision, hasScanWarning, " +
                        "createdAt, updatedAt) " +
                        "VALUES ('b1', 'lib', 'f', 'Dracula', 0, 0, 3, 0, 0, 0)",
                )
                v37.execSQL("INSERT INTO sync_cursor (domainName, revision) VALUES ('books', 700), ('series', 40)")
                v37.close()

                val v38 = helper.runMigrationsAndValidate(version = 38, migrations = [MIGRATION_37_38])

                v38.withStatement("SELECT id, narratedByAi FROM books") { statement ->
                    statement.step() shouldBe true
                    statement.getText(0) shouldBe "b1"
                    statement.getLong(1) shouldBe 0
                }
                v38.withStatement("SELECT domainName FROM sync_cursor") { statement ->
                    statement.step() shouldBe true
                    statement.getText(0) shouldBe "series"
                    statement.step() shouldBe false
                }
            } finally {
                helper.close()
            }
        }
    })
