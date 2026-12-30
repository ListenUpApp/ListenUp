package com.calypsan.listenup.client.navigation.entries

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.features.auth.ForgotPasswordScreen
import com.calypsan.listenup.client.features.auth.LoginScreen
import com.calypsan.listenup.client.navigation.DeviceCode
import com.calypsan.listenup.client.navigation.DeviceCodeEntry
import com.calypsan.listenup.client.navigation.ForgotPassword
import com.calypsan.listenup.client.navigation.Login
import com.calypsan.listenup.client.navigation.WelcomeHold
import com.calypsan.listenup.client.navigation.popFrom
import com.calypsan.listenup.client.presentation.auth.ForgotPasswordViewModel
import org.koin.compose.viewmodel.koinViewModel

/**
 * Signing in again over the library, for a session that has lapsed: a code for a phone on a television, and the form
 * everywhere else. Back returns to the library, since signing in is never forced, and so does having signed in.
 */
internal fun EntryProviderScope<NavKey>.signInAgainEntries(
    backStack: NavBackStack<NavKey>,
    authSession: AuthSession,
    welcome: WelcomeHold,
    onChangeServer: suspend () -> Unit,
) {
    entry<DeviceCode> {
        DeviceCodeEntry(
            authSession = authSession,
            joining = null,
            welcome = welcome,
            isAgain = true,
            onPassword = { backStack.add(Login) },
            // This server can't sign anyone in with a phone.
            onNotSupported = { backStack[backStack.lastIndexOf(DeviceCode)] = Login },
            onBack = { backStack.popFrom(DeviceCode) },
        )
    }
    entry<Login> {
        LoginScreen(
            openRegistration = false,
            onChangeServer = onChangeServer,
            onForgotPassword = { backStack.add(ForgotPassword) },
            // Claiming an invite would mean a different account.
            onClaimInvite = null,
        )
    }
    // Finishing it revokes every session on the server, so they land back on the form and sign in with the new password.
    entry<ForgotPassword> {
        val viewModel: ForgotPasswordViewModel = koinViewModel()
        ForgotPasswordScreen(viewModel = viewModel, onBack = { backStack.popFrom(ForgotPassword) })
    }
}
