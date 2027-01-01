package com.calypsan.listenup.client.navigation

import com.calypsan.listenup.client.presentation.auth.SignOut
import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.core.Failure
import com.calypsan.listenup.client.data.profile.AndroidProfileScreens
import com.calypsan.listenup.client.data.profile.AndroidProfiles
import com.calypsan.listenup.client.domain.repository.UnsentEdits
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.device.DeviceType
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.ThemeMode
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.domain.repository.AssistantAccessPreference
import com.calypsan.listenup.client.domain.repository.FeatureAvailabilities
import com.calypsan.listenup.client.domain.repository.HardcoverRepository
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.LibraryPreferences
import com.calypsan.listenup.client.domain.repository.LocalPreferences
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.UserPreferences
import com.calypsan.listenup.client.domain.repository.UserPreferencesRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.domain.usecase.auth.LogoutUseCase
import com.calypsan.listenup.client.features.connect.OnTelevision
import com.calypsan.listenup.client.features.profiles.DeviceScreensHost
import com.calypsan.listenup.client.features.serversupport.showForPicture
import com.calypsan.listenup.client.features.tv.Remote
import com.calypsan.listenup.client.features.tv.TvPageFrame
import com.calypsan.listenup.client.navigation.entries.TvSettingsEntry
import com.calypsan.listenup.client.navigation.entries.librarySetupEntry
import com.calypsan.listenup.client.presentation.profiles.DeviceScreen
import com.calypsan.listenup.client.presentation.profiles.PasswordReason
import com.calypsan.listenup.client.presentation.settings.SettingsViewModel
import com.calypsan.listenup.client.presentation.startup.LibraryReadiness
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.koinInject
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

private const val THEO = "Theo Marsh"
private const val INES = "Ines Varga"
private const val LIST = "Who’s listening?"
private const val NO_LIBRARY = "Finish setting up on a computer"

/** As the app keeps it: Ines was here first and is listening, and Theo was added after her. */
private const val TWO_PEOPLE = """{"profiles":[
    {"id":null,"person":{"userId":"u-ines","name":"$INES","email":"ines@example.com"}},
    {"id":"theo","person":{"userId":"u-theo","name":"$THEO","email":"theo@example.com"}}]}"""

