package com.calypsan.listenup.client.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.design.LocalDeviceContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.calypsan.listenup.client.data.auth.SignInDecision
import com.calypsan.listenup.client.device.DeviceContext
import com.calypsan.listenup.client.domain.repository.ServerConfig
import com.calypsan.listenup.client.design.components.FullScreenLoadingIndicator
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.features.connect.ServerSelectScreen
import com.calypsan.listenup.client.features.connect.ServerSetupScreen
import com.calypsan.listenup.client.features.invite.JoinScreen
import com.calypsan.listenup.client.presentation.auth.ForgotPasswordViewModel
import com.calypsan.listenup.client.presentation.auth.PendingApprovalViewModel
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.auth_sign_in
import listenup.composeapp.generated.resources.auth_sign_in_to_access_your
import com.calypsan.listenup.client.core.suspendRunCatching
import io.github.oshai.kotlinlogging.KotlinLogging
import com.calypsan.listenup.api.result.onFailure
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import com.calypsan.listenup.api.result.AppResult

private val logger = KotlinLogging.logger {}

/**
 * Navigation for pending approval screen.
 *
 * Shows the pending approval screen for users who have registered
 * but are waiting for admin approval. Handles:
 * - RPC watch for real-time approval notification
 * - Auto-login on approval
 * - Cancel to return to login
 */
@Composable
internal fun AndroidPendingApprovalNavigation(
    userId: String,
    email: String,
) {
    val viewModel: PendingApprovalViewModel =
        koinViewModel {
            org.koin.core.parameter
                .parametersOf(userId, email)
        }

    com.calypsan.listenup.client.features.auth.PendingApprovalScreen(
        viewModel = viewModel,
        onNavigateToLogin = {
            // Auth state automatically updates after clearPendingRegistration.
        },
    )
}

/**
 * Navigation for the invite-claim flow.
 *
 * Shows [JoinScreen] and handles completion/cancellation. The RPC invite vertical
 * reads the server URL from [ServerConfig]; the deep link carries its own URL, so
 * [JoinScreen] hands both URL and code to the ViewModel's `start`, which
 * persists the URL before the lookup runs (one coroutine, deterministic order —
 * no race on a fresh install). On a successful claim the repository persists the
 * issued session (AuthState → Authenticated); once [JoinScreen] reports the claim
 * via `onClaimed`, the invite is consumed and auth-state routing takes over.
 *
 * Back drops the invite, as every step's own way out does. Leaving the app instead would keep it waiting for them.
 */
@Composable
internal fun JoinNavigation(
    serverUrl: String,
    inviteCode: String,
    remoteUrl: String?,
    onComplete: () -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)
    JoinScreen(
        onClaimed = onComplete,
        onCancel = onCancel,
        initialCode = inviteCode,
        serverUrl = serverUrl,
        remoteUrl = remoteUrl,
    )
}

/**
 * Loading screen shown during auth state initialization.
 * Displayed briefly on app start while checking for stored credentials.
 */
@Composable
internal fun LoadingScreen() {
    FullScreenLoadingIndicator()
}

/**
 * Server setup navigation - shown when no server URL is configured.
 *
 * Flow:
 * 1. ServerSelectScreen - shows discovered servers + manual option
 * 2. ServerSetupScreen - manual URL entry (if user clicks "Add Manually")
 *
 * After successful selection/verification, AuthState changes trigger automatic navigation.
 */
@Composable
internal fun AndroidServerSetupNavigation() {
    val backStack = rememberNavBackStack(ServerSelect)

    NavDisplay(
        backStack = backStack,
        entryDecorators =
            [
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ],
        onBack = {
            if (backStack.size > 1) {
                backStack.removeAt(backStack.lastIndex)
            }
        },
        entryProvider =
            entryProvider {
                entry<ServerSelect> {
                    ServerSelectScreen(
                        onServerActivated = {
                            // Server is selected, AuthState will change automatically
                        },
                        onManualEntryRequested = {
                            backStack.add(ServerSetup)
                        },
                    )
                }
                entry<ServerSetup> {
                    ServerSetupScreen(
                        onServerVerified = {
                            // URL is saved, AuthState will change automatically
                            // Pop back to select; the auth screen takes over once AuthState updates
                        },
                        onBack = {
                            backStack.popFrom(ServerSetup)
                        },
                    )
                }
            },
    )
}

/**
 * Setup navigation - shown when server needs initial root user. A TV never sets one up, and says where to.
 * After successful setup, AuthState.Authenticated triggers automatic navigation.
 *
 * @param onBackToOthers For someone joining a device others already use, the way back to them; null for anyone else.
 */
@Composable
internal fun AndroidSetupNavigation(
    authSession: AuthSession,
    onBackToOthers: (() -> Unit)? = null,
    serverConfig: ServerConfig = koinInject(),
    device: DeviceContext = koinInject(),
) {
    if (device.isLeanback) {
        CompositionLocalProvider(LocalDeviceContext provides device) {
            ServerNotSetUpScreen(
                onTryAgain = { authSession.checkServerStatus() },
                onChangeServer = serverConfig::disconnectFromServer,
                onBack = onBackToOthers,
            )
        }
        return
    }
    val backStack = rememberNavBackStack(Setup)

    NavDisplay(
        backStack = backStack,
        entryDecorators =
            [
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ],
        entryProvider =
            entryProvider {
                entry<Setup> {
                    com.calypsan.listenup.client.features.auth
                        .SetupScreen(
                            onChangeServer = serverConfig::disconnectFromServer.takeIf { onBackToOthers == null },
                            onBack = onBackToOthers,
                        )
                }
            },
    )
}

/**
 * How signing in looks to someone new on a device others already use.
 *
 * @property isHere Whether the person with this user ID has a profile on it already.
 */
