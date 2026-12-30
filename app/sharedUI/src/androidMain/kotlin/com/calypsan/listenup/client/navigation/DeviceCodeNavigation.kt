package com.calypsan.listenup.client.navigation

import com.calypsan.listenup.client.domain.model.AuthState
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.domain.model.isInShell
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.features.devicesignin.DeviceCodeScreen
import com.calypsan.listenup.client.features.devicesignin.PinOnPhoneScreen
import com.calypsan.listenup.client.features.profiles.PinSetupEnd
import com.calypsan.listenup.client.features.profiles.PinSetupScreen
import com.calypsan.listenup.client.presentation.auth.DeviceCodeUiState
import com.calypsan.listenup.client.presentation.auth.DeviceCodeViewModel
import com.calypsan.listenup.client.presentation.profiles.DeviceScreen
import com.calypsan.listenup.client.presentation.profiles.PinGoal
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** How long a sign-in that came from somewhere else than the code on screen may wait to be explained by it. */
private val UnexplainedSignIn = 2.seconds

/**
 * Keeps the code screen up although somebody is signed in by now, so that it can greet them. Being signed in is what
 * takes every other sign-in screen away.
 */
@Stable
internal class WelcomeHold {
    var isCodeOnScreen by mutableStateOf(false)
}

/**
 * The code a phone scans to sign this device in, and the greeting once it has.
 *
 * @param isAgain Whether their library is still here, only the sign-in having ended.
 * @param onBack Where Back leads; null for out of the app.
 */
@Composable
internal fun DeviceCodeEntry(
    authSession: AuthSession,
    joining: JoiningDevice?,
    welcome: WelcomeHold,
    isAgain: Boolean = false,
    onPassword: () -> Unit,
    onNotSupported: () -> Unit,
    onBack: (() -> Unit)?,
) {
    // One that has signed somebody in is finished, and must not come back when they sign out.
    val key = rememberSaveable { Uuid.random().toString() }
    val viewModel: DeviceCodeViewModel = koinViewModel(key = key) { parametersOf(joining != null) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val authState by authSession.authState.collectAsStateWithLifecycle()
    val signedIn = state as? DeviceCodeUiState.SignedIn

    DisposableEffect(welcome) {
        welcome.isCodeOnScreen = true
        onDispose { welcome.isCodeOnScreen = false }
    }
    val isSignedIn = if (isAgain) authState is AuthState.Authenticated else authState.isInShell
    LaunchedEffect(isSignedIn, signedIn) {
        when {
            // Their PIN comes next, not their library.
            signedIn != null && joining?.isHere(signedIn.userId) == true -> {
                welcome.isCodeOnScreen = false
            }

            // A stored sign-in that could be read after all has nobody to greet.
            signedIn == null && isSignedIn -> {
                delay(UnexplainedSignIn)
                welcome.isCodeOnScreen = false
            }
        }
    }
    LaunchedEffect(state) { if (state == DeviceCodeUiState.NotSupported) onNotSupported() }

    // The navigation has nothing beneath this to go back to. Once somebody is signed in, it is too late to leave.
    BackHandler(enabled = signedIn != null || onBack != null) { if (signedIn == null) onBack?.invoke() }
    DeviceCodeScreen(
        state = state,
        serverName = rememberServerName(),
        isAdding = joining != null,
        onPassword = onPassword,
        onNewCode = viewModel::newCode,
        onWelcomed = { welcome.isCodeOnScreen = false },
    )
}

/** The server of the open graph, by the name its owner gave it; null until it is known. */
@Composable
internal fun rememberServerName(instance: InstanceRepository = koinInject()): String? {
    val name by produceState<String?>(initialValue = null, instance) { value = instance.getServerInfoOrNull()?.name }
    return name
}

/** Someone new who is signed in, but whose PIN is still to come: from their phone, or with their password here. */
@Composable
internal fun MakePinNavigation(
    state: DeviceScreen.MakePin,
    device: String,
    onLook: () -> Unit,
) {
    var isTypingPassword by rememberSaveable { mutableStateOf(false) }
    if (!isTypingPassword) {
        PinOnPhoneScreen(
            face = state.face,
            serverName = rememberServerName(),
            isJoining = true,
            onLook = onLook,
            onPassword = { isTypingPassword = true },
        )
        return
    }
    PinSetupScreen(
        goal = PinGoal.OWN_PIN,
        face = state.face,
        device = device,
        viewModel = koinViewModel(),
        resetPassword = { koinViewModel() },
        onEnd = { end ->
            isTypingPassword = false
            if (end != PinSetupEnd.LEFT) onLook()
        },
    )
}