/**
 * Leaving a television two people share, from the pages where only one of them can be stuck: whatever Ines does, Theo
 * must still get in. The profiles are the app's own; only the account behind them is made up.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch-dpad")
class SharedTelevisionTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val calls = mutableListOf<String>()
    private var readiness by mutableStateOf<LibraryReadiness>(LibraryReadiness.NeedsSetup)
    private lateinit var profiles: AndroidProfiles

    @Before
    fun openInesLibrary() {
        stopKoin()
        val context = ApplicationProvider.getApplicationContext<Context>()
        profiles =
            AndroidProfiles(
                context = context,
                startGraph = { startKoin { modules(inesAccount()) } },
                library = NoScreens,
                scope = processScope,
                alwaysAsks = false,
            )
        profiles.start()
        File(context.filesDir, "profiles.json").writeText(TWO_PEOPLE)
    }

    @After
    fun stop() {
        processScope.cancel()
        stopKoin()
    }

    private fun inesAccount() =
        module {
            single { DeviceContext(DeviceType.Tv) }
            single { ErrorBus() }
            single {
                mock<UserRepository>(MockMode.autoUnit).also { users ->
                    every { users.observeCurrentUser() } returns flowOf(null)
                    everySuspend { users.getCurrentUser() } returns
                        User(
                            id = UserId("u-ines"),
                            email = "ines@example.com",
                            displayName = INES,
                            isAdmin = true,
                            createdAtMs = 0,
                            updatedAtMs = 0,
                        )
                }
            }
            single {
                mock<ServerConfig>(MockMode.autoUnit).also { config ->
                    everySuspend { config.getServerUrl() } returns null
                }
            }
            single {
                mock<LogoutUseCase>().also { logout ->
                    everySuspend { logout.invoke() } calls { calls += "session ended" }
                }
            }
            single { UnsentEdits { true } }
            single {
                val logout = get<LogoutUseCase>()
                SignOut(processScope) {
                    logout()
                    true
                }
            }
            viewModel { settings(serverConfig = get(), signingOut = get(), errorBus = get()) }
        }

    private fun settings(
        serverConfig: ServerConfig,
        signingOut: SignOut,
        errorBus: ErrorBus,
    ): SettingsViewModel {
        val synced =
            UserPreferences(
                defaultPlaybackSpeed = 1f,
                defaultVolumeBoostDb = 0f,
                defaultSkipForwardSec = 30,
                defaultSkipBackwardSec = 10,
                defaultSleepTimerMin = null,
            )
        return SettingsViewModel(
            libraryPreferences =
                mock<LibraryPreferences>().also { library ->
                    everySuspend { library.getIgnoreTitleArticles() } returns true
                    everySuspend { library.getHideSingleBookSeries() } returns true
                },
            localPreferences =
                mock<LocalPreferences>().also { local ->
                    every { local.themeMode } returns MutableStateFlow(ThemeMode.SYSTEM)
                    every { local.dynamicColorsEnabled } returns MutableStateFlow(true)
                    every { local.autoRewindEnabled } returns MutableStateFlow(true)
                    every { local.wifiOnlyDownloads } returns MutableStateFlow(true)
                    every { local.hapticFeedbackEnabled } returns MutableStateFlow(true)
                },
            userPreferencesRepository =
                mock<UserPreferencesRepository>().also { preferences ->
                    every { preferences.observePreferences() } returns flowOf(synced)
                    everySuspend { preferences.getPreferences() } returns AppResult.Success(synced)
                },
            instanceRepository =
                mock<InstanceRepository>().also { instance ->
                    everySuspend { instance.getServerInfo(any()) } returns Failure(Exception("Not configured"))
                },
            serverConfig = serverConfig,
            signingOut = signingOut,
            hardcoverRepository =
                mock<HardcoverRepository>().also { hardcover ->
                    every { hardcover.observeConnection() } returns emptyFlow()
                },
            permissionsRepository =
                mock<PermissionsRepository>().also { permissions ->
                    every { permissions.observeCan(any()) } returns flowOf(false)
                },
            assistantAccess =
                mock<AssistantAccessPreference>().also { assistants ->
                    every { assistants.assistantAccessEnabled } returns flowOf(false)
                },
            appVersion = "0.12.0",
            errorBus = errorBus,
            appScope = processScope,
            availabilities = FeatureAvailabilities { flowOf(FeatureAvailability.Available) },
        )
    }

    /** Shows [page] while Ines's library is open, and what the app shows of the people here once it isn't. */
    private fun show(page: @Composable () -> Unit) {
        composeRule.showForPicture(isDark = false) {
            OnTelevision {
                val screen by profiles.screens.screen.collectAsStateWithLifecycle()
                if (screen == DeviceScreen.Library) {
                    ProvideDeviceProfiles(profiles.screens, content = page)
                } else {
                    DeviceScreensHost(profiles.screens, device = "TV", signIn = {}, resetPassword = {}, makePin = {})
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun showNoLibrary() =
        show {
            val scope = rememberCoroutineScope()
            val signingOut = koinInject<SignOut>()
            val backStack = rememberNavBackStack(LibrarySetup)
            NavDisplay(
                backStack = backStack,
                onBack = {},
                entryProvider =
                    entryProvider {
                        librarySetupEntry(
                            backStack = backStack,
                            scope = scope,
                            syncRepository = mock<SyncRepository>(),
                            readiness = { readiness },
                            onTryAgain = { readiness = LibraryReadiness.Checking },
                            onSetupComplete = {},
                            signingOut = signingOut,
                        )
                    },
            )
        }

    private fun text(text: String) = composeRule.onNodeWithText(text)

    private fun button(text: String) = composeRule.onNode(hasText(text) and hasClickAction())

    private fun SemanticsNodeInteraction.choose() {
        performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    /** The picture's frame has a window root of its own, so the keys go to what is focused. */
    private fun press(vararg keys: String) {
        for (key in keys) {
            composeRule.onNode(isFocused()).performKeyInput { pressKey(Remote.getValue(key)) }
            composeRule.waitForIdle()
        }
    }

    private fun waitForTheList() {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            profiles.screens.screen.value is DeviceScreen.People
        }
        composeRule.waitForIdle()
        text(LIST).assertIsDisplayed()
    }

    /** Ines is gone, and Theo's face leads to his password, which lets him in: he has no PIN here. */
    private fun assertOnlyTheoCanGetIn() {
        waitForTheList()
        calls shouldContainExactly ["session ended"]
        text(INES).assertDoesNotExist()
        text(THEO).assertIsDisplayed()
        button(THEO).choose()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            (profiles.screens.screen.value as? DeviceScreen.EnterPassword)?.run { face.name } == THEO
        }
        (profiles.screens.screen.value as DeviceScreen.EnterPassword).reason shouldBe PasswordReason.NO_PIN_YET
    }

    @Test
    fun `signing out in Settings leads to the others`() {
        show {
            TvSettingsEntry(
                frame = TvPageFrame(playing = null, isCovered = false, leave = {}),
                openLicenses = {},
            )
        }
        button("Sign out of this TV").choose()
        button("Sign out").choose()
        assertOnlyTheoCanGetIn()
    }

    @Test
    fun `signing out where there is no library leads to the others`() {
        showNoLibrary()
        text(NO_LIBRARY).assertIsDisplayed()
        press("Right", "OK")
        assertOnlyTheoCanGetIn()
    }

    @Test
    fun `Back where there is no library leads to everyone, and signs nobody out`() {
        showNoLibrary()
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        waitForTheList()
        calls.shouldBeEmpty()
        text(INES).assertIsDisplayed()
        text(THEO).assertIsDisplayed()
    }

    @Test
    fun `nobody is signed out by keys pressed while the server is asked again`() {
        showNoLibrary()
        press("OK")
        readiness shouldBe LibraryReadiness.Checking
        press("Right", "OK")
        shadowOf(Looper.getMainLooper()).idle()
        calls.shouldBeEmpty()
        profiles.screens.screen.value shouldBe DeviceScreen.Library
        text("Try again").assertIsFocused()
    }
}

private object NoScreens : AndroidProfileScreens {
    override suspend fun leaveLibrary() = Unit

    override fun leaveSignIn() = Unit

    override fun enterLibrary() = Unit
}
