package com.calypsan.listenup.client.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.model.isInShell
import com.calypsan.listenup.client.features.profiles.ProfileMessage
import com.calypsan.listenup.client.presentation.profiles.DeviceScreen
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.profiles_add_sign_in_text
import listenup.composeapp.generated.resources.profiles_add_sign_in_text_unnamed
import listenup.composeapp.generated.resources.profiles_add_sign_in_title
import listenup.composeapp.generated.resources.profiles_add_waiting_text
import listenup.composeapp.generated.resources.profiles_add_waiting_title
import listenup.composeapp.generated.resources.profiles_back_to_list
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

/**
 * Signing in for someone new on a device others already use: the ordinary sign-in screens, on the graph opened for them.
 * Being signed in here is not being let in, so it reports [onSignedIn] and shows nothing of a library.
 */
@Composable
internal fun JoinDeviceNavigation(
    signIn: DeviceScreen.SignIn,
    device: String,
    onSignedIn: () -> Unit,
    onBack: () -> Unit,
    authSession: AuthSession = koinInject(),
) {
    val authState by authSession.authState.collectAsStateWithLifecycle()
    val currentOnSignedIn by rememberUpdatedState(onSignedIn)
    val isSignedIn = authState.isInShell
    LaunchedEffect(isSignedIn) { if (isSignedIn) currentOnSignedIn() }

    when (val now = authState) {
        AuthState.Initializing, AuthState.CheckingServer, is AuthState.Authenticated, is AuthState.SessionLapsed -> {
            LoadingScreen()
        }

        AuthState.NeedsServerUrl -> {
            AndroidServerSetupNavigation()
        }

        AuthState.NeedsSetup -> {
            AndroidSetupNavigation()
        }

        is AuthState.NeedsLogin -> {
            AndroidLoginNavigation(
                authSession = authSession,
                openRegistration = now.openRegistration,
                joining =
                    JoiningDevice(
                        title = stringResource(Res.string.profiles_add_sign_in_title),
                        subtitle =
                            if (signIn.staying.isBlank()) {
                                stringResource(Res.string.profiles_add_sign_in_text_unnamed)
                            } else {
                                stringResource(Res.string.profiles_add_sign_in_text, signIn.staying, device)
                            },
                        startsWithNewAccount = signIn.startsWithNewAccount,
                        onBack = onBack,
                    ),
            )
        }

        // They can't stay without an account that works, and nobody should wait here in front of someone else's phone.
        is AuthState.PendingApproval -> {
            ProfileMessage(
                title = stringResource(Res.string.profiles_add_waiting_title),
                texts = [stringResource(Res.string.profiles_add_waiting_text)],
                onBack = onBack,
            ) {
                ListenUpButton(stringResource(Res.string.profiles_back_to_list), onClick = onBack)
            }
        }
    }
}
