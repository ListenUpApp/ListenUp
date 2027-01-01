package com.calypsan.listenup.client.presentation.settings

import com.calypsan.listenup.client.domain.model.isAvailable
import io.kotest.assertions.withClue
import com.calypsan.listenup.api.dto.ServerFeature
import com.calypsan.listenup.client.test.fake.FakeFeatureAvailabilities
import app.cash.turbine.test
import com.calypsan.listenup.api.dto.auth.Permission
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.test.fake.FakeAssistantAccessPreference
import com.calypsan.listenup.client.test.fake.FakePermissionsRepository
import com.calypsan.listenup.client.test.fake.FakeUserPreferencesRepository
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.playback.BedtimeWindow
import com.calypsan.listenup.client.playback.SleepTimerChoices
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.api.dto.hardcover.HardcoverBrokenReason
import com.calypsan.listenup.api.dto.hardcover.HardcoverConnection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import io.kotest.matchers.types.shouldBeInstanceOf
import com.calypsan.listenup.core.error.ErrorBus
import com.calypsan.listenup.core.SecureStorageUnavailableException
import com.calypsan.listenup.api.dto.ServerInfo
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.domain.model.ThemeMode
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.LibraryPreferences
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.PlaybackPreferences
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.UserPreferences
import com.calypsan.listenup.client.domain.usecase.auth.LogoutUseCase
import com.calypsan.listenup.client.presentation.auth.SignOutStep
import com.calypsan.listenup.client.presentation.auth.signOutOfLibrary
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import io.kotest.matchers.string.shouldContain
import dev.mokkery.answering.throws
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.mock
import dev.mokkery.matcher.any
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import com.calypsan.listenup.client.core.Failure
import com.calypsan.listenup.domain.stats.StatsTimeZone

