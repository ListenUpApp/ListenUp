package com.calypsan.listenup.client.navigation

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.usecase.auth.AdoptServerUseCase
import com.calypsan.listenup.client.features.connect.OnTelevision
import com.calypsan.listenup.client.presentation.invite.ClaimInviteViewModel
import dev.mokkery.answering.returns
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.matchers.shouldBe
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.koinConfiguration
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An invite that was opened from a link, before anybody has accepted it. */
@RunWith(RobolectricTestRunner::class)
class JoinNavigationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** The composable KoinApplication registers a global Koin; a later spec starting its own would fail. */
    @After
    fun stopGlobalKoin() {
        stopKoin()
    }

    private var drops = 0
    private val server = mock<ServerConfig> { everySuspend { getServerUrl() } returns null }
    private val auth = mock<AuthSession> { everySuspend { isAuthenticated() } returns false }
    private val instances = mock<InstanceRepository> { everySuspend { findReachableUrl(any()) } returns null }

    private fun showInvite() {
        composeRule.setContent {
            KoinApplication(
                configuration =
                    koinConfiguration {
                        modules(
                            module {
                                viewModel {
                                    ClaimInviteViewModel(
                                        repository = mock(),
                                        serverConfig = server,
                                        instanceRepository = instances,
                                        authSession = auth,
                                        adoptServer = AdoptServerUseCase(server) {},
                                    )
                                }
                            },
                        )
                    },
            ) {
                MaterialTheme {
                    OnTelevision {
                        JoinNavigation(
                            serverUrl = "https://books.example.com",
                            inviteCode = "ABC123",
                            remoteUrl = null,
                            onComplete = {},
                            onCancel = { drops++ },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w960dp-h540dp-land-television-xhdpi-notouch-dpad")
    fun `the remote's Back drops the invite, and stays in the app`() {
        showInvite()
        composeRule.onNodeWithText("books.example.com", substring = true).assertIsDisplayed()

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()

        drops shouldBe 1
        composeRule.activity.isFinishing shouldBe false
    }
}
