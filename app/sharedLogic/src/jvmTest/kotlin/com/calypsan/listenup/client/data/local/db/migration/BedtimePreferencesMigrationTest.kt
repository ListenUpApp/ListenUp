package com.calypsan.listenup.client.data.local.db.migration

import androidx.sqlite.execSQL
import com.calypsan.listenup.client.data.local.db.MIGRATION_33_34
import com.calypsan.listenup.client.test.db.createMigrationTestHelper
import com.calypsan.listenup.client.test.db.withStatement
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * Validates v33 → v34: every existing preferences row keeps its values and reads as bedtime off, 22:00-07:00, for 30
 * minutes.
 */
class BedtimePreferencesMigrationTest :
    FunSpec({
        test("MIGRATION_33_34 adds the bedtime defaults, keeps existing preferences, and validates against 34.json") {
            val helper = createMigrationTestHelper()
            try {
                val v33 = helper.createDatabase(version = 33)
                v33.execSQL(
                    "INSERT INTO user_preferences (id, defaultPlaybackSpeed, defaultVolumeBoostDb, defaultSkipForwardSec, " +
                        "defaultSkipBackwardSec, defaultSleepTimerMin) VALUES ('u1', 1.5, 3.0, 45, 15, 20)",
                )
                v33.close()

                val v34 = helper.runMigrationsAndValidate(version = 34, migrations = [MIGRATION_33_34])

                v34.withStatement(
                    "SELECT defaultPlaybackSpeed, defaultSkipForwardSec, defaultSleepTimerMin, " +
                        "bedtimeEnabled, bedtimeStartMinute, bedtimeEndMinute, bedtimeSleepMinutes " +
                        "FROM user_preferences WHERE id = 'u1'",
                ) { s ->
                    s.step() shouldBe true
                    s.getDouble(0) shouldBe 1.5
                    s.getLong(1) shouldBe 45
                    s.getLong(2) shouldBe 20
                    s.getLong(3) shouldBe 0
                    s.getLong(4) shouldBe 1320
                    s.getLong(5) shouldBe 420
                    s.getLong(6) shouldBe 30
                }
            } finally {
                helper.close()
            }
        }
    })
