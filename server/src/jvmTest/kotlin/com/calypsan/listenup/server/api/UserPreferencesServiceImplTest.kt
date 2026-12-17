package com.calypsan.listenup.server.api

import com.calypsan.listenup.api.dto.auth.SessionId
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.preferences.BedtimePreferencesDto
import com.calypsan.listenup.api.dto.preferences.UpdateUserPreferencesRequest
import com.calypsan.listenup.api.dto.preferences.UserPreferencesDto
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.api.error.ValidationError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.sync.SyncControl
import com.calypsan.listenup.domain.stats.StatsTimeZone
import com.calypsan.listenup.server.auth.PrincipalProvider
import com.calypsan.listenup.server.auth.UserPrincipal
import com.calypsan.listenup.server.sync.ChangeBus
import com.calypsan.listenup.server.testing.seedTestUser
import com.calypsan.listenup.server.testing.withSqlDatabase
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

class UserPreferencesServiceImplTest :
    FunSpec({
        test("getMyPreferences with no row returns defaults") {
            withSqlDatabase {
                sql.seedTestUser("u1")
                runTest {
                    val r =
                        userPreferencesServiceScopedTo(
                            createUserPreferencesService(sql),
                            PrincipalProvider {
                                UserPrincipal(UserId("u1"), SessionId("s-u1"), UserRole.MEMBER)
                            },
                        ).getMyPreferences()
                    r as AppResult.Success
                    r.data shouldBe UserPreferencesDto(1.0f, 30, 10, null, false)
                }
            }
        }

        test("updateMyPreferences merges only non-null fields") {
            withSqlDatabase {
                sql.seedTestUser("u1")
                runTest {
                    val svc =
                        userPreferencesServiceScopedTo(
                            createUserPreferencesService(sql),
                            PrincipalProvider {
                                UserPrincipal(UserId("u1"), SessionId("s-u1"), UserRole.MEMBER)
                            },
                        )
                    svc.updateMyPreferences(UpdateUserPreferencesRequest(defaultPlaybackSpeed = 1.5f))
                    val afterSpeed = svc.getMyPreferences()
                    afterSpeed as AppResult.Success
                    afterSpeed.data shouldBe UserPreferencesDto(1.5f, 30, 10, null, false)

                    svc.updateMyPreferences(UpdateUserPreferencesRequest(defaultSleepTimerMin = 20))
                    val afterSleep = svc.getMyPreferences()
                    afterSleep as AppResult.Success
                    afterSleep.data shouldBe UserPreferencesDto(1.5f, 30, 10, 20, false)
                }
            }
        }

        test("out-of-range values are clamped") {
            withSqlDatabase {
                sql.seedTestUser("u1")
                runTest {
                    val svc =
                        userPreferencesServiceScopedTo(
                            createUserPreferencesService(sql),
                            PrincipalProvider {
                                UserPrincipal(UserId("u1"), SessionId("s-u1"), UserRole.MEMBER)
                            },
                        )
                    val r =
                        svc.updateMyPreferences(
                            UpdateUserPreferencesRequest(
                                defaultPlaybackSpeed = 9.0f,
                                defaultSkipForwardSec = 9999,
                            ),
                        )
                    r as AppResult.Success
                    r.data.defaultPlaybackSpeed shouldBe 4.0f
                    r.data.defaultSkipForwardSec shouldBe 300
                }
            }
        }

        test("unauthenticated call is denied") {
            withSqlDatabase {
                sql.seedTestUser("u1")
                runTest {
                    val r = createUserPreferencesService(sql).getMyPreferences()
                    val failure = r.shouldBeInstanceOf<AppResult.Failure>()
                    failure.error.shouldBeInstanceOf<AuthError.PermissionDenied>()
                }
            }
        }

        test("updateMyPreferences publishes a per-user PreferencesChanged nudge to the caller") {
            withSqlDatabase {
                sql.seedTestUser("u1")
                runTest {
                    val bus = ChangeBus()
                    val svc =
                        userPreferencesServiceScopedTo(
                            createUserPreferencesService(sql, bus),
                            PrincipalProvider {
                                UserPrincipal(UserId("u1"), SessionId("s-u1"), UserRole.MEMBER)
                            },
                        )
                    val frame = async { bus.subscribeControl().first() }
                    advanceUntilIdle()

                    svc.updateMyPreferences(UpdateUserPreferencesRequest(defaultPlaybackSpeed = 1.5f))

                    val delivered = frame.await()
                    delivered.control shouldBe SyncControl.PreferencesChanged
                    // Targeted at the caller — NOT a broadcast — so only this user's devices receive it.
                    delivered.userId shouldBe "u1"
                }
            }
        }

        test("PreferencesChanged is addressed only to the updating user, not another user") {
            withSqlDatabase {
                sql.seedTestUser("u1")
                sql.seedTestUser("u2")
                runTest {
                    val bus = ChangeBus()
                    val u1Svc =
                        userPreferencesServiceScopedTo(
                            createUserPreferencesService(sql, bus),
                            PrincipalProvider {
                                UserPrincipal(UserId("u1"), SessionId("s-u1"), UserRole.MEMBER)
                            },
                        )
                    val frame = async { bus.subscribeControl().first() }
                    advanceUntilIdle()

                    u1Svc.updateMyPreferences(UpdateUserPreferencesRequest(defaultPlaybackSpeed = 1.5f))

                    // The firehose delivers a ControlFrame only when frame.userId == subscriber's userId
                    // (or BROADCAST). u1's frame is addressed to "u1", so u2's connection — which filters
                    // on "u2" — would never receive it. Asserting the address proves the scoping.
                    val delivered = frame.await()
                    delivered.userId shouldBe "u1"
                    (delivered.userId == "u2") shouldBe false
                    (delivered.userId == ChangeBus.BROADCAST) shouldBe false
                }
            }
        }

        suspend fun withService(block: suspend (com.calypsan.listenup.api.UserPreferencesService) -> Unit) {
            withSqlDatabase {
                sql.seedTestUser("u1")
                runTest {
                    block(
                        userPreferencesServiceScopedTo(
                            createUserPreferencesService(sql),
                            PrincipalProvider {
                                UserPrincipal(UserId("u1"), SessionId("s-u1"), UserRole.MEMBER)
                            },
                        ),
                    )
                }
            }
        }

        suspend fun com.calypsan.listenup.api.UserPreferencesService.stored(): UserPreferencesDto =
            (getMyPreferences() as AppResult.Success).data

        test("turning the default sleep timer Off sticks") {
            withService { service ->
                service.updateMyPreferences(UpdateUserPreferencesRequest(defaultSleepTimerMin = 30))
                service.updateMyPreferences(UpdateUserPreferencesRequest(clearDefaultSleepTimer = true))
                service.stored().defaultSleepTimerMin shouldBe null
            }
        }

        test("a null default sleep timer in an update still means unchanged") {
            withService { service ->
                service.updateMyPreferences(UpdateUserPreferencesRequest(defaultSleepTimerMin = 45))
                service.updateMyPreferences(UpdateUserPreferencesRequest(defaultSkipForwardSec = 15))
                service.stored().defaultSleepTimerMin shouldBe 45
            }
        }

        test("a 10-hour default sleep timer is kept, not clamped to 8") {
            withService { service ->
                service.updateMyPreferences(UpdateUserPreferencesRequest(defaultSleepTimerMin = 600))
                service.stored().defaultSleepTimerMin shouldBe 600
            }
        }

        test("bedtime is stored whole, and end of chapter survives") {
            withService { service ->
                val bedtime = BedtimePreferencesDto(enabled = true, startMinute = 1350, endMinute = 390, sleepMinutes = null)
                service.updateMyPreferences(UpdateUserPreferencesRequest(bedtime = bedtime))
                service.stored().bedtime shouldBe bedtime
            }
        }

        test("a bedtime that starts and ends at the same minute is refused, keeping the stored one") {
            withService { service ->
                val good = BedtimePreferencesDto(enabled = true)
                service.updateMyPreferences(UpdateUserPreferencesRequest(bedtime = good))
                service.updateMyPreferences(
                    UpdateUserPreferencesRequest(bedtime = good.copy(startMinute = 600, endMinute = 600)),
                )
                service.stored().bedtime shouldBe good
            }
        }

        test("bedtime minutes are clamped into range") {
            withService { service ->
                val wild = BedtimePreferencesDto(enabled = true, startMinute = -5, endMinute = 5000, sleepMinutes = 9999)
                service.updateMyPreferences(UpdateUserPreferencesRequest(bedtime = wild))
                service.stored().bedtime shouldBe
                    BedtimePreferencesDto(enabled = true, startMinute = 0, endMinute = 1439, sleepMinutes = 720)
            }
        }
        test("statsTimeZone defaults to Automatic and persists Manual") {
            withSqlDatabase {
                sql.seedTestUser("u1")
                runTest {
                    val svc = userPreferencesServiceScopedTo(createUserPreferencesService(sql), member("u1"))
                    (svc.getMyPreferences() as AppResult.Success).data.statsTimeZone shouldBe StatsTimeZone.Automatic
                    svc.updateMyPreferences(UpdateUserPreferencesRequest(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo")))
                    (svc.getMyPreferences() as AppResult.Success).data.statsTimeZone shouldBe
                        StatsTimeZone.Manual("Asia/Tokyo")
                    svc.updateMyPreferences(UpdateUserPreferencesRequest(statsTimeZone = StatsTimeZone.Automatic))
                    (svc.getMyPreferences() as AppResult.Success).data.statsTimeZone shouldBe StatsTimeZone.Automatic
                }
            }
        }

        test("an unknown zone is a typed validation failure and changes nothing") {
            withSqlDatabase {
                sql.seedTestUser("u1")
                runTest {
                    val svc = userPreferencesServiceScopedTo(createUserPreferencesService(sql), member("u1"))
                    val r =
                        svc.updateMyPreferences(
                            UpdateUserPreferencesRequest(statsTimeZone = StatsTimeZone.Manual("Narnia/Cair_Paravel")),
                        )
                    val failure = r.shouldBeInstanceOf<AppResult.Failure>()
                    failure.error.shouldBeInstanceOf<ValidationError>().field shouldBe "statsTimeZone"
                    (svc.getMyPreferences() as AppResult.Success).data.statsTimeZone shouldBe StatsTimeZone.Automatic
                }
            }
        }

        test("a changed zone fires the recompute hook once; the same zone again does not") {
            withSqlDatabase {
                sql.seedTestUser("u1")
                runTest {
                    val recomputed = mutableListOf<String>()
                    val svc =
                        userPreferencesServiceScopedTo(
                            createUserPreferencesService(sql, onStatsZoneChanged = { recomputed += it }),
                            member("u1"),
                        )
                    svc.updateMyPreferences(UpdateUserPreferencesRequest(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo")))
                    svc.updateMyPreferences(UpdateUserPreferencesRequest(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo")))
                    svc.updateMyPreferences(UpdateUserPreferencesRequest(defaultPlaybackSpeed = 1.25f))
                    recomputed shouldBe listOf("u1")
                }
            }
        }
        test("a failing recompute still commits the zone and reports success") {
            withSqlDatabase {
                sql.seedTestUser("u1")
                runTest {
                    val svc =
                        userPreferencesServiceScopedTo(
                            createUserPreferencesService(sql, onStatsZoneChanged = { error("recompute failed") }),
                            member("u1"),
                        )
                    val r = svc.updateMyPreferences(UpdateUserPreferencesRequest(statsTimeZone = StatsTimeZone.Manual("Asia/Tokyo")))
                    r.shouldBeInstanceOf<AppResult.Success<UserPreferencesDto>>().data.statsTimeZone shouldBe
                        StatsTimeZone.Manual("Asia/Tokyo")
                    (svc.getMyPreferences() as AppResult.Success).data.statsTimeZone shouldBe
                        StatsTimeZone.Manual("Asia/Tokyo")
                }
            }
        }
    })

private fun member(id: String) = PrincipalProvider { UserPrincipal(UserId(id), SessionId("s-$id"), UserRole.MEMBER) }