/**
 * Tests for SettingsViewModel.
 *
 * Tests cover:
 * - Loading settings on init
 * - Updating individual settings
 * - Optimistic UI updates
 * - Server sync for synced settings
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest :
    FunSpec({
        val testDispatcher = StandardTestDispatcher()

        // ========== Test Fixture Builder ==========

        class TestFixture {
            val libraryPreferences: LibraryPreferences = mock()
            val localPreferences: LocalPreferences = mock()
            val userPreferencesRepository: UserPreferencesRepository = mock()
            val instanceRepository: InstanceRepository = mock()
            val serverConfig: ServerConfig = mock()
            val logoutUseCase: LogoutUseCase = mock()
            var hasUnsent = false
            val errorBus = ErrorBus()
            val hardcoverRepository = FakeHardcoverRepository()
            val permissions = FakePermissionsRepository()
            val assistantAccess = FakeAssistantAccessPreference()

            // StateFlows for local preferences (mocked as MutableStateFlow)
            val themeModeFlow = MutableStateFlow(ThemeMode.SYSTEM)
            val dynamicColorsFlow = MutableStateFlow(true)
            val autoRewindFlow = MutableStateFlow(true)
            val wifiOnlyFlow = MutableStateFlow(true)
            val hapticFeedbackFlow = MutableStateFlow(true)

            // The synced-preferences source the VM now observes (Room-backed in production). Tests
            // push new values here to simulate the repository's optimistic/firehose write-through.
            val syncedPreferencesFlow =
                MutableStateFlow(
                    UserPreferences(
                        defaultPlaybackSpeed = PlaybackPreferences.DEFAULT_PLAYBACK_SPEED,
                        defaultVolumeBoostDb = PlaybackPreferences.DEFAULT_VOLUME_BOOST_DB,
                        defaultSkipForwardSec = 30,
                        defaultSkipBackwardSec = 10,
                        defaultSleepTimerMin = null,
                    ),
                )
            val availabilities = FakeFeatureAvailabilities()

            fun build(
                syncedPreferences: UserPreferencesRepository = userPreferencesRepository,
                deviceZoneId: String = "Europe/London",
                appScope: CoroutineScope = CoroutineScope(testDispatcher),
            ): SettingsViewModel =
                SettingsViewModel(
                    libraryPreferences = libraryPreferences,
                    localPreferences = localPreferences,
                    userPreferencesRepository = syncedPreferences,
                    instanceRepository = instanceRepository,
                    serverConfig = serverConfig,
                    signingOut =
                        signOutOfLibrary(
                            scope = appScope,
                            errorBus = errorBus,
                            sendUnsent = { !hasUnsent },
                            logout = { logoutUseCase() },
                        ),
                    hardcoverRepository = hardcoverRepository,
                    permissionsRepository = permissions,
                    assistantAccess = assistantAccess,
                    appVersion = BUILD_VERSION,
                    errorBus = errorBus,
                    appScope = appScope,
                    deviceZoneId = { deviceZoneId },
                    availabilities = availabilities,
                )
        }

        fun createFixture(): TestFixture {
            val fixture = TestFixture()

            // Mock StateFlows for local preferences
            every { fixture.localPreferences.themeMode } returns fixture.themeModeFlow
            every { fixture.localPreferences.dynamicColorsEnabled } returns fixture.dynamicColorsFlow
            every { fixture.localPreferences.autoRewindEnabled } returns fixture.autoRewindFlow
            every { fixture.localPreferences.wifiOnlyDownloads } returns fixture.wifiOnlyFlow
            every { fixture.localPreferences.hapticFeedbackEnabled } returns fixture.hapticFeedbackFlow

            // Default stubs for library preferences - getters
            everySuspend { fixture.libraryPreferences.getIgnoreTitleArticles() } returns true
            everySuspend { fixture.libraryPreferences.getHideSingleBookSeries() } returns true

            // The VM observes synced preferences reactively; the fixture flow is the source of truth.
            every { fixture.userPreferencesRepository.observePreferences() } returns fixture.syncedPreferencesFlow

            // Default stub for API - return defaults
            everySuspend { fixture.userPreferencesRepository.getPreferences() } returns
                AppResult.Success(
                    UserPreferences(
                        defaultPlaybackSpeed = PlaybackPreferences.DEFAULT_PLAYBACK_SPEED,
                        defaultVolumeBoostDb = PlaybackPreferences.DEFAULT_VOLUME_BOOST_DB,
                        defaultSkipForwardSec = 30,
                        defaultSkipBackwardSec = 10,
                        defaultSleepTimerMin = null,
                    ),
                )

            // Default stubs for new dependencies
            everySuspend { fixture.serverConfig.getServerUrl() } returns null
            everySuspend { fixture.instanceRepository.getServerInfo() } returns
                Failure(Exception("Not configured"))
            everySuspend { fixture.logoutUseCase.invoke() } returns Unit

            return fixture
        }

        beforeTest { Dispatchers.setMain(testDispatcher) }
        afterTest { Dispatchers.resetMain() }

        // ========== Stats time zone ==========

        test("state carries the stats zone and the device zone's entry") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs)
                advanceUntilIdle()

                val state = viewModel.state.value
                state.statsTimeZone shouldBe StatsTimeZone.Automatic
                state.deviceZone?.city shouldBe "London"
                state.deviceZone?.region shouldBe "Europe"
            }
        }

        test("the state follows a stats zone synced from another device") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs)
                advanceUntilIdle()
                prefs.setStatsTimeZone(StatsTimeZone.Manual("Asia/Tokyo"))
                advanceUntilIdle()

                viewModel.state.value.statsTimeZone shouldBe StatsTimeZone.Manual("Asia/Tokyo")
            }
        }

        test("a device zone outside the picker's catalog still gets a label") {
            runTest {
                val viewModel = createFixture().build(FakeUserPreferencesRepository(), deviceZoneId = "UTC")
                advanceUntilIdle()

                viewModel.state.value.deviceZone
                    ?.city shouldBe "UTC"
            }
        }

        test("setStatsTimeZone writes through the repository") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs)
                advanceUntilIdle()

                viewModel.setStatsTimeZone(StatsTimeZone.Manual("Asia/Tokyo"))
                advanceUntilIdle()

                prefs.observePreferences().first().statsTimeZone shouldBe StatsTimeZone.Manual("Asia/Tokyo")
            }
        }

        test("a zone picked as its screen closes is still saved") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs, appScope = backgroundScope)
                advanceUntilIdle()

                viewModel.setStatsTimeZone(StatsTimeZone.Manual("Asia/Tokyo"))
                // The picker pops at once, clearing its ViewModel before the write has run.
                viewModel.viewModelScope.cancel()
                advanceUntilIdle()

                prefs.observePreferences().first().statsTimeZone shouldBe StatsTimeZone.Manual("Asia/Tokyo")
            }
        }

        test("turning Automatic off pins the device's zone, and on again follows the device") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs)
                advanceUntilIdle()

                viewModel.setStatsTimeZoneAutomatic(false)
                advanceUntilIdle()
                prefs.observePreferences().first().statsTimeZone shouldBe StatsTimeZone.Manual("Europe/London")

                viewModel.setStatsTimeZoneAutomatic(true)
                advanceUntilIdle()
                prefs.observePreferences().first().statsTimeZone shouldBe StatsTimeZone.Automatic
            }
        }

        test("turning Automatic off on a device whose zone is unknown writes nothing") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs, deviceZoneId = "Nowhere/Atlantis")
                advanceUntilIdle()

                viewModel.setStatsTimeZoneAutomatic(false)
                advanceUntilIdle()

                prefs.observePreferences().first().statsTimeZone shouldBe StatsTimeZone.Automatic
                viewModel.state.value.deviceZone shouldBe null
            }
        }

        test("turning Automatic off where the device reports only SYSTEM, not a named zone, writes nothing") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs, deviceZoneId = "SYSTEM")
                advanceUntilIdle()

                viewModel.setStatsTimeZoneAutomatic(false)
                advanceUntilIdle()

                prefs.observePreferences().first().statsTimeZone shouldBe StatsTimeZone.Automatic
            }
        }

        // ========== Bedtime ==========

        test("the screen shows the synced bedtime") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs)
                advanceUntilIdle()
                prefs.setBedtime(BedtimeSettings.DEFAULT.copy(enabled = true))
                advanceUntilIdle()

                viewModel.state.value.bedtime.enabled shouldBe true
            }
        }

        test("first turning bedtime on takes its length from the default sleep timer") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs)
                prefs.setDefaultSleepTimerMin(45)
                advanceUntilIdle()

                viewModel.setBedtimeEnabled(true)
                advanceUntilIdle()

                prefs.lastBedtime shouldBe
                    BedtimeSettings.DEFAULT.copy(enabled = true, length = SleepTimerMode.Duration(45))
            }
        }

        test("with the default sleep timer Off, first turning bedtime on keeps 30 minutes") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs)
                advanceUntilIdle()

                viewModel.setBedtimeEnabled(true)
                advanceUntilIdle()

                prefs.lastBedtime shouldBe BedtimeSettings.DEFAULT.copy(enabled = true)
            }
        }

        test("turning bedtime back on keeps the length already chosen") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs)
                prefs.setDefaultSleepTimerMin(45)
                advanceUntilIdle()
                viewModel.setBedtimeLength(SleepTimerMode.EndOfChapter)
                advanceUntilIdle()

                viewModel.setBedtimeEnabled(true)
                advanceUntilIdle()

                prefs.lastBedtime?.length shouldBe SleepTimerMode.EndOfChapter
            }
        }

        test("a bedtime length outside the custom bounds is clamped") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs)
                advanceUntilIdle()

                viewModel.setBedtimeLength(SleepTimerMode.Duration(SleepTimerChoices.CUSTOM_MAX_MINUTES + 100))
                advanceUntilIdle()

                prefs.lastBedtime?.length shouldBe SleepTimerMode.Duration(SleepTimerChoices.CUSTOM_MAX_MINUTES)
            }
        }

        test("a window with new hours is written") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs)
                advanceUntilIdle()

                viewModel.setBedtimeWindow(startMinute = 600, endMinute = 700)
                advanceUntilIdle()

                prefs.lastBedtime?.window shouldBe BedtimeWindow.orNull(600, 700)
            }
        }

        test("bedtime hours changed as the screen closes are still saved") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs, appScope = backgroundScope)
                advanceUntilIdle()

                viewModel.setBedtimeWindow(startMinute = 600, endMinute = 700)
                // Leaving Settings clears its ViewModel before the write has run.
                viewModel.viewModelScope.cancel()
                advanceUntilIdle()

                prefs.lastBedtime?.window shouldBe BedtimeWindow.orNull(600, 700)
            }
        }

        test("a window that starts and ends at the same minute is refused") {
            runTest {
                val prefs = FakeUserPreferencesRepository()
                val viewModel = createFixture().build(prefs)
                advanceUntilIdle()

                viewModel.setBedtimeWindow(startMinute = 600, endMinute = 600)
                advanceUntilIdle()

                prefs.lastBedtime shouldBe null
            }
        }

        test("the state names this build's version from the first emission, before anything loads") {
            // The About row rendered a placeholder for months because nothing carried the real
            // version into the state; it must be there before any repository answers.
            val viewModel = createFixture().build()

            viewModel.state.value.appVersion shouldBe BUILD_VERSION
        }

        test("the state names the server and its version once it answers") {
            runTest {
                val fixture = createFixture()
                everySuspend { fixture.instanceRepository.getServerInfo() } returns
                    AppResult.Success(
                        ServerInfo(
                            name = "Home",
                            version = "0.21.4",
                            apiVersion = "v1",
                            setupRequired = false,
                            instanceId = "instance-1",
                        ),
                    )

                val viewModel = fixture.build()
                advanceUntilIdle()

                viewModel.state.value.serverName shouldBe "Home"
                viewModel.state.value.serverVersion shouldBe "0.21.4"
            }
        }

        // ========== Init / Loading Tests ==========

        test("initial state is loading") {
            runTest {
                // Given
                val fixture = createFixture()

                // When
                val viewModel = fixture.build()

                // Then - before advanceUntilIdle, should be loading
                viewModel.state.value.isLoading shouldBe true
            }
        }

        test("loads settings on init") {
            runTest {
                // Given
                val fixture = createFixture()
                everySuspend { fixture.libraryPreferences.getIgnoreTitleArticles() } returns false
                everySuspend { fixture.libraryPreferences.getHideSingleBookSeries() } returns false
                // The synced playback speed now flows from the observed (Room-backed) preferences.
                fixture.syncedPreferencesFlow.value =
                    fixture.syncedPreferencesFlow.value.copy(defaultPlaybackSpeed = 1.5f)
                everySuspend { fixture.userPreferencesRepository.getPreferences() } returns
                    AppResult.Success(
                        UserPreferences(
                            defaultPlaybackSpeed = 1.5f,
                            defaultVolumeBoostDb = PlaybackPreferences.DEFAULT_VOLUME_BOOST_DB,
                            defaultSkipForwardSec = 30,
                            defaultSkipBackwardSec = 10,
                            defaultSleepTimerMin = null,
                        ),
                    )

                // When
                val viewModel = fixture.build()
                advanceUntilIdle()

                // Then
                val state = viewModel.state.value
                state.isLoading shouldBe false
                state.defaultPlaybackSpeed shouldBe 1.5f
                state.ignoreTitleArticles shouldBe false
                state.hideSingleBookSeries shouldBe false
            }
        }

        test("uses default values when loading") {
            runTest {
                // Given
                val fixture = createFixture()

                // When
                val viewModel = fixture.build()
                advanceUntilIdle()

                // Then - should use defaults
                val state = viewModel.state.value
                state.defaultPlaybackSpeed shouldBe PlaybackPreferences.DEFAULT_PLAYBACK_SPEED
                state.ignoreTitleArticles shouldBe true
                state.hideSingleBookSeries shouldBe true
            }
        }

        // ========== Playback Speed Tests ==========

        test("setDefaultPlaybackSpeed updates the synced store and UI immediately") {
            runTest {
                // Given
                val fixture = createFixture()
                // The repository's optimistic Room write drives the observed flow — simulate it here.
                everySuspend { fixture.userPreferencesRepository.setDefaultPlaybackSpeed(1.25f) } calls {
                    fixture.syncedPreferencesFlow.value =
                        fixture.syncedPreferencesFlow.value.copy(defaultPlaybackSpeed = 1.25f)
                    AppResult.Success(Unit)
                }
                val viewModel = fixture.build()
                advanceUntilIdle()

                // When
                viewModel.setDefaultPlaybackSpeed(1.25f)
                advanceUntilIdle()

                // Then - the UI reflects the value via the observed flow, from the single write.
                verifySuspend { fixture.userPreferencesRepository.setDefaultPlaybackSpeed(1.25f) }
                viewModel.state.value.defaultPlaybackSpeed shouldBe 1.25f
            }
        }

        test("setDefaultPlaybackSpeed syncs to server") {
            runTest {
                // Given
                val fixture = createFixture()
                everySuspend { fixture.userPreferencesRepository.setDefaultPlaybackSpeed(1.5f) } returns AppResult.Success(Unit)
                val viewModel = fixture.build()
                advanceUntilIdle()

                // When
                viewModel.setDefaultPlaybackSpeed(1.5f)
                advanceUntilIdle()

                // Then - server sync called
                verifySuspend { fixture.userPreferencesRepository.setDefaultPlaybackSpeed(1.5f) }
            }
        }

        test("setDefaultPlaybackSpeed continues on server sync failure") {
            runTest {
                // Given
                val fixture = createFixture()
                // Even when the server push fails, the repository's optimistic Room write already
                // landed — so the observed flow (and thus the UI) keeps the new value.
                everySuspend { fixture.userPreferencesRepository.setDefaultPlaybackSpeed(2.0f) } calls {
                    fixture.syncedPreferencesFlow.value =
                        fixture.syncedPreferencesFlow.value.copy(defaultPlaybackSpeed = 2.0f)
                    Failure(Exception("Network error"))
                }
                val viewModel = fixture.build()
                advanceUntilIdle()

                // When
                viewModel.setDefaultPlaybackSpeed(2.0f)
                advanceUntilIdle()

                // Then - UI still updated (optimistic), no error shown
                viewModel.state.value.defaultPlaybackSpeed shouldBe 2.0f
            }
        }

        // ========== Default Volume Boost Tests ==========

        test("state reflects the synced default volume boost") {
            runTest {
                // Given
                val fixture = createFixture()
                fixture.syncedPreferencesFlow.value =
                    fixture.syncedPreferencesFlow.value.copy(defaultVolumeBoostDb = 6f)

                // When
                val viewModel = fixture.build()
                advanceUntilIdle()

                // Then
                viewModel.state.value.defaultVolumeBoostDb shouldBe 6f
            }
        }

        test("setDefaultVolumeBoostDb syncs to server through the single synced store") {
            runTest {
                // Given
                val fixture = createFixture()
                everySuspend { fixture.userPreferencesRepository.setDefaultVolumeBoostDb(9f) } returns AppResult.Success(Unit)
                val viewModel = fixture.build()
                advanceUntilIdle()

                // When
                viewModel.setDefaultVolumeBoostDb(9f)
                advanceUntilIdle()

                // Then - one write, to the synced store the player and the screen both read.
                verifySuspend { fixture.userPreferencesRepository.setDefaultVolumeBoostDb(9f) }
            }
        }

        // ========== Ignore Title Articles Tests ==========

        test("setIgnoreTitleArticles updates setting") {
            runTest {
                // Given
                val fixture = createFixture()
                everySuspend { fixture.libraryPreferences.setIgnoreTitleArticles(false) } returns Unit
                val viewModel = fixture.build()
                advanceUntilIdle()

                // When
                viewModel.setIgnoreTitleArticles(false)
                advanceUntilIdle()

                // Then
                verifySuspend { fixture.libraryPreferences.setIgnoreTitleArticles(false) }
                viewModel.state.value.ignoreTitleArticles shouldBe false
            }
        }

        test("a setting this device can't store is reported, and the old value stays on screen") {
            runTest {
                val refused = SecureStorageUnavailableException("setting")
                val fixture = createFixture()
                everySuspend { fixture.localPreferences.setThemeMode(any()) } throws refused
                everySuspend { fixture.localPreferences.setDynamicColorsEnabled(any()) } throws refused
                everySuspend { fixture.localPreferences.setAutoRewindEnabled(any()) } throws refused
                everySuspend { fixture.localPreferences.setWifiOnlyDownloads(any()) } throws refused
                everySuspend { fixture.localPreferences.setHapticFeedbackEnabled(any()) } throws refused
                everySuspend { fixture.libraryPreferences.setIgnoreTitleArticles(any()) } throws refused
                everySuspend { fixture.libraryPreferences.setHideSingleBookSeries(any()) } throws refused
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.state.collect { } }
                advanceUntilIdle()
                val before = viewModel.state.value

                fixture.errorBus.errors.test {
                    for (
                    change in
                    listOf<SettingsViewModel.() -> Unit>(
                        { setThemeMode(ThemeMode.DARK) },
                        { setDynamicColorsEnabled(false) },
                        { setAutoRewindEnabled(false) },
                        { setWifiOnlyDownloads(false) },
                        { setHapticFeedbackEnabled(false) },
                        { setIgnoreTitleArticles(false) },
                        { setHideSingleBookSeries(false) },
                    )
                    ) {
                        viewModel.change()
                        awaitItem().shouldBeInstanceOf<AuthError.CredentialsUnavailable>()
                    }
                }
                viewModel.state.value shouldBe before
            }
        }

        // ========== Hide Single Book Series Tests ==========

        test("setHideSingleBookSeries updates setting") {
            runTest {
                // Given
                val fixture = createFixture()
                everySuspend { fixture.libraryPreferences.setHideSingleBookSeries(false) } returns Unit
                val viewModel = fixture.build()
                advanceUntilIdle()

                // When
                viewModel.setHideSingleBookSeries(false)
                advanceUntilIdle()

                // Then
                verifySuspend { fixture.libraryPreferences.setHideSingleBookSeries(false) }
                viewModel.state.value.hideSingleBookSeries shouldBe false
            }
        }

        test("setHideSingleBookSeries can be enabled") {
            runTest {
                // Given - start with false
                val fixture = createFixture()
                everySuspend { fixture.libraryPreferences.getHideSingleBookSeries() } returns false
                everySuspend { fixture.libraryPreferences.setHideSingleBookSeries(true) } returns Unit
                val viewModel = fixture.build()
                advanceUntilIdle()
                viewModel.state.value.hideSingleBookSeries shouldBe false

                // When
                viewModel.setHideSingleBookSeries(true)
                advanceUntilIdle()

                // Then
                viewModel.state.value.hideSingleBookSeries shouldBe true
            }
        }

        // Regression: signOut used to clear LOCAL tokens only — it disconnected sync,
        // invalidated the RPC caches and dropped the tokens, but never asked the server
        // to revoke the session. The refresh token stayed valid server-side and the
        // device lingered in the Devices list, so "Sign Out" did not mean signed out.
        // LogoutUseCase (which does the best-effort server revoke *and* the full local
        // teardown) existed, was DI-bound and fully tested — but nothing ever called it.
        test("the assistants switch shows this device's stored choice") {
            runTest {
                val fixture = createFixture()
                fixture.assistantAccess.enabled.value = true
                val viewModel = fixture.build()

                viewModel.assistantAccessEnabled.test {
                    advanceUntilIdle()
                    expectMostRecentItem() shouldBe true
                }
            }
        }

        test("the assistants switch reads unknown, not off, until the stored choice is known") {
            runTest {
                val fixture = createFixture()
                fixture.assistantAccess.enabled.value = null
                val viewModel = fixture.build()

                viewModel.assistantAccessEnabled.test {
                    advanceUntilIdle()
                    expectMostRecentItem() shouldBe null
                    fixture.assistantAccess.enabled.value = true
                    awaitItem() shouldBe true
                }
            }
        }

        test("turning the assistants switch on stores it on this device, and off again") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()

                viewModel.setAssistantAccessEnabled(true)
                advanceUntilIdle()
                fixture.assistantAccess.enabled.value shouldBe true

                viewModel.setAssistantAccessEnabled(false)
                advanceUntilIdle()
                fixture.assistantAccess.enabled.value shouldBe false
            }
        }

        test("signOut revokes the server session, not just local tokens") {
            runTest {
                // Given
                val fixture = createFixture()
                val viewModel = fixture.build()
                advanceUntilIdle()

                // When
                viewModel.signingOut.start()
                advanceUntilIdle()

                // Then — the whole logout flow runs, server revoke included.
                verifySuspend { fixture.logoutUseCase.invoke() }
            }
        }

        test("signOut asks first when that would lose something") {
            runTest {
                val fixture = createFixture()
                fixture.hasUnsent = true
                val viewModel = fixture.build()

                viewModel.signingOut.start()
                advanceUntilIdle()
                viewModel.signingOut.step.value shouldBe SignOutStep.Asking
                verifySuspend(VerifyMode.not) { fixture.logoutUseCase.invoke() }

                viewModel.signingOut.goAhead()
                advanceUntilIdle()
                verifySuspend { fixture.logoutUseCase.invoke() }
            }
        }

        test("a sign-out that fails says so instead of crashing the app") {
            runTest {
                val fixture = createFixture()
                everySuspend { fixture.logoutUseCase.invoke() } throws IllegalStateException("storage refused")
                val viewModel = fixture.build()

                fixture.errorBus.errors.test {
                    viewModel.signingOut.start()
                    awaitItem().debugInfo.orEmpty() shouldContain "storage refused"
                }
            }
        }
        // ========== Hardcover row ==========

        // The Account → Hardcover row: hidden until the server answers, and hidden for good on a
        // server with no Hardcover app, so nobody is offered a dead end.
        test("the Hardcover row stays hidden until the server answers") {
            runTest {
                val viewModel = createFixture().build()

                viewModel.hardcoverRow.test {
                    awaitItem() shouldBe null
                    advanceUntilIdle()
                    expectNoEvents()
                }
            }
        }

        test("the Hardcover row follows every connection state, and hides when Hardcover isn't offered") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()

                viewModel.hardcoverRow.test {
                    awaitItem() shouldBe null

                    fixture.hardcoverRepository.connection.value = HardcoverConnection.NotConnected()
                    awaitItem() shouldBe HardcoverRowState.NotConnected

                    fixture.hardcoverRepository.connection.value =
                        HardcoverConnection.Linking(FakeHardcoverRepository.SAMPLE_PROMPT)
                    awaitItem() shouldBe HardcoverRowState.Connecting

                    fixture.hardcoverRepository.connection.value = HardcoverConnection.Connected("reader", 1L)
                    awaitItem() shouldBe HardcoverRowState.Connected("reader")

                    fixture.hardcoverRepository.connection.value =
                        HardcoverConnection.Broken(HardcoverBrokenReason.MISSING_SCOPE)
                    awaitItem() shouldBe HardcoverRowState.NeedsAttention

                    fixture.hardcoverRepository.connection.value = HardcoverConnection.NotOffered
                    awaitItem() shouldBe null
                }
            }
        }

        test("canCurateLibrary follows the permission, so the Categories row shows only for curators") {
            runTest {
                val fixture = createFixture()
                val viewModel = fixture.build()
                backgroundScope.launch { viewModel.canCurateLibrary.collect { } }
                advanceUntilIdle()
                viewModel.canCurateLibrary.value shouldBe false

                fixture.permissions.granted.value = setOf(Permission.CURATE_LIBRARY)
                advanceUntilIdle()
                viewModel.canCurateLibrary.value shouldBe true
            }
        }

        // ========== Options the server can't keep ==========

        test("what an old server can't keep is shown as unavailable, and nothing is written") {
            runTest {
                val tooOld = FeatureAvailability.NeedsNewerServer("0.9.21", serverVersion = "0.9.1", isAdmin = false)
                val fixture = createFixture()
                fixture.availabilities[ServerFeature.BEDTIME] = tooOld
                fixture.availabilities[ServerFeature.STATS_TIME_ZONE] = tooOld
                fixture.availabilities[ServerFeature.DEFAULT_SLEEP_TIMER_OFF] = tooOld
                val preferences = FakeUserPreferencesRepository()
                val before = preferences.observePreferences().first()
                val vm = fixture.build(syncedPreferences = preferences)
                advanceUntilIdle()

                vm.setBedtimeEnabled(true)
                vm.setBedtimeLength(SleepTimerMode.EndOfChapter)
                vm.setStatsTimeZoneAutomatic(false)
                vm.setStatsTimeZone(StatsTimeZone.Manual("Asia/Tokyo"))
                vm.setDefaultSleepTimerMin(null)
                advanceUntilIdle()

                vm.state.value.bedtimeAvailability shouldBe tooOld
                vm.state.value.statsTimeZoneAvailability shouldBe tooOld
                vm.state.value.sleepTimerOffAvailability shouldBe tooOld
                preferences.observePreferences().first() shouldBe before
            }
        }

        test("only Off needs a newer server: a default sleep timer length is still saved") {
            runTest {
                val fixture = createFixture()
                fixture.availabilities[ServerFeature.DEFAULT_SLEEP_TIMER_OFF] = FeatureAvailability.ServerUnknown
                val preferences = FakeUserPreferencesRepository()
                val vm = fixture.build(syncedPreferences = preferences)
                advanceUntilIdle()

                vm.setDefaultSleepTimerMin(45)
                advanceUntilIdle()

                vm.state.value.defaultSleepTimerMin shouldBe 45
            }
        }

        test("Bedtime comes alive when the server is updated while Settings is open") {
            runTest {
                val fixture = createFixture()
                fixture.availabilities[ServerFeature.BEDTIME] = FeatureAvailability.ServerUnknown
                val vm = fixture.build(syncedPreferences = FakeUserPreferencesRepository())
                advanceUntilIdle()

                fixture.availabilities[ServerFeature.BEDTIME] = FeatureAvailability.Available
                advanceUntilIdle()
                vm.setBedtimeEnabled(true)
                advanceUntilIdle()

                vm.state.value.bedtime.enabled shouldBe true
            }
        }

        test("each option follows its own feature") {
            runTest {
                ServerFeature.entries.forEach { feature ->
                    val fixture = createFixture()
                    fixture.availabilities[feature] =
                        FeatureAvailability.NeedsNewerServer("9.9.9", serverVersion = "0.9.1", isAdmin = false)
                    val vm = fixture.build(syncedPreferences = FakeUserPreferencesRepository())
                    advanceUntilIdle()

                    val state = vm.state.value
                    withClue(feature) {
                        state.bedtimeAvailability.isAvailable shouldBe (feature != ServerFeature.BEDTIME)
                        state.statsTimeZoneAvailability.isAvailable shouldBe (feature != ServerFeature.STATS_TIME_ZONE)
                        state.sleepTimerOffAvailability.isAvailable shouldBe
                            (feature != ServerFeature.DEFAULT_SLEEP_TIMER_OFF)
                    }
                }
            }
        }
    })

private const val BUILD_VERSION = "9.9.9"
