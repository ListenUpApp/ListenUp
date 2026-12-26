package com.calypsan.listenup.client.features.profiles

import com.calypsan.listenup.client.features.auth.ResetPasswordScreen
import com.calypsan.listenup.client.presentation.auth.ForgotPasswordViewModel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.design.components.AvatarSize
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.NamedAvatar
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.presentation.profiles.PasswordReason
import com.calypsan.listenup.client.presentation.profiles.PinGoal
import com.calypsan.listenup.client.presentation.profiles.PinProblem
import com.calypsan.listenup.client.presentation.profiles.PinSetupUiState
import com.calypsan.listenup.client.presentation.profiles.PinSetupViewModel
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_back
import listenup.composeapp.generated.resources.profiles_add_first_label
import listenup.composeapp.generated.resources.profiles_add_first_text
import listenup.composeapp.generated.resources.profiles_add_first_title
import listenup.composeapp.generated.resources.profiles_add_handover_go
import listenup.composeapp.generated.resources.profiles_add_handover_text
import listenup.composeapp.generated.resources.profiles_add_handover_title
import listenup.composeapp.generated.resources.profiles_add_offline
import listenup.composeapp.generated.resources.profiles_add_step_new_person
import listenup.composeapp.generated.resources.profiles_add_step_signs_in
import listenup.composeapp.generated.resources.profiles_add_step_you
import listenup.composeapp.generated.resources.profiles_new_pin_again_text
import listenup.composeapp.generated.resources.profiles_new_pin_again_title
import listenup.composeapp.generated.resources.profiles_new_pin_text
import listenup.composeapp.generated.resources.profiles_new_pin_title
import listenup.composeapp.generated.resources.profiles_not_now
import listenup.composeapp.generated.resources.profiles_password_forgot_text
import listenup.composeapp.generated.resources.profiles_password_forgot_title
import listenup.composeapp.generated.resources.profiles_password_label
import listenup.composeapp.generated.resources.profiles_password_locked_text
import listenup.composeapp.generated.resources.profiles_password_locked_title
import listenup.composeapp.generated.resources.profiles_pin_add_offline
import listenup.composeapp.generated.resources.profiles_pin_cant_check_text
import listenup.composeapp.generated.resources.profiles_pin_cant_check_title
import listenup.composeapp.generated.resources.profiles_pin_change_offline
import listenup.composeapp.generated.resources.profiles_pin_current_text
import listenup.composeapp.generated.resources.profiles_pin_current_title
import listenup.composeapp.generated.resources.profiles_pin_current_wrong
import listenup.composeapp.generated.resources.profiles_pin_current_wrong_last
import listenup.composeapp.generated.resources.profiles_pin_forgot
import listenup.composeapp.generated.resources.profiles_pin_setup_text
import listenup.composeapp.generated.resources.profiles_pin_setup_title
import org.jetbrains.compose.resources.stringResource

/** How someone's PIN setup came to an end. */
enum class PinSetupEnd {
    /** They went back. */
    LEFT,
    ADDED,
    CHANGED,

    /** They have a PIN, and the device goes to the person who is joining. */
    READY_TO_ADD,
}

/**
 * Adds or changes the PIN of whoever's library is open, one short step at a time.
 *
 * @param face Who they are.
 * @param device What to call this device in a sentence: "phone" or "tablet".
 * @param resetPassword The view model behind the screens that reset a forgotten password. Asked for once they show.
 */
