package com.calypsan.listenup.server.db

import com.calypsan.listenup.server.testing.fileBackedTestDataSource
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import java.nio.file.Files
import javax.sql.DataSource

private fun DataSource.rows(sql: String): List<List<Any?>> =
    connection.use { c ->
        c.createStatement().use { s ->
            s.executeQuery(sql).use { rs ->
                buildList {
                    while (rs.next()) add((1..rs.metaData.columnCount).map { rs.getObject(it) })
                }
            }
        }
    }

/**
 * V106 re-keys `reading_order_books` on its entry id: every row, live or removed, keeps every column, and the
 * same book may now hold two entries in one order.
 */
class V106MigrationTest :
    FunSpec({
        test("V106 keeps every entry, keys the table on id, and lets one book hold two entries in an order") {
            val path =
                Files
                    .createTempFile("listenup-v106-", ".db")
                    .toFile()
                    .apply { deleteOnExit() }
                    .absolutePath
            val ds = fileBackedTestDataSource("jdbc:sqlite:$path")
            MigrationRunner(path).migrate(upTo = 105)
            // The order's series and maker are beside the point here, so seed on one connection with FK checks off.
            ds.connection.use { c ->
                c.createStatement().use { st ->
                    st.execute("PRAGMA foreign_keys = OFF")
                    st.execute(
                        "INSERT INTO reading_orders (id, series_id, name, normalized_name, created_by, created_at, " +
                            "updated_at, revision) VALUES ('ro', 's', 'URO', 'uro', 'u', 1, 1, 1)",
                    )
                    st.execute(
                        "INSERT INTO reading_order_books (id, reading_order_id, book_id, position, created_at, " +
                            "updated_at, revision, deleted_at, client_op_id) VALUES " +
                            "('e1', 'ro', 'b1', 0, 10, 11, 2, NULL, 'op1'), " +
                            "('e2', 'ro', 'b2', 1, 12, 13, 3, 14, NULL)",
                    )
                }
            }

            MigrationRunner(path).migrate()

            ds.rows(
                "SELECT id, reading_order_id, book_id, position, created_at, updated_at, revision, deleted_at, " +
                    "client_op_id FROM reading_order_books ORDER BY id",
            ) shouldBe
                [
                    ["e1", "ro", "b1", 0, 10, 11, 2, null, "op1"],
                    ["e2", "ro", "b2", 1, 12, 13, 3, 14, null],
                ]
            ds.rows("SELECT name FROM pragma_table_info('reading_order_books') WHERE pk > 0") shouldBe [["id"]]
            val indexes = ds.rows("SELECT name FROM pragma_index_list('reading_order_books') WHERE origin = 'c'").map { it.single() }
            indexes shouldContainExactlyInAnyOrder
                ["idx_reading_order_books_book", "idx_reading_order_books_revision", "idx_reading_order_books_order"]
            indexes shouldNotContain "idx_reading_order_books_id"
            // Not partial: ON DELETE CASCADE from reading_orders finds an order's rows, removed ones included, by it.
            ds.rows("SELECT sql FROM sqlite_master WHERE name = 'idx_reading_order_books_order'") shouldBe
                [["CREATE INDEX idx_reading_order_books_order ON reading_order_books(reading_order_id)"]]
            // Created under its real name, not renamed onto it, so sqlite_master never quotes it (see V62).
            ds
                .rows("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'reading_order_books'")
                .single()
                .single()
                .toString() shouldNotContain "\"reading_order_books\""

            ds.connection.use { c ->
                c.createStatement().use { st ->
                    st.execute(
                        "INSERT INTO reading_order_books (id, reading_order_id, book_id, position, created_at, " +
                            "updated_at, revision) VALUES ('e3', 'ro', 'b1', 2, 20, 20, 4)",
                    )
                }
            }
            ds.rows("SELECT id FROM reading_order_books WHERE book_id = 'b1' ORDER BY id") shouldBe [["e1"], ["e3"]]
            ds.rows("PRAGMA foreign_key_list('reading_order_books')").map { it[2] } shouldBe ["reading_orders"]
        }
    })
