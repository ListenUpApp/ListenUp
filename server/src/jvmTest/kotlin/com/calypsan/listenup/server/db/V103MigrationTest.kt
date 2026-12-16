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

/** V103 adds the bedtime columns to `user_settings`; rows that predate it read as bedtime off at the stock window. */
class V103MigrationTest :
    FunSpec({
        test("V103 gives an existing settings row bedtime off at 22:00 to 07:00 for 30 minutes, and keeps its other columns") {
            val path =
                Files
                    .createTempFile("listenup-v103-", ".db")
                    .toFile()
                    .apply { deleteOnExit() }
                    .absolutePath
            val ds = fileBackedTestDataSource("jdbc:sqlite:$path")
            MigrationRunner(path).migrate(upTo = 102)
            // The settings row's user is beside the point here, so insert it on one connection with FK checks off.
            ds.connection.use { c ->
                c.createStatement().use { st ->
                    st.execute("PRAGMA foreign_keys = OFF")
                    st.execute(
                        "INSERT INTO user_settings (user_id, default_playback_speed, default_skip_forward_sec, " +
                            "default_skip_backward_sec, default_sleep_timer_min, shake_to_reset_sleep_timer, " +
                            "updated_at) VALUES ('u1', 1.5, 45, 15, 20, 1, 'then')",
                    )
                }
            }

            MigrationRunner(path).migrate()

            ds.rows(
                "SELECT bedtime_enabled, bedtime_start_min, bedtime_end_min, bedtime_sleep_min FROM user_settings",
            ) shouldBe [[0, 1320, 420, 30]]
            ds.rows(
                "SELECT default_playback_speed, default_skip_forward_sec, default_skip_backward_sec, " +
                    "default_sleep_timer_min, shake_to_reset_sleep_timer, updated_at FROM user_settings",
            ) shouldBe [[1.5, 45, 15, 20, 1, "then"]]
        }
    })