@Composable
fun PinSetupScreen(
    goal: PinGoal,
    face: ProfileFace,
    device: String,
    viewModel: PinSetupViewModel,
    resetPassword: @Composable () -> ForgotPasswordViewModel,
    onEnd: (PinSetupEnd) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentOnEnd by rememberUpdatedState(onEnd)
    LaunchedEffect(viewModel, goal) {
        viewModel.start(goal)
        viewModel.state.collect { now -> now.end()?.let { currentOnEnd(it) } }
    }
    PlatformBackHandler(enabled = true, onBack = viewModel::back)

    when (val now = state) {
        is PinSetupUiState.EnterPassword -> {
            PasswordStep(
                state = now,
                face = face,
                device = device,
                onPassword = viewModel::enterPassword,
                onForgotPassword = viewModel::forgotPassword,
                onBack = viewModel::back,
            )
        }

        is PinSetupUiState.ResetPassword -> {
            ResetPasswordScreen(
                viewModel = resetPassword(),
                email = now.email,
                onReset = viewModel::passwordReset,
                onBack = viewModel::back,
            )
        }

        is PinSetupUiState.EnterCurrentPin -> {
            CurrentPinStep(now, device, viewModel)
        }

        is PinSetupUiState.ChoosePin -> {
            NewPinStep(now, viewModel::choosePin, viewModel::back)
        }

        PinSetupUiState.HandOver -> {
            HandOverStep(face = face, device = device, onGo = viewModel::handOver, onNotNow = viewModel::back)
        }

        PinSetupUiState.Closed, PinSetupUiState.Starting, PinSetupUiState.ReadyToAdd, is PinSetupUiState.Saved -> {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Box(contentAlignment = Alignment.Center) { ListenUpLoadingIndicator() }
            }
        }
    }
}

private fun PinSetupUiState.end(): PinSetupEnd? =
    when (this) {
        PinSetupUiState.Closed -> PinSetupEnd.LEFT

        PinSetupUiState.ReadyToAdd -> PinSetupEnd.READY_TO_ADD

        is PinSetupUiState.Saved -> if (isNew) PinSetupEnd.ADDED else PinSetupEnd.CHANGED

        PinSetupUiState.Starting, PinSetupUiState.HandOver, is PinSetupUiState.EnterPassword,
        is PinSetupUiState.ResetPassword, is PinSetupUiState.EnterCurrentPin, is PinSetupUiState.ChoosePin,
        -> null
    }

@Composable
private fun PasswordStep(
    state: PinSetupUiState.EnterPassword,
    face: ProfileFace,
    device: String,
    onPassword: (String) -> Unit,
    onForgotPassword: () -> Unit,
    onBack: () -> Unit,
) {
    val name = face.firstName
    val isAdding = state.goal == PinGoal.ADD_SOMEONE
    val isFirst = state.reason == PasswordReason.NO_PIN_YET
    val turn: @Composable () -> Unit = { WhoseTurn(face) }
    ProfileMessage(
        title =
            when (state.reason) {
                PasswordReason.FORGOT_PIN -> {
                    stringResource(Res.string.profiles_password_forgot_title)
                }

                PasswordReason.TOO_MANY_TRIES -> {
                    stringResource(Res.string.profiles_password_locked_title)
                }

                PasswordReason.NO_PIN_YET -> {
                    if (isAdding) {
                        stringResource(Res.string.profiles_add_first_title, name)
                    } else {
                        stringResource(Res.string.profiles_pin_setup_title)
                    }
                }
            },
        texts =
            [
                when (state.reason) {
                    PasswordReason.FORGOT_PIN -> {
                        stringResource(Res.string.profiles_password_forgot_text, name)
                    }

                    PasswordReason.TOO_MANY_TRIES -> {
                        stringResource(Res.string.profiles_password_locked_text, name)
                    }

                    PasswordReason.NO_PIN_YET -> {
                        stringResource(
                            if (isAdding) Res.string.profiles_add_first_text else Res.string.profiles_pin_setup_text,
                            device,
                        )
                    }
                },
            ],
        onBack = onBack,
        header = if (isAdding && isFirst) turn else null,
    ) {
        if (state.isOnline) {
            PasswordForm(
                label =
                    if (isAdding) {
                        stringResource(Res.string.profiles_add_first_label, name)
                    } else {
                        stringResource(Res.string.profiles_password_label)
                    },
                problem = state.problem,
                isBusy = state.isSaving,
                onPassword = onPassword,
                onForgotPassword = onForgotPassword,
            )
        } else {
            PinProblemText(
                stringResource(
                    when {
                        isAdding -> Res.string.profiles_add_offline
                        isFirst -> Res.string.profiles_pin_add_offline
                        else -> Res.string.profiles_pin_change_offline
                    },
                ),
            )
        }
    }
}

