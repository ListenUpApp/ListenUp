package com.calypsan.listenup.client.data.local.db.migration

import androidx.sqlite.execSQL
import com.calypsan.listenup.client.data.local.db.MIGRATION_38_39
import com.calypsan.listenup.client.test.db.createMigrationTestHelper
import com.calypsan.listenup.client.test.db.withStatement
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * Validates v38 → v39: `chapters` gains `partOpening`. Every chapter starts at AUTOMATIC, and only the `books` cursor is
 * rewound, so what was chosen while this device ran an older app is read again.
 */
class ChapterPartOpeningMigrationTest :
    FunSpec({
        test("MIGRATION_38_39 keeps every chapter, at Automatic, and reads the library again") {
            val helper = createMigrationTestHelper()
            try {
                val v38 = helper.createDatabase(version = 38)
                v38.execSQL(
                    "INSERT INTO books (id, libraryId, folderId, title, totalDuration, abridged, revision, hasScanWarning, " +
                        "createdAt, updatedAt) " +
                        "VALUES ('b1', 'lib', 'f', 'Dracula', 0, 0, 3, 0, 0, 0)",
                )
                v38.execSQL(
                    "INSERT INTO chapters (id, bookId, title, duration, startTime, partTitle) " +
                        "VALUES ('c1', 'b1', 'Whitby', 1, 0, 'Part One')",
                )
                v38.execSQL("INSERT INTO sync_cursor (domainName, revision) VALUES ('books', 700), ('series', 40)")
                v38.close()

                val v39 = helper.runMigrationsAndValidate(version = 39, migrations = [MIGRATION_38_39])

                v39.withStatement("SELECT id, partOpening FROM chapters") { statement ->
                    statement.step() shouldBe true
                    statement.getText(0) shouldBe "c1"
                    statement.getText(1) shouldBe "AUTOMATIC"
                }
                v39.withStatement("SELECT domainName FROM sync_cursor") { statement ->
                    statement.step() shouldBe true
                    statement.getText(0) shouldBe "series"
                    statement.step() shouldBe false
                }
            } finally {
                helper.close()
            }
        }
    })
