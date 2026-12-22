package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.preferences.UpdateUserPreferencesRequest
import com.calypsan.listenup.domain.stats.StatsTimeZone
import com.calypsan.listenup.server.api.createUserPreferencesService
import com.calypsan.listenup.server.api.userPreferencesServiceScopedTo
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.auth.UserPrincipal
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext

class UserTimeZoneTest :
    FunSpec({
        test("Automatic uses the device-reported zone; Manual wins over it; back to Automatic restores it") {
            withSqlDatabase {
                sql.seedTestUser("u1")
                sql.usersQueries.updateTimezone(timezone = "Europe/London", id = "u1")
                runTest {
                    sql.homeTimeZone("u1") shouldBe TimeZoneContext.System.get("Europe/London")
                    val svc = userPreferencesServiceScopedTo(createUserPreferencesService(sql), memberPrincipal("u1"))
                    svc.updateMyPreferences(UpdateUserPreferencesRequest(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo")))
                    sql.homeTimeZone("u1") shouldBe TimeZoneContext.System.get("Asia/Tokyo")
                    // A later device report (login / live event) still writes users.timezone but doesn't win.
                    sql.usersQueries.updateTimezone(timezone = "America/New_York", id = "u1")
                    sql.homeTimeZone("u1") shouldBe TimeZoneContext.System.get("Asia/Tokyo")
                    svc.updateMyPreferences(UpdateUserPreferencesRequest(statsTimeZone = StatsTimeZone.Automatic))
                    sql.homeTimeZone("u1") shouldBe TimeZoneContext.System.get("America/New_York")
                }
            }
        }

        test("a stored manual id that no longer parses falls through to the device zone, not UTC") {
            withSqlDatabase {
                sql.seedTestUser("u1")
                sql.usersQueries.updateTimezone(timezone = "Europe/London", id = "u1")
                runTest {
                    val svc = userPreferencesServiceScopedTo(createUserPreferencesService(sql), memberPrincipal("u1"))
                    // Creates the user_settings row so the raw zone below has somewhere to land.
                    svc.updateMyPreferences(UpdateUserPreferencesRequest(defaultPlaybackSpeed = 1.0f))
                    // Raw SQL: the zone is one validation would refuse today, so no write path can plant it.
                    driver.execute(null, "UPDATE user_settings SET stats_time_zone = 'Gone/Zone' WHERE user_id = 'u1'", 0)
                    sql.homeTimeZone("u1") shouldBe TimeZoneContext.System.get("Europe/London")
                }
            }
        }

        test("an unknown user is UTC") {
            withSqlDatabase { runTest { sql.homeTimeZone("nobody") shouldBe TimeZone.UTC } }
        }
    })

private fun memberPrincipal(id: String) = PrincipalProvider { UserPrincipal(UserId(id), SessionId("s-$id"), UserRole.MEMBER) }