internal data class JoiningDevice(
    val title: String,
    val subtitle: String,
    val startsWithNewAccount: Boolean,
    val isHere: (userId: String) -> Boolean,
    val onBack: () -> Unit,
)

/**
 * Login navigation - shown when server is configured but user needs to authenticate.
 * After successful login, AuthState.Authenticated triggers automatic navigation.
 *
 * @param openRegistration Whether the server allows public registration
 * @param joining Someone new on a device others already use; null for an ordinary sign-in
 * @param welcome Keeps these screens up while the TV greets whoever signed in with their phone
 */
@Composable
internal fun AndroidLoginNavigation(
    authSession: AuthSession,
    openRegistration: Boolean,
    joining: JoiningDevice? = null,
    welcome: WelcomeHold = remember { WelcomeHold() },
    signInDecision: SignInDecision = koinInject(),
    device: DeviceContext = koinInject(),
) {
    val backStack =
        when {
            joining?.startsWithNewAccount == true -> rememberNavBackStack(Login, Register)
            device.isLeanback -> rememberNavBackStack(DeviceCode)
            else -> rememberNavBackStack(Login)
        }
    val serverConfig: com.calypsan.listenup.client.domain.repository.ServerConfig = koinInject()
    val instanceRepository: com.calypsan.listenup.client.domain.repository.InstanceRepository = koinInject()
    val scope = rememberCoroutineScope()
    val changeServer: () -> Unit = {
        scope.launch {
            suspendRunCatching { serverConfig.disconnectFromServer() }
                .onFailure { error -> logger.error { "Could not leave the server: $error" } }
        }
    }
    var rootResetArmed by remember { mutableStateOf(false) }

    // This screen can be standing in for a stored sign-in that couldn't be read. That one must not replace it while the
    // listener is signing in by hand: typing here, or on any of the screens that open from it.
    var isLoginFormInUse by rememberSaveable { mutableStateOf(false) }
    HoldStoredSignInWhile(isInUse = isLoginFormInUse || backStack.size > 1, signInDecision)

    // Refresh open registration value from server
    // This ensures the "Create Account" link appears if admin enabled it
    LaunchedEffect(Unit) {
        authSession.refreshOpenRegistration()
        // Live probe, never cached: the root-reset hatch is a 15-minute window armed by a server
        // restart, so only a fresh answer is meaningful. On failure the entry simply stays hidden.
        rootResetArmed =
            (instanceRepository.getServerInfo(forceRefresh = true) as? AppResult.Success)
                ?.run { data.rootResetArmed } == true
    }

    NavDisplay(
        backStack = backStack,
        entryDecorators =
            [
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ],
        // Guarded: popping the last entry would empty the stack and leave
        // NavDisplay in an undefined state (a frozen composition over cleared ViewModel stores).
        onBack = {
            if (backStack.size > 1) {
                backStack.removeAt(backStack.lastIndex)
            } else if (joining != null) {
                joining.onBack()
            }
        },
        entryProvider =
            entryProvider {
                entry<DeviceCode> {
                    DeviceCodeEntry(
                        authSession = authSession,
                        joining = joining,
                        welcome = welcome,
                        onPassword = { backStack.add(Login) },
                        // Nothing to go back to: this server can't sign anyone in with a phone.
                        onNotSupported = { backStack[0] = Login },
                        onBack = joining?.onBack ?: changeServer,
                    )
                }
                entry<Login> {
                    com.calypsan.listenup.client.features.auth
                        .LoginScreen(
                            openRegistration = openRegistration,
                            // Clears the server URL to go back to server selection
                            onChangeServer = serverConfig::disconnectFromServer.takeIf { joining == null },
                            title = joining?.title ?: stringResource(Res.string.auth_sign_in),
                            subtitle = joining?.subtitle ?: stringResource(Res.string.auth_sign_in_to_access_your),
                            onBack = joining?.onBack,
                            onRegister = {
                                backStack.add(Register)
                            },
                            onForgotPassword = {
                                backStack.add(ForgotPassword)
                            },
                            onClaimInvite = {
                                backStack.add(ClaimInvite)
                            },
                            showRootResetEntry = rootResetArmed,
                            onFormInUseChange = { isInUse -> isLoginFormInUse = isInUse },
                        )
                }
                entry<ClaimInvite> {
                    // The code is looked up against the server already connected. A successful
                    // claim stores the session, and auth-state routing takes over — the same hand-off
                    // as the deep-link path, minus consuming a link there is none of here.
                    JoinScreen(
                        onClaimed = {},
                        onCancel = {
                            backStack.popFrom(ClaimInvite)
                        },
                    )
                }
                entry<Register> {
                    com.calypsan.listenup.client.features.auth
                        .RegisterScreen(
                            onBackClick = {
                                backStack.popFrom(Register)
                            },
                        )
                }
                entry<ForgotPassword> {
                    val viewModel: ForgotPasswordViewModel = koinViewModel()
                    // Complete and Denied both render "Back to Sign In" through onBack — that is
                    // what returns the user to Login instead of dead-ending on a terminal message.
                    com.calypsan.listenup.client.features.auth
                        .ForgotPasswordScreen(
                            viewModel = viewModel,
                            onBack = {
                                backStack.popFrom(ForgotPassword)
                            },
                        )
                }
            },
    )
}

/**
 * Whether the shell-level connection banner is drawn over [top]. Not over signing in: its "Sign in"
 * would point at the page already open, and the banner, pinned above the navigation stack, reads
 * as floating loose while Login slides in beneath it. (iOS presents sign-in as a sheet over its
 * banner; web signs in inline — neither shows the banner over a login page.)
 */
internal fun showsConnectionBannerOver(top: NavKey?): Boolean = !top.isSignIn
