package com.calypsan.listenup.client.features.profiles

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import listenup.composeapp.generated.resources.profiles_password_type
import listenup.composeapp.generated.resources.auth_forgot_password
import listenup.composeapp.generated.resources.profiles_password_elsewhere
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.design.LocalDeviceContext
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.ListenUpTextField
import com.calypsan.listenup.client.design.components.NamedAvatar
import com.calypsan.listenup.client.design.components.passwordVisibilityDescription
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.features.devicesignin.RoomOpening
import com.calypsan.listenup.client.presentation.profiles.DeviceScreen
import com.calypsan.listenup.client.presentation.profiles.DeviceScreens
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import com.calypsan.listenup.client.presentation.profiles.PasswordProblem
import com.calypsan.listenup.client.presentation.profiles.PasswordReason
import kotlinx.coroutines.delay
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_continue
import listenup.composeapp.generated.resources.profiles_add_finish_offline
import listenup.composeapp.generated.resources.profiles_add_finish_text
import listenup.composeapp.generated.resources.profiles_add_finish_title
import listenup.composeapp.generated.resources.profiles_add_offline
import listenup.composeapp.generated.resources.profiles_back_to_list
import listenup.composeapp.generated.resources.profiles_back_to_pin
import listenup.composeapp.generated.resources.profiles_checking
import listenup.composeapp.generated.resources.profiles_forgot_offline_text
import listenup.composeapp.generated.resources.profiles_forgot_offline_title
import listenup.composeapp.generated.resources.profiles_locked_offline_do
import listenup.composeapp.generated.resources.profiles_locked_offline_safe
import listenup.composeapp.generated.resources.profiles_locked_offline_text
import listenup.composeapp.generated.resources.profiles_locked_offline_title
import listenup.composeapp.generated.resources.profiles_opening
import listenup.composeapp.generated.resources.profiles_opening_slow
import listenup.composeapp.generated.resources.profiles_opening_unnamed
import listenup.composeapp.generated.resources.profiles_password_failed
import listenup.composeapp.generated.resources.profiles_password_forgot_text
import listenup.composeapp.generated.resources.profiles_password_forgot_title
import listenup.composeapp.generated.resources.profiles_password_label
import listenup.composeapp.generated.resources.profiles_password_locked_text
import listenup.composeapp.generated.resources.profiles_password_locked_title
import listenup.composeapp.generated.resources.profiles_password_no_pin_text
import listenup.composeapp.generated.resources.profiles_password_no_pin_title
import listenup.composeapp.generated.resources.profiles_password_no_server
import listenup.composeapp.generated.resources.profiles_password_too_many
import listenup.composeapp.generated.resources.profiles_password_wrong
import listenup.composeapp.generated.resources.profiles_try_again
import org.jetbrains.compose.resources.stringResource

/**
 * Draws [DeviceScreens]: everything the app shows while nobody's library is open.
 *
 * @param device What to call this device in a sentence: "phone" or "tablet".
 * @param signIn The sign-in screens, for [DeviceScreen.SignIn]. They read the open graph, as [makePin] does.
 * @param resetPassword The screens that reset a forgotten password, for [DeviceScreen.ResetPassword]. They read it too.
 * @param makePin Waits for someone new to make their PIN on another device, for [DeviceScreen.MakePin].
 */
@Composable
fun DeviceScreensHost(
    screens: DeviceScreens,
    device: String,
    signIn: @Composable (DeviceScreen.SignIn) -> Unit,
    resetPassword: @Composable (DeviceScreen.ResetPassword) -> Unit,
    makePin: @Composable (DeviceScreen.MakePin) -> Unit,
) {
    val screen by screens.screen.collectAsStateWithLifecycle()
    val back: () -> Unit = { val _ = screens.back() }
    val people =
        remember(screens) {
            PeopleActions(
                choose = screens::choose,
                add = screens::addSomeone,
                askToRemove = screens::askToRemove,
                yes = screens::answerYes,
                no = screens::answerNo,
                noticeShown = screens::noticeShown,
            )
        }
    // Back from somebody's keypad, a remote's focus is on their face again.
    var focusedId by rememberSaveable { mutableStateOf<String?>(null) }
    when (val now = screen) {
        DeviceScreen.Library -> {
            OpeningScreen(DeviceScreen.Opening())
        }

        is DeviceScreen.Opening -> {
            OpeningScreen(now)
        }

        is DeviceScreen.People -> {
            PeopleScreen(
                state = now,
                device = device,
                actions = people,
                startId = focusedId ?: now.lastId,
                onFocus = { focusedId = it },
            )
        }

        is DeviceScreen.EnterPin -> {
            EnterPinScreen(
                state = now,
                device = device,
                onPin = screens::enterPin,
                onForgot = screens::forgotPin,
                onTryAgain = screens::tryPinAgain,
                onBack = back,
            )
        }

        is DeviceScreen.EnterPassword -> {
            EnterPasswordScreen(
                state = now,
                device = device,
                onPassword = screens::enterPassword,
                onForgotPassword = screens::forgotPassword,
                onBack = back,
            )
        }

        is DeviceScreen.ResetPassword -> {
            resetPassword(now)
        }

        is DeviceScreen.SignIn -> {
            signIn(now)
        }

        is DeviceScreen.FinishSignIn -> {
            FinishSignInScreen(now, screens::signedIn, back)
        }

        is DeviceScreen.MakePin -> {
            makePin(now)
        }

        is DeviceScreen.ChoosePin -> {
            ChoosePinScreen(
                state = now,
                device = device,
                onPin = screens::choosePin,
                onKeepAdding = screens::keepAdding,
                onStopAdding = screens::stopAdding,
                onBack = back,
            )
        }
    }
}

