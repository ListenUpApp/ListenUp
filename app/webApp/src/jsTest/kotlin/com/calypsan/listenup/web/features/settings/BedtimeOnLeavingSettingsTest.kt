package com.calypsan.listenup.web.features.settings

import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.repository.UserPreferences
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.playback.BedtimeWindow
import com.calypsan.listenup.client.presentation.settings.SettingsUiState
import com.calypsan.listenup.domain.stats.StatsTimeZone
import com.calypsan.listenup.web.createSqliteWorker
import com.calypsan.listenup.web.mountAt
import com.calypsan.listenup.web.nav.Router
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.web.startWebKoin
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeout
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.Worker

/** Long enough for a write the page asked for on its way out to have landed, or to have been lost. */
private const val WRITE_SETTLES_MS = 300L

/** How long a write waits on the database, which the browser keeps in a worker. */
private const val DATABASE_MS = 20L

private const val FIELD_TIMEOUT_MS = 5_000L

private const val POLL_MS = 10L

private const val TIME_FIELD = "input[type=time]"

/** The signed-in reader's preferences, with Bedtime on. Every write waits before it lands, as the database's do. */
private class SlowPreferences : UserPreferencesRepository {
    val saved =
        MutableStateFlow(
            UserPreferences(
                defaultPlaybackSpeed = 1f,
                defaultVolumeBoostDb = 0f,
                defaultSkipForwardSec = 30,
                defaultSkipBackwardSec = 10,
                defaultSleepTimerMin = null,
                bedtime = BedtimeSettings.DEFAULT.copy(enabled = true),
            ),
        )

    override fun observePreferences(): Flow<UserPreferences> = saved

    override suspend fun getPreferences(): AppResult<UserPreferences> = AppResult.Success(saved.value)

    override suspend fun setDefaultPlaybackSpeed(speed: Float) = write { it.copy(defaultPlaybackSpeed = speed) }

    override suspend fun setDefaultVolumeBoostDb(boostDb: Float) = write { it.copy(defaultVolumeBoostDb = boostDb) }

    override suspend fun setDefaultSkipForwardSec(seconds: Int) = write { it.copy(defaultSkipForwardSec = seconds) }

    override suspend fun setDefaultSkipBackwardSec(seconds: Int) = write { it.copy(defaultSkipBackwardSec = seconds) }

    override suspend fun setDefaultSleepTimerMin(minutes: Int?) = write { it.copy(defaultSleepTimerMin = minutes) }

    override suspend fun setBedtime(bedtime: BedtimeSettings) = write { it.copy(bedtime = bedtime) }

    override suspend fun setStatsTimeZone(zone: StatsTimeZone) = write { it.copy(statsTimeZone = zone) }

    private suspend fun write(change: (UserPreferences) -> UserPreferences): AppResult<Unit> {
        delay(DATABASE_MS)
        saved.update(change)
        return AppResult.Success(Unit)
    }
}

/** Types 10:45 AM in Starts on [this] Settings page, then goes to the Library with the focus still in the field. */
private suspend fun HTMLElement.typeStartsAndGo(router: Router) {
    withTimeout(FIELD_TIMEOUT_MS) { while (querySelector(TIME_FIELD) == null) delay(POLL_MS) }
    val starts = querySelector(TIME_FIELD) as HTMLInputElement
    starts.typeTime("1", "0", "4", "5", "a")
    document.activeElement shouldBe starts
    withoutBlur {
        router.navigate(Routes.library)
        delay(WRITE_SETTLES_MS)
    }
    querySelector(TIME_FIELD) shouldBe null
}

/**
 * Bedtime's hours through the session the app opens for Settings, whose ViewModel ends with the page. An hour still in
 * its field as the reader goes has to be handed over before that, and written after it.
 */
class BedtimeOnLeavingSettingsTest :
    FunSpec({
        var originalUrl = ""

        beforeTest { originalUrl = window.location.pathname + window.location.search }
        afterTest {
            stopKoin()
            window.history.replaceState(null, "", originalUrl)
        }

        test("an hour typed just before going to another page is kept") {
            val preferences = SlowPreferences()
            val koin =
                startWebKoin(
                    module { single<Worker> { createSqliteWorker() } },
                    module { single<UserPreferencesRepository> { preferences } },
                ).koin
            val [host, router, composition] = mountAt("/settings", openSettings = graphSettings(koin))
            try {
                host.typeStartsAndGo(router)

                preferences.saved.value.bedtime.window shouldBe
                    BedtimeWindow(startMinute = 10 * 60 + 45, endMinute = BedtimeSettings.DEFAULT.window.endMinute)
            } finally {
                (document.activeElement as? HTMLElement)?.blur()
                composition.dispose()
                router.dispose()
            }
        }

        test("the page hands the hour over before its session closes") {
            val calls = mutableListOf<String>()
            val [host, router, composition] =
                mountAt(
                    "/settings",
                    openSettings =
                        fixedSettings(
                            SettingsUiState(isLoading = false, bedtime = BedtimeSettings.DEFAULT.copy(enabled = true)),
                            onBedtimeWindow = { start, end -> calls += "save $start to $end" },
                            close = { calls += "close" },
                        ),
                )
            try {
                host.typeStartsAndGo(router)

                calls shouldBe ["save 645 to 420", "close"]
            } finally {
                (document.activeElement as? HTMLElement)?.blur()
                composition.dispose()
                router.dispose()
            }
        }
    })