@Composable
private fun CurrentPinStep(
    state: PinSetupUiState.EnterCurrentPin,
    device: String,
    viewModel: PinSetupViewModel,
) {
    val problem = state.problem
    if (problem == PinProblem.CantCheck) {
        ProfileMessage(
            title = stringResource(Res.string.profiles_pin_cant_check_title),
            texts = [stringResource(Res.string.profiles_pin_cant_check_text, device)],
            onBack = viewModel::back,
        ) { ListenUpButton(stringResource(Res.string.common_back), onClick = viewModel::back) }
        return
    }
    PinScreen(
        step = PinSetupUiState.EnterCurrentPin::class,
        problem = problem,
        problemText =
            when {
                !state.isOnline -> stringResource(Res.string.profiles_pin_change_offline)
                problem is PinProblem.Wrong -> wrongCurrentPinText(problem.triesLeft)
                else -> null
            },
        isBusy = state.isChecking,
        onPin = viewModel::enterCurrentPin,
        onBack = viewModel::back,
        footer = {
            QuietButton(
                stringResource(Res.string.profiles_pin_forgot),
                viewModel::forgotPin,
                enabled = !state.isChecking,
            )
        },
    ) { onColor ->
        PinTitle(
            stringResource(Res.string.profiles_pin_current_title),
            stringResource(Res.string.profiles_pin_current_text),
            onColor,
        )
    }
}

@Composable
private fun wrongCurrentPinText(triesLeft: Int) =
    if (triesLeft > 1) {
        stringResource(Res.string.profiles_pin_current_wrong, triesLeft)
    } else {
        stringResource(Res.string.profiles_pin_current_wrong_last)
    }

@Composable
private fun NewPinStep(
    state: PinSetupUiState.ChoosePin,
    onPin: (String) -> Unit,
    onBack: () -> Unit,
) {
    PinScreen(
        step = state.isSecondTime,
        problem = state.problem,
        problemText = state.problem?.let { newPinProblemText(it) },
        isBusy = state.isSaving,
        onPin = onPin,
        onBack = onBack,
    ) { onColor ->
        PinTitle(
            stringResource(
                if (state.isSecondTime) Res.string.profiles_new_pin_again_title else Res.string.profiles_new_pin_title,
            ),
            stringResource(
                if (state.isSecondTime) Res.string.profiles_new_pin_again_text else Res.string.profiles_new_pin_text,
            ),
            onColor,
        )
    }
}

@Composable
private fun HandOverStep(
    face: ProfileFace,
    device: String,
    onGo: () -> Unit,
    onNotNow: () -> Unit,
) {
    ProfileMessage(
        title = stringResource(Res.string.profiles_add_handover_title, device),
        texts = [stringResource(Res.string.profiles_add_handover_text)],
        onBack = onNotNow,
        header = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NamedAvatar(face.userId, face.name, size = AvatarSize.Tile)
                Icon(ListenUpIcons.ArrowForward, contentDescription = null)
                NewPersonFace()
            }
        },
    ) {
        ListenUpButton(stringResource(Res.string.profiles_add_handover_go), onClick = onGo)
        QuietButton(stringResource(Res.string.profiles_not_now), onNotNow, Modifier.fillMaxWidth())
    }
}

/** The two people an add takes, and whose turn it is. Steps come and go, so it names people instead of numbers. */
@Composable
private fun WhoseTurn(face: ProfileFace) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Turn(face.firstName, stringResource(Res.string.profiles_add_step_you)) {
            NamedAvatar(face.userId, face.name, size = AvatarSize.Tile)
        }
        HorizontalDivider(Modifier.width(48.dp))
        Turn(
            stringResource(Res.string.profiles_add_step_new_person),
            stringResource(Res.string.profiles_add_step_signs_in),
        ) { NewPersonFace() }
    }
}

@Composable
private fun Turn(
    name: String,
    does: String,
    face: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.width(120.dp).semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        face()
        Spacer(Modifier.height(Spacing.xs))
        Text(name, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        Text(
            text = does,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun NewPersonFace() {
    Surface(
        modifier = Modifier.size(AvatarSize.Tile.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(ListenUpIcons.Person, contentDescription = null) }
    }
}
