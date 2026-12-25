package com.calypsan.listenup.client.features.devicesignin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.ForwardEdits
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicatorSmall
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.isLargeFontScale
import com.calypsan.listenup.client.features.auth.components.CODE_LENGTH
import com.calypsan.listenup.client.features.auth.components.CodeBoxes
import com.calypsan.listenup.client.features.profiles.PinProblemText
import com.calypsan.listenup.client.presentation.auth.ApproveDeviceUiState
import com.calypsan.listenup.client.presentation.auth.DeviceCodeProblem
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_try_again
import listenup.composeapp.generated.resources.device_sign_in_checking
import listenup.composeapp.generated.resources.device_sign_in_code_expired
import listenup.composeapp.generated.resources.device_sign_in_code_wrong
import listenup.composeapp.generated.resources.device_sign_in_type_new_text
import listenup.composeapp.generated.resources.device_sign_in_type_text
import listenup.composeapp.generated.resources.device_sign_in_type_text_short
import listenup.composeapp.generated.resources.device_sign_in_type_title
import org.jetbrains.compose.resources.stringResource

/**
 * Typing the code another device shows. Its last letter sends it, so there is no button to press. What was typed stays
 * when it turns out wrong, and any change to it takes the problem away.
 */
@Composable
internal fun ColumnScope.EnterCodeContent(
    state: ApproveDeviceUiState.EnterCode,
    onCode: (String) -> Unit,
) {
    val code = rememberTextFieldState()
    code.ForwardEdits { typed -> if (typed.length == CODE_LENGTH) onCode(typed) }

    val typed = code.text.toString()
    // What was typed when the problem was found, for the problem to go with it.
    val refused = remember(state) { code.text.toString() }
    val problem = state.problem.takeIf { typed == refused }
    val canTryAgain = problem != null && problem.isAboutAsking && typed.length == CODE_LENGTH

    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(canTryAgain) { if (canTryAgain) keyboard?.hide() }

    SheetTitle(stringResource(Res.string.device_sign_in_type_title))
    SupportingText(
        stringResource(
            when {
                state.problem == DeviceCodeProblem.EXPIRED -> Res.string.device_sign_in_type_new_text
                isLargeFontScale() -> Res.string.device_sign_in_type_text_short
                else -> Res.string.device_sign_in_type_text
            },
        ),
    )
    CodeBoxes(
        state = code,
        isError = problem == DeviceCodeProblem.NOT_VALID,
        isResting = state.isChecking,
        imeAction = ImeAction.Done,
        modifier = Modifier.focusRequester(focus),
    )
    // Held open, so that the cells stay where they are when there is something to say.
    Box(Modifier.fillMaxWidth().heightIn(min = MESSAGE_HEIGHT), contentAlignment = Alignment.TopCenter) {
        when {
            state.isChecking -> {
                Row(
                    modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    ListenUpLoadingIndicatorSmall()
                    Text(
                        stringResource(Res.string.device_sign_in_checking),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }

            problem != null -> {
                PinProblemText(
                    text =
                        stringResource(
                            when (problem) {
                                DeviceCodeProblem.NOT_VALID -> Res.string.device_sign_in_code_wrong

                                DeviceCodeProblem.EXPIRED -> Res.string.device_sign_in_code_expired

                                DeviceCodeProblem.TOO_MANY_TRIES, DeviceCodeProblem.NO_SERVER, DeviceCodeProblem.OTHER,
                                -> problem.text()
                            },
                        ),
                    icon = problem.icon(),
                )
            }
        }
    }
    if (canTryAgain) {
        AnswerButton(
            text = stringResource(Res.string.common_try_again),
            onClick = { onCode(code.text.toString()) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Whether the code itself may be fine, so that sending it again can help. */
private val DeviceCodeProblem.isAboutAsking: Boolean
    get() = this != DeviceCodeProblem.NOT_VALID && this != DeviceCodeProblem.EXPIRED

private val MESSAGE_HEIGHT = 48.dp