/** How long a library may take to open before anything but the face shows, and before it is called slow. */
private const val SAYS_OPENING_AFTER_MS = 1_000L
private const val SAYS_SLOW_AFTER_MS = 3_000L

@Composable
internal fun OpeningScreen(state: DeviceScreen.Opening) {
    var isSlow by remember(state.face) { mutableStateOf(false) }
    var saysOpening by remember(state.face) { mutableStateOf(false) }
    LaunchedEffect(state.face) {
        delay(SAYS_OPENING_AFTER_MS)
        saysOpening = true
        delay(SAYS_SLOW_AFTER_MS)
        isSlow = true
    }
    val face = state.face
    if (face != null && LocalDeviceContext.current.isLeanback) {
        RoomOpening(face, saysOpening)
    } else {
        OpeningFace(face, saysOpening, isSlow)
    }
}

@Composable
private fun OpeningFace(
    face: ProfileFace?,
    saysOpening: Boolean,
    isSlow: Boolean,
) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier.padding(Spacing.xl).semantics { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.lg),
            ) {
                if (face != null) {
                    NamedAvatar(face.userId, face.name)
                    Text(face.name, style = MaterialTheme.typography.headlineSmall)
                }
                if (saysOpening) {
                    ListenUpLoadingIndicator()
                    if (face != null) {
                        Text(
                            if (face.firstName.isBlank()) {
                                stringResource(Res.string.profiles_opening_unnamed)
                            } else {
                                stringResource(Res.string.profiles_opening, face.firstName)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
                if (isSlow) {
                    Text(
                        text = stringResource(Res.string.profiles_opening_slow),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** The account password, which only the server can check. */
@Composable
internal fun EnterPasswordScreen(
    state: DeviceScreen.EnterPassword,
    device: String,
    onPassword: (String) -> Unit,
    onForgotPassword: () -> Unit,
    onBack: () -> Unit,
) {
    val name = state.face.firstName
    if (!state.isOnline) {
        OfflineScreen(state, device, onBack)
        return
    }
    ProfileMessage(
        face = state.face,
        title =
            when (state.reason) {
                PasswordReason.FORGOT_PIN -> stringResource(Res.string.profiles_password_forgot_title)
                PasswordReason.TOO_MANY_TRIES -> stringResource(Res.string.profiles_password_locked_title)
                PasswordReason.NO_PIN_YET -> stringResource(Res.string.profiles_password_no_pin_title, name)
            },
        texts =
            listOfNotNull(
                when (state.reason) {
                    PasswordReason.FORGOT_PIN -> {
                        stringResource(Res.string.profiles_password_forgot_text, name)
                    }

                    PasswordReason.TOO_MANY_TRIES -> {
                        stringResource(Res.string.profiles_password_locked_text, name)
                    }

                    PasswordReason.NO_PIN_YET -> {
                        stringResource(Res.string.profiles_password_no_pin_text, name, device)
                    }
                },
                stringResource(Res.string.profiles_password_elsewhere)
                    .takeIf { state.reason != PasswordReason.NO_PIN_YET },
            ),
        onBack = onBack,
    ) {
        PasswordForm(
            label = stringResource(Res.string.profiles_password_label),
            problem = state.problem,
            isBusy = state.isChecking,
            onPassword = onPassword,
            onForgotPassword = onForgotPassword,
        )
    }
}

/** One password field and Continue, and a way on for whoever has forgotten it. */
@Composable
internal fun PasswordForm(
    label: String,
    problem: PasswordProblem?,
    isBusy: Boolean,
    onPassword: (String) -> Unit,
    onForgotPassword: () -> Unit,
) {
    // Never saved: a secret must not reach the saved-instance Bundle.
    val password = remember { TextFieldState() }
    var isVisible by remember { mutableStateOf(false) }
    val isRoom = LocalDeviceContext.current.isLeanback
    var isTyping by remember { mutableStateOf(!isRoom) }
    if (!isTyping) {
        // A keyboard over half the screen only comes when it is asked for.
        MainButton(stringResource(Res.string.profiles_password_type), onClick = { isTyping = true })
        QuietButton(stringResource(Res.string.auth_forgot_password), onForgotPassword)
        return
    }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (isRoom) field.requestFocus() }
    val submit = { if (!isBusy && password.text.isNotEmpty()) onPassword(password.text.toString()) }
    ListenUpTextField(
        state = password,
        label = label,
        modifier = Modifier.focusRequester(field),
        enabled = !isBusy,
        isError = problem != null,
        supportingText = problem?.let { passwordProblemText(it) },
        leadingIcon = ListenUpIcons.Lock,
        trailingIcon = if (isVisible) ListenUpIcons.VisibilityOff else ListenUpIcons.Visibility,
        onTrailingClick = { isVisible = !isVisible },
        trailingIconContentDescription = passwordVisibilityDescription(isVisible),
        obfuscation = if (isVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        onKeyboardAction = submit,
    )
    MainButton(
        text = stringResource(if (isBusy) Res.string.profiles_checking else Res.string.common_continue),
        onClick = submit,
        isBusy = isBusy,
        takesFocus = false,
    )
    QuietButton(
        text = stringResource(Res.string.auth_forgot_password),
        onClick = onForgotPassword,
        modifier = Modifier.fillMaxWidth(),
        enabled = !isBusy,
    )
}

@Composable
private fun passwordProblemText(problem: PasswordProblem): String =
    stringResource(
        when (problem) {
            PasswordProblem.WRONG -> Res.string.profiles_password_wrong
            PasswordProblem.TOO_MANY_TRIES -> Res.string.profiles_password_too_many
            PasswordProblem.NO_SERVER -> Res.string.profiles_password_no_server
            PasswordProblem.OTHER -> Res.string.profiles_password_failed
        },
    )

/** Only the server knows the password, and it can't be asked. The form comes back by itself once it can. */
@Composable
private fun OfflineScreen(
    state: DeviceScreen.EnterPassword,
    device: String,
    onBack: () -> Unit,
) {
    val name = state.face.firstName
    val isForgotten = state.reason == PasswordReason.FORGOT_PIN
    ProfileMessage(
        face = state.face,
        title =
            when (state.reason) {
                PasswordReason.FORGOT_PIN -> stringResource(Res.string.profiles_forgot_offline_title)
                PasswordReason.TOO_MANY_TRIES -> stringResource(Res.string.profiles_locked_offline_title, name)
                PasswordReason.NO_PIN_YET -> stringResource(Res.string.profiles_password_no_pin_title, name)
            },
        texts =
            when (state.reason) {
                PasswordReason.FORGOT_PIN -> {
                    [stringResource(Res.string.profiles_forgot_offline_text, device)]
                }

                PasswordReason.TOO_MANY_TRIES -> {
                    [
                        stringResource(Res.string.profiles_locked_offline_text, name, device),
                        stringResource(Res.string.profiles_locked_offline_do, device),
                    ] +
                        listOfNotNull(
                            stringResource(Res.string.profiles_locked_offline_safe, name, device)
                                .takeIf { LocalDeviceContext.current.supportsDownloads },
                        )
                }

                PasswordReason.NO_PIN_YET -> {
                    [stringResource(Res.string.profiles_add_offline)]
                }
            },
        onBack = onBack,
    ) {
        MainButton(
            text =
                stringResource(if (isForgotten) Res.string.profiles_back_to_pin else Res.string.profiles_back_to_list),
            onClick = onBack,
        )
    }
}

@Composable
internal fun FinishSignInScreen(
    state: DeviceScreen.FinishSignIn,
    onTryAgain: () -> Unit,
    onBack: () -> Unit,
) {
    if (state.isChecking) {
        OpeningScreen(DeviceScreen.Opening())
        return
    }
    ProfileMessage(
        title = stringResource(Res.string.profiles_add_finish_title),
        texts =
            [
                stringResource(
                    if (state.isOffline) Res.string.profiles_add_finish_offline else Res.string.profiles_add_finish_text,
                ),
            ],
        onBack = onBack,
    ) {
        MainButton(stringResource(Res.string.profiles_try_again), onClick = onTryAgain)
        QuietButton(stringResource(Res.string.profiles_back_to_list), onBack, Modifier.fillMaxWidth())
    }
}
