package com.calypsan.listenup.server.db

import com.calypsan.listenup.server.io.deleteRecursively
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlin.random.Random
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory

/** On the JVM and native, because each runs migrations with its own driver. */
class V110MigrationTest :
    FunSpec({
        test("V110 marks no stored book as narrated by AI") {
            val home = Path(SystemTemporaryDirectory, "v110-${Random.nextLong().toString(16)}")
            SystemFileSystem.createDirectories(home)
            try {
                val dbPath = Path(home, "listenup.db").toString()
                val _ = MigrationRunner(dbPath).migrate(upTo = 109)
                openAdminConnection(dbPath, readOnly = false).use { db ->
                    // Which library and folder hold the book is beside the point here.
                    db.execute("PRAGMA foreign_keys = OFF")
                    db.execute(
                        "INSERT INTO books (id, library_id, folder_id, title, total_duration, root_rel_path, " +
                            "scanned_at, revision, created_at, updated_at) " +
                            "VALUES ('b1', 'l', 'f', 'Dracula', 1, 'Bram Stoker/Dracula', 1, 1, 1, 1)",
                    )
                }

                MigrationRunner(dbPath).migrate() shouldBe MigrationRunner(dbPath).currentSchemaVersion()

                openAdminConnection(dbPath, readOnly = true).use { db ->
                    db.query("SELECT title, narrated_by_ai FROM books") {
                        it.getString("title") to it.getInt("narrated_by_ai")
                    } shouldBe ["Dracula" to 0]
                }
            } finally {
                deleteRecursively(home)
            }
        }
    })
