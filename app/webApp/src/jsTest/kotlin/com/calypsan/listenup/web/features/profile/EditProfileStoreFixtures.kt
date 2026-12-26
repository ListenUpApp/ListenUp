package com.calypsan.listenup.web.features.profile

import com.calypsan.listenup.web.features.auth.ForgotPasswordSession
import com.calypsan.listenup.client.presentation.auth.ForgotPasswordUiState
import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.client.presentation.profile.EditProfileEvent
import com.calypsan.listenup.client.presentation.profile.EditProfileUiState
import kotlinx.coroutines.flow.Flow
import com.calypsan.listenup.client.presentation.profiles.PinOffer
import com.calypsan.listenup.client.presentation.profiles.PinSetupUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/** A PIN setup over states a spec moves by hand. */
fun fixedPinSetup(
    offer: PinOffer = PinOffer.None,
    state: StateFlow<PinSetupUiState> = MutableStateFlow(PinSetupUiState.Closed),
    onStart: () -> Unit = {},
    onSubmit: (String, String) -> Unit = { _, _ -> },
    onForgotPin: () -> Unit = {},
    onForgotPassword: () -> Unit = {},
    openReset: () -> ForgotPasswordSession = { fixedReset(MutableStateFlow(ForgotPasswordUiState.EnterEmail)) },
    onPasswordReset: () -> Unit = {},
    onBack: () -> Unit = {},
    onClose: () -> Unit = {},
) = PinSetupSession(
    offer = MutableStateFlow(offer),
    state = state,
    onStart = onStart,
    onSubmit = onSubmit,
    onForgotPin = onForgotPin,
    onForgotPassword = onForgotPassword,
    openReset = openReset,
    onPasswordReset = onPasswordReset,
    onBack = onBack,
    onClose = onClose,
)

/** A password reset over states a spec moves by hand. */
fun fixedReset(
    state: StateFlow<ForgotPasswordUiState>,
    requestReset: (String) -> Unit = {},
) = ForgotPasswordSession(
    state = state,
    requestReset = requestReset,
    completeReset = { _, _ -> },
    checkStatus = {},
    retryRequest = {},
    close = {},
)

/** A session over a state that never changes — the shape specs use in place of the graph. */
fun fixedEditProfile(
    state: EditProfileUiState,
    events: Flow<EditProfileEvent> = emptyFlow(),
    onFirstName: (String) -> Unit = {},
    onLastName: (String) -> Unit = {},
    onTagline: (String) -> Unit = {},
    onCurrentPassword: (String) -> Unit = {},
    onNewPassword: (String) -> Unit = {},
    onConfirmPassword: (String) -> Unit = {},
    onPickAvatar: (ByteArray, String, ImageFrame?) -> Unit = { _, _, _ -> },
    onReframeAvatar: (ImageFrame) -> Unit = {},
    onRemoveAvatar: () -> Unit = {},
    onSave: () -> Unit = {},
    pin: PinSetupSession = fixedPinSetup(),
): OpenEditProfile =
    {
        EditProfileSession(
            state = MutableStateFlow(state),
            events = events,
            onFirstName = onFirstName,
            onLastName = onLastName,
            onTagline = onTagline,
            onCurrentPassword = onCurrentPassword,
            onNewPassword = onNewPassword,
            onConfirmPassword = onConfirmPassword,
            onPickAvatar = onPickAvatar,
            onReframeAvatar = onReframeAvatar,
            onRemoveAvatar = onRemoveAvatar,
            onSave = onSave,
            pin = pin,
            close = {},
        )
    }
