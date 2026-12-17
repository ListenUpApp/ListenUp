package com.calypsan.listenup.client.data.local.db.migration

import androidx.sqlite.execSQL
import com.calypsan.listenup.client.data.local.db.MIGRATION_34_35
import com.calypsan.listenup.client.test.db.createMigrationTestHelper
import com.calypsan.listenup.client.test.db.withStatement
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * Validates v34 → v35: every existing preferences row keeps its values and reads its stats time zone as null, which is
 * Automatic (the device's zone).
 */
class StatsTimeZoneMigrationTest :
    FunSpec({
        test("MIGRATION_34_35 adds a null stats time zone, keeps existing preferences, and validates against 35.json") {
            val helper = createMigrationTestHelper()
            try {
                val v34 = helper.createDatabase(version = 34)
                v34.execSQL(
                    "INSERT INTO user_preferences (id, defaultPlaybackSpeed, defaultVolumeBoostDb, defaultSkipForwardSec, " +
                        "defaultSkipBackwardSec, defaultSleepTimerMin, bedtimeEnabled) VALUES ('u1', 1.5, 3.0, 45, 15, 20, 1)",
                )
                v34.close()

                val v35 = helper.runMigrationsAndValidate(version = 35, migrations = [MIGRATION_34_35])

                v35.withStatement(
                    "SELECT defaultPlaybackSpeed, defaultSkipForwardSec, bedtimeEnabled, statsTimeZone " +
                        "FROM user_preferences WHERE id = 'u1'",
                ) { s ->
                    s.step() shouldBe true
                    s.getDouble(0) shouldBe 1.5
                    s.getLong(1) shouldBe 45
                    s.getLong(2) shouldBe 1
                    s.isNull(3) shouldBe true
                }
            } finally {
                helper.close()
            }
        }
    })
