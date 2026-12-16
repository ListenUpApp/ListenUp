package com.calypsan.listenup.server.db

import com.calypsan.listenup.server.testing.fileBackedTestDataSource
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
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

/** V107 adds `unreadable_at` to `hardcover_api_token`; a token saved before it reads as readable. */
class V107MigrationTest :
    FunSpec({
        test("V107 leaves an existing API token readable and keeps its other columns") {
            val path =
                Files
                    .createTempFile("listenup-v107-", ".db")
                    .toFile()
                    .apply { deleteOnExit() }
                    .absolutePath
            val ds = fileBackedTestDataSource("jdbc:sqlite:$path")
            MigrationRunner(path).migrate(upTo = 106)
            ds.connection.use { c ->
                c.createStatement().use { st ->
                    st.execute(
                        "INSERT INTO hardcover_api_token (id, token_enc, hc_username, set_at) " +
                            "VALUES (1, 'sealed', 'simon', 7)",
                    )
                }
            }

            MigrationRunner(path).migrate()

            ds.rows("SELECT unreadable_at FROM hardcover_api_token") shouldBe listOf(listOf<Any?>(null))
            ds.rows("SELECT token_enc, hc_username, set_at, rejected_at FROM hardcover_api_token") shouldBe
                listOf(listOf<Any?>("sealed", "simon", 7, null))
        }
    })
