package com.calypsan.listenup.web.features.profile

import com.calypsan.listenup.web.features.auth.graphAuth
import com.calypsan.listenup.web.features.auth.ForgotPasswordSession
import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.client.presentation.profiles.PinGoal
import com.calypsan.listenup.client.presentation.profiles.PinOffer
import com.calypsan.listenup.client.presentation.profiles.PinSetupUiState
import com.calypsan.listenup.client.presentation.profiles.PinSetupViewModel
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.Koin

/** Adding or changing your PIN, in a dialog over the page: whether there is anything to offer, and the dialog's state. */
class PinSetupSession(
    val offer: StateFlow<PinOffer>,
    val state: StateFlow<PinSetupUiState>,
    val onStart: () -> Unit,
    /** The password or current PIN, whichever is asked for, and the new PIN. */
    val onSubmit: (String, String) -> Unit,
    val onForgotPin: () -> Unit,
    val onForgotPassword: () -> Unit,
    /** Opens the reset of a forgotten password. */
    val openReset: () -> ForgotPasswordSession,
    /** The reset has a new password, which signs them in again. */
    val onPasswordReset: () -> Unit,
    /** From the reset to the password it is about. */
    val onBack: () -> Unit,
    val onClose: () -> Unit,
)

/** The production source, whose ViewModel ends with [store]. */
fun graphPinSetup(
    koin: Koin,
    store: ViewModelStore,
): PinSetupSession {
    val viewModel = koin.get<PinSetupViewModel>()
    store.put("pin-setup", viewModel)
    return PinSetupSession(
        offer = viewModel.offer,
        state = viewModel.state,
        onStart = { viewModel.start(PinGoal.OWN_PIN) },
        onSubmit = viewModel::submit,
        onForgotPin = viewModel::forgotPin,
        onForgotPassword = viewModel::forgotPassword,
        openReset = graphAuth(koin)::openForgotPassword,
        onPasswordReset = viewModel::passwordReset,
        onBack = viewModel::back,
        onClose = viewModel::close,
    )
}
