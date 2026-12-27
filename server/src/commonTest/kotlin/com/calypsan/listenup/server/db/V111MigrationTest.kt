package com.calypsan.listenup.server.db

import com.calypsan.listenup.server.io.deleteRecursively
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.random.Random
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory

/** On the JVM and native, because each runs migrations with its own driver. */
class V111MigrationTest :
    FunSpec({
        test("V111 leaves every stored chapter automatic") {
            val home = Path(SystemTemporaryDirectory, "v111-${Random.nextLong().toString(16)}")
            SystemFileSystem.createDirectories(home)
            try {
                val dbPath = Path(home, "listenup.db").toString()
                val _ = MigrationRunner(dbPath).migrate(upTo = 110)
                openAdminConnection(dbPath, readOnly = false).use { db ->
                    // Which library and folder hold the book is beside the point here.
                    db.execute("PRAGMA foreign_keys = OFF")
                    db.execute(
                        "INSERT INTO books (id, library_id, folder_id, title, total_duration, root_rel_path, " +
                            "scanned_at, revision, created_at, updated_at) " +
                            "VALUES ('b1', 'l', 'f', 'Dracula', 1, 'Bram Stoker/Dracula', 1, 1, 1, 1)",
                    )
                    db.execute(
                        "INSERT INTO book_chapters (book_id, ordinal, id, title, duration, start_time, part_title) " +
                            "VALUES ('b1', 0, 'c1', 'Whitby', 1, 0, 'Part One')",
                    )
                }

                MigrationRunner(dbPath).migrate() shouldBe MigrationRunner(dbPath).currentSchemaVersion()

                openAdminConnection(dbPath, readOnly = true).use { db ->
                    db.query("SELECT part_title, part_opening FROM book_chapters") {
                        it.getString("part_title") to it.getString("part_opening")
                    } shouldBe ["Part One" to "AUTOMATIC"]
                }
            } finally {
                deleteRecursively(home)
            }
        }
    })
