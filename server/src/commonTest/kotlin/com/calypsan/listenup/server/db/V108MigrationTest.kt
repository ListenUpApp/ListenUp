package com.calypsan.listenup.server.db

import com.calypsan.listenup.server.io.deleteRecursively
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlin.random.Random
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory

private fun SqlAdminConnection.texts(
    sql: String,
    vararg columns: String,
): List<List<String?>> = query(sql) { row -> columns.map { row.getString(it) } }

/**
 * V108 adds the parts of books in reading orders, and what people mark on them, beside tables that hold data already.
 * On the JVM and native, because each runs migrations with its own driver.
 */
class V108MigrationTest :
    FunSpec({
        test("V108 keeps every entry and position, and starts with no parts") {
            val home = Path(SystemTemporaryDirectory, "v108-${Random.nextLong().toString(16)}")
            SystemFileSystem.createDirectories(home)
            try {
                val dbPath = Path(home, "listenup.db").toString()
                val _ = MigrationRunner(dbPath).migrate(upTo = 107)
                openAdminConnection(dbPath, readOnly = false).use { db ->
                    // Whose series, book and user these are is beside the point here.
                    db.execute("PRAGMA foreign_keys = OFF")
                    db.execute(
                        "INSERT INTO reading_orders (id, series_id, name, normalized_name, created_by, created_at, " +
                            "updated_at, revision) VALUES ('ro', 's', 'URO', 'uro', 'u', 1, 1, 1)",
                    )
                    db.execute(
                        "INSERT INTO reading_order_books (id, reading_order_id, book_id, position, created_at, " +
                            "updated_at, revision) VALUES ('e1', 'ro', 'b1', 0, 10, 11, 2)",
                    )
                    db.execute(
                        "INSERT INTO playback_positions (id, user_id, book_id, position_ms, last_played_at, created_at, " +
                            "updated_at, finished_card_dismissed_at) VALUES ('p', 'u', 'b1', 7, 8, 1, 1, 9)",
                    )
                }

                MigrationRunner(dbPath).migrate() shouldBe MigrationRunner(dbPath).currentSchemaVersion()

                openAdminConnection(dbPath, readOnly = false).use { db ->
                    db.execute("PRAGMA foreign_keys = ON")
                    db.texts("SELECT id, book_id, position FROM reading_order_books", "id", "book_id", "position") shouldBe
                        [["e1", "b1", "0"]]
                    db.texts(
                        "SELECT position_ms, finished_card_dismissed_at, typeof(reading_order_entry_id) AS e, " +
                            "typeof(listening_counts_from) AS c, typeof(parts_question_at) AS q, " +
                            "typeof(finish_recorded_at) AS f, typeof(finish_sent_at) AS s FROM playback_positions",
                        "position_ms",
                        "finished_card_dismissed_at",
                        "e",
                        "c",
                        "q",
                        "f",
                        "s",
                    ) shouldBe [["7", "9", "null", "null", "null", "null", "null"]]
                    db.query("SELECT COUNT(*) AS n FROM reading_order_parts") { it.getInt("n") } shouldBe [0]
                    db
                        .texts(
                            "SELECT name FROM sqlite_master WHERE type = 'index' AND name LIKE 'idx_reading_order_part%'",
                            "name",
                        ).map { it.single() } shouldContainExactlyInAnyOrder
                        [
                            "idx_reading_order_parts_book",
                            "idx_reading_order_parts_revision",
                            "idx_reading_order_parts_order",
                            "idx_reading_order_part_marks_user_entry",
                            "idx_reading_order_part_marks_entry",
                            "idx_reading_order_part_marks_revision",
                        ]

                    db.execute(
                        "INSERT INTO reading_order_parts (id, reading_order_id, book_id, position, name, first_number, " +
                            "first_title, first_start_ms, last_number, last_title, last_start_ms, end_ms, created_at, " +
                            "updated_at, revision) VALUES ('p1', 'ro', 'b1', 1, 'Part', 1, 'A', 0, 2, 'B', 5, 9, 1, 1, 3)",
                    )
                    db.query("SELECT chapters_lost FROM reading_order_parts") { it.getInt("chapters_lost") } shouldBe [0]
                    // A part goes with its order, as a whole book does.
                    db.execute("DELETE FROM reading_orders WHERE id = 'ro'")
                    db.query("SELECT COUNT(*) AS n FROM reading_order_parts") { it.getInt("n") } shouldBe [0]
                }
            } finally {
                deleteRecursively(home)
            }
        }
    })
