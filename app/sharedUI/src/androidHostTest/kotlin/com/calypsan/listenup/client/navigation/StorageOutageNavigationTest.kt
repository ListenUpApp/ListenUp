package com.calypsan.listenup.client.navigation

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.api.error.AuthError
import com.calypsan.listenup.client.data.repository.DeepLinkManager
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.domain.usecase.auth.LoginUseCase
import com.calypsan.listenup.client.domain.usecase.auth.LogoutUseCase
import com.calypsan.listenup.client.features.auth.LoginScreen
import com.calypsan.listenup.client.presentation.auth.LoginViewModel
import com.calypsan.listenup.client.share.ShareTarget
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.SecureStorageUnavailableException
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.throws
import dev.mokkery.everySuspend
import dev.mokkery.mock
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a secure-storage outage does to the app's own navigation: a message, never a crash. */
@RunWith(RobolectricTestRunner::class)
class StorageOutageNavigationTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val outage = SecureStorageUnavailableException("connected_server_id")

    @Test
    fun `a shared link opened during an outage says it is not connected and is then spent`() {
        val serverConfig = mock<ServerConfig> { everySuspend { getConnectedServerId() } throws outage }
        val links = DeepLinkManager()
        links.setPendingTarget(ShareTarget.Book(BookId("book-1"), serverInstanceId = "server-a", serverUrl = null))
        val snackbar = SnackbarHostState()
        composeRule.setContent {
            ShareLinkEffect(
                serverConfig = serverConfig,
                backStack = NavBackStack<NavKey>(Shell),
                snackbarHostState = snackbar,
                holdsUnsavedWork = { false },
                collapseNowPlaying = {},
                deepLinkManager = links,
            )
        }
        composeRule.waitForIdle()

        val shown = snackbar.currentSnackbarData.shouldNotBeNull()
        shown.visuals.message shouldBe "Sign in to the server that hosts this book to open it."
        shown.dismiss()
        composeRule.waitForIdle()

        links.pendingTarget.value shouldBe null
    }

    @Test
    fun `Change Server during an outage says so on the sign-in screen`() {
        val serverConfig = mock<ServerConfig> { everySuspend { disconnectFromServer() } throws outage }
        composeRule.setContent {
            MaterialTheme {
                LoginScreen(
                    onChangeServer = serverConfig::disconnectFromServer,
                    onForgotPassword = {},
                    onClaimInvite = null,
                    viewModel = LoginViewModel(mock<LoginUseCase>()),
                )
            }
        }

        composeRule.onNodeWithText("Change server", ignoreCase = true).performScrollTo().performClick()

        composeRule.onNodeWithText(AuthError.CredentialsUnavailable().message).assertExists()
    }

    @Test
    fun `a sign-out that can't finish is reported`() =
        runTest {
            val logout = mock<LogoutUseCase> { everySuspend { invoke() } throws outage }
            val errorBus = ErrorBus()

            val reported = async(start = CoroutineStart.UNDISPATCHED) { errorBus.errors.first() }
            signOut(logout, errorBus)

            reported.await().shouldBeInstanceOf<AuthError.CredentialsUnavailable>()
        }
}
