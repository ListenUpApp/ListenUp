package com.calypsan.listenup.web.features.profile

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
        onClose = viewModel::close,
    )
}
