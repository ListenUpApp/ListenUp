package com.calypsan.listenup.web.features.profile

import com.calypsan.listenup.api.dto.image.ImageFrame
import com.calypsan.listenup.web.nav.RouteSession
import androidx.lifecycle.ViewModelStore
import com.calypsan.listenup.client.presentation.profile.EditProfileEvent
import com.calypsan.listenup.client.presentation.profile.EditProfileUiState
import com.calypsan.listenup.client.presentation.profile.EditProfileViewModel
import com.calypsan.listenup.client.presentation.profiles.PinGoal
import com.calypsan.listenup.client.presentation.profiles.PinOffer
import com.calypsan.listenup.client.presentation.profiles.PinSetupUiState
import com.calypsan.listenup.client.presentation.profiles.PinSetupViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import org.koin.core.Koin

/**
 * An open Edit Profile form: the state to render, every change it accepts, and the teardown.
 *
 * One callback per setter rather than a single event sink, because the shared
 * [EditProfileViewModel] exposes setters — a web-only event type wrapping them would be a second
 * vocabulary for the same six fields, and the translation between the two is exactly where a
 * mis-wired field goes unnoticed.
 */
class EditProfileSession(
    val state: StateFlow<EditProfileUiState>,
    val events: Flow<EditProfileEvent>,
    val onFirstName: (String) -> Unit,
    val onLastName: (String) -> Unit,
    val onTagline: (String) -> Unit,
    val onCurrentPassword: (String) -> Unit,
    val onNewPassword: (String) -> Unit,
    val onConfirmPassword: (String) -> Unit,
    val onPickAvatar: (ByteArray, String, ImageFrame?) -> Unit,
    val onReframeAvatar: (ImageFrame) -> Unit,
    val onRemoveAvatar: () -> Unit,
    val onSave: () -> Unit,
    val pin: PinSetupSession,
    override val close: () -> Unit,
) : RouteSession

/** Adding or changing your PIN, from the same page: whether there is anything to offer, and the dialog's state. */
class PinSetupSession(
    val offer: StateFlow<PinOffer>,
    val state: StateFlow<PinSetupUiState>,
    val onStart: () -> Unit,
    /** The password or current PIN, whichever is asked for, and the new PIN. */
    val onSubmit: (String, String) -> Unit,
    val onForgotPin: () -> Unit,
    val onClose: () -> Unit,
)

/** How the form gets its state. Production resolves the real ViewModel; specs hand over a state. */
typealias OpenEditProfile = () -> EditProfileSession

/**
 * The production source: the shared [EditProfileViewModel], over whoever is signed in.
 *
 * Takes no user id, and that is the point — the ViewModel reads `observeCurrentUser()`, so the form
 * always edits the person holding the session and cannot be pointed at anyone else. The route's own
 * guard covers the other half: a URL naming somebody else must not reach this at all.
 */
fun graphEditProfile(koin: Koin): OpenEditProfile =
    {
        val viewModel = koin.get<EditProfileViewModel>()
        val pin = koin.get<PinSetupViewModel>()
        val store =
            ViewModelStore().apply {
                put("edit-profile", viewModel)
                put("pin-setup", pin)
            }
        EditProfileSession(
            state = viewModel.state,
            events = viewModel.events,
            onFirstName = viewModel::setFirstName,
            onLastName = viewModel::setLastName,
            onTagline = viewModel::setTagline,
            onCurrentPassword = viewModel::setCurrentPassword,
            onNewPassword = viewModel::setNewPassword,
            onConfirmPassword = viewModel::setConfirmPassword,
            onPickAvatar = viewModel::stageAvatarUpload,
            onReframeAvatar = viewModel::stageAvatarReframe,
            onRemoveAvatar = viewModel::stageAvatarRevert,
            onSave = viewModel::save,
            pin =
                PinSetupSession(
                    offer = pin.offer,
                    state = pin.state,
                    onStart = { pin.start(PinGoal.OWN_PIN) },
                    onSubmit = pin::submit,
                    onForgotPin = pin::forgotPin,
                    onClose = pin::close,
                ),
            close = store::clear,
        )
    }
