package com.calypsan.listenup.client.features.devicesignin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.design.components.AdaptiveSheet
import com.calypsan.listenup.client.design.components.AvatarSize
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicatorSmall
import com.calypsan.listenup.client.design.components.NamedAvatar
import com.calypsan.listenup.client.design.components.SheetPresentation
import com.calypsan.listenup.client.design.components.TonalIconTile
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.DisplayFontFamily
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.features.profiles.PinProblemText
import com.calypsan.listenup.client.features.settings.deviceVisualFor
import com.calypsan.listenup.client.presentation.auth.ApproveDeviceUiState
import com.calypsan.listenup.client.presentation.auth.DeviceCodeProblem
import com.calypsan.listenup.client.presentation.auth.DeviceToApprove
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_close
import listenup.composeapp.generated.resources.common_try_again
import listenup.composeapp.generated.resources.device_sign_in_approve
import listenup.composeapp.generated.resources.device_sign_in_approving
import listenup.composeapp.generated.resources.device_sign_in_checking
import listenup.composeapp.generated.resources.device_sign_in_code_on_screen
import listenup.composeapp.generated.resources.device_sign_in_decline
import listenup.composeapp.generated.resources.device_sign_in_failed
import listenup.composeapp.generated.resources.device_sign_in_failed_title
import listenup.composeapp.generated.resources.device_sign_in_no_name
import listenup.composeapp.generated.resources.device_sign_in_no_server
import listenup.composeapp.generated.resources.device_sign_in_no_server_title
import listenup.composeapp.generated.resources.device_sign_in_other_do
import listenup.composeapp.generated.resources.device_sign_in_other_do_unnamed
import listenup.composeapp.generated.resources.device_sign_in_other_text
import listenup.composeapp.generated.resources.device_sign_in_other_text_unnamed
import listenup.composeapp.generated.resources.device_sign_in_other_title
import listenup.composeapp.generated.resources.device_sign_in_other_title_unnamed
import listenup.composeapp.generated.resources.device_sign_in_pin_make
import listenup.composeapp.generated.resources.device_sign_in_pin_text
import listenup.composeapp.generated.resources.device_sign_in_pin_text_unknown
import listenup.composeapp.generated.resources.device_sign_in_pin_title
import listenup.composeapp.generated.resources.device_sign_in_question
import listenup.composeapp.generated.resources.device_sign_in_question_unknown
import listenup.composeapp.generated.resources.device_sign_in_question_unnamed
import listenup.composeapp.generated.resources.device_sign_in_server
import listenup.composeapp.generated.resources.device_sign_in_too_many
import listenup.composeapp.generated.resources.device_sign_in_too_many_text
import listenup.composeapp.generated.resources.device_sign_in_too_many_title
import listenup.composeapp.generated.resources.device_sign_in_unknown_device
import listenup.composeapp.generated.resources.device_sign_in_warning
import listenup.composeapp.generated.resources.profiles_not_now
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the sheet asks for. Closing it answers nothing: only [decline] tells the other device no. */
internal data class ApproveDeviceActions(
    val enterCode: (String) -> Unit = {},
    val retry: () -> Unit = {},
    val approve: () -> Unit = {},
    val decline: () -> Unit = {},
    val makePin: () -> Unit = {},
    val close: () -> Unit = {},
)

/**
 * Signing another device in from this one: its code, when that is typed, and then whether to.
 *
 * @param thisDevice What to call this device in a sentence: "phone" or "tablet".
 */
@Composable
internal fun ApproveDeviceSheet(
    state: ApproveDeviceUiState,
    thisDevice: String,
    actions: ApproveDeviceActions,
) {
    AdaptiveSheet(title = null, onDismiss = actions.close) { presentation ->
        Column(
            modifier = Modifier.fillMaxWidth().imePadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            when (state) {
                is ApproveDeviceUiState.EnterCode -> {
                    EnterCodeContent(state, actions.enterCode)
                }

                is ApproveDeviceUiState.LookingUp -> {
                    LookingUpContent(state.problem, presentation, actions)
                }

                is ApproveDeviceUiState.Asking -> {
                    QuestionContent(state, presentation, actions)
                }

                is ApproveDeviceUiState.PinNeeded -> {
                    PinNeededContent(state, presentation, actions)
                }

                is ApproveDeviceUiState.OtherServer -> {
                    OtherServerContent(state, thisDevice, actions.close)
                }

                // Over: whoever shows this sheet closes it and says so.
                is ApproveDeviceUiState.Approved, ApproveDeviceUiState.Declined -> {}
            }
        }
    }
}

@Composable
private fun ColumnScope.LookingUpContent(
    problem: DeviceCodeProblem?,
    presentation: SheetPresentation,
    actions: ApproveDeviceActions,
) {
    if (problem == null) {
        Box(
            // About as tall as the question, which then arrives without a jump.
            modifier = Modifier.fillMaxWidth().heightIn(min = QUESTION_HEIGHT),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.lg),
            ) {
                ListenUpLoadingIndicator()
                Text(stringResource(Res.string.device_sign_in_checking), style = MaterialTheme.typography.bodyLarge)
            }
        }
        return
    }
    TonalIconTile(icon = problem.icon(), size = 64.dp)
    SheetTitle(stringResource(problem.title()))
    SupportingText(
        stringResource(
            if (problem ==
                DeviceCodeProblem.TOO_MANY_TRIES
            ) {
                Res.string.device_sign_in_too_many_text
            } else {
                problem.text()
            },
        ),
    )
    Answers(
        presentation = presentation,
        yes = { AnswerButton(stringResource(Res.string.common_try_again), actions.retry, it) },
        no = { TonalAnswerButton(stringResource(Res.string.common_close), actions.close, it) },
    )
}

@Composable
private fun ColumnScope.QuestionContent(
    state: ApproveDeviceUiState.Asking,
    presentation: SheetPresentation,
    actions: ApproveDeviceActions,
) {
    NamedAvatar(state.personId, state.personName, size = AvatarSize.Tile)
    SheetTitle(state.device.question(state.firstName))
    DeviceCard(state)
    Text(
        text = stringResource(Res.string.device_sign_in_warning),
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
    )
    state.problem?.let { problem ->
        PinProblemText(
            text = stringResource(problem.text()),
            icon = if (problem == DeviceCodeProblem.TOO_MANY_TRIES) problem.icon() else ListenUpIcons.ErrorOutline,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Answers(
        presentation = presentation,
        yes = { place ->
            AnswerButton(
                text =
                    stringResource(
                        if (state.isAnswering) Res.string.device_sign_in_approving else Res.string.device_sign_in_approve,
                    ),
                onClick = actions.approve,
                modifier = place,
                isBusy = state.isAnswering,
            )
        },
        no = { place ->
            TonalAnswerButton(
                text = stringResource(Res.string.device_sign_in_decline),
                onClick = actions.decline,
                modifier = place,
                isEnabled = !state.isAnswering,
            )
        },
    )
}

@Composable
private fun DeviceToApprove.question(person: String): String {
    val named = name
    val kind = unnamedAs
    return when {
        named != null -> stringResource(Res.string.device_sign_in_question, named, person)
        kind != null -> stringResource(Res.string.device_sign_in_question_unnamed, kind, person)
        else -> stringResource(Res.string.device_sign_in_question_unknown, person)
    }
}

/** The device as it describes itself, and what to compare with its screen. */
@Composable
private fun DeviceCard(state: ApproveDeviceUiState.Asking) {
    val device = state.device
    val visual = deviceVisualFor(device.glyph)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(modifier = Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                TonalIconTile(icon = visual.icon, tone = visual.color.current)
                Column {
                    Text(
                        text = device.name ?: device.kind ?: stringResource(Res.string.device_sign_in_unknown_device),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    val under =
                        if (device.name == null) stringResource(Res.string.device_sign_in_no_name) else device.kind
                    under?.let { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            state.serverName?.let { server ->
                Fact(stringResource(Res.string.device_sign_in_server)) {
                    Text(server, style = MaterialTheme.typography.titleSmall)
                }
            }
            Fact(stringResource(Res.string.device_sign_in_code_on_screen)) {
                Text(
                    text = state.code,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp,
                    softWrap = false,
                )
            }
        }
    }
}

/** A label and its value on one line, or on two where they don't fit. */
@Composable
private fun Fact(
    label: String,
    value: @Composable () -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = Spacing.md),
        )
        value()
    }
}

@Composable
private fun ColumnScope.PinNeededContent(
    state: ApproveDeviceUiState.PinNeeded,
    presentation: SheetPresentation,
    actions: ApproveDeviceActions,
) {
    NamedAvatar(state.personId, state.personName, size = AvatarSize.Tile)
    SheetTitle(stringResource(Res.string.device_sign_in_pin_title))
    SupportingText(
        state.device.name?.let { stringResource(Res.string.device_sign_in_pin_text, it) }
            ?: stringResource(Res.string.device_sign_in_pin_text_unknown),
    )
    Answers(
        presentation = presentation,
        yes = { AnswerButton(stringResource(Res.string.device_sign_in_pin_make), actions.makePin, it) },
        no = { TonalAnswerButton(stringResource(Res.string.profiles_not_now), actions.close, it) },
    )
}

@Composable
private fun ColumnScope.OtherServerContent(
    state: ApproveDeviceUiState.OtherServer,
    thisDevice: String,
    onClose: () -> Unit,
) {
    val theirs = state.theirs
    TonalIconTile(icon = ListenUpIcons.Dns, size = 64.dp)
    SheetTitle(
        theirs?.let { stringResource(Res.string.device_sign_in_other_title, it) }
            ?: stringResource(Res.string.device_sign_in_other_title_unnamed),
    )
    SupportingText(
        state.ours?.let { stringResource(Res.string.device_sign_in_other_text, it, thisDevice) }
            ?: stringResource(Res.string.device_sign_in_other_text_unnamed, thisDevice),
    )
    SupportingText(
        theirs?.let { stringResource(Res.string.device_sign_in_other_do, it) }
            ?: stringResource(Res.string.device_sign_in_other_do_unnamed),
    )
    TonalAnswerButton(stringResource(Res.string.common_close), onClose, Modifier.fillMaxWidth())
}

@Composable
internal fun SheetTitle(text: String) {
    Text(
        text = text,
        style =
            MaterialTheme.typography.headlineSmall.copy(
                fontFamily = DisplayFontFamily,
                fontWeight = FontWeight.Medium,
            ),
        textAlign = TextAlign.Center,
        modifier =
            Modifier.semantics {
                heading()
                // The sheet is already open when its words change, so nothing else would say so.
                liveRegion = LiveRegionMode.Polite
            },
    )
}

@Composable
internal fun SupportingText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

/** One under the other in a sheet, [yes] first; side by side in a dialog, [yes] last. */
@Composable
private fun Answers(
    presentation: SheetPresentation,
    yes: @Composable (Modifier) -> Unit,
    no: @Composable (Modifier) -> Unit,
) {
    when (presentation) {
        SheetPresentation.BottomSheet -> {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                yes(Modifier.fillMaxWidth())
                no(Modifier.fillMaxWidth())
            }
        }

        SheetPresentation.Dialog -> {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                no(Modifier.weight(1f))
                yes(Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun AnswerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isBusy: Boolean = false,
) {
    val haptics = LocalHaptics.current
    Button(
        onClick = {
            haptics.press()
            onClick()
        },
        enabled = !isBusy,
        shape = CircleShape,
        modifier = modifier.heightIn(min = ANSWER_HEIGHT),
    ) {
        if (isBusy) {
            ListenUpLoadingIndicatorSmall(color = LocalContentColor.current)
        }
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
            modifier = if (isBusy) Modifier.padding(start = Spacing.sm) else Modifier,
        )
    }
}

@Composable
private fun TonalAnswerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isEnabled: Boolean = true,
) {
    val haptics = LocalHaptics.current
    FilledTonalButton(
        onClick = {
            haptics.press()
            onClick()
        },
        enabled = isEnabled,
        shape = CircleShape,
        modifier = modifier.heightIn(min = ANSWER_HEIGHT),
    ) {
        Text(text = text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

internal fun DeviceCodeProblem.icon(): ImageVector =
    when (this) {
        DeviceCodeProblem.TOO_MANY_TRIES -> ListenUpIcons.HourglassEmpty
        DeviceCodeProblem.NO_SERVER -> ListenUpIcons.WifiOff
        DeviceCodeProblem.NOT_VALID, DeviceCodeProblem.EXPIRED, DeviceCodeProblem.OTHER -> ListenUpIcons.ErrorOutline
    }

private fun DeviceCodeProblem.title(): StringResource =
    when (this) {
        DeviceCodeProblem.TOO_MANY_TRIES -> {
            Res.string.device_sign_in_too_many_title
        }

        DeviceCodeProblem.NO_SERVER -> {
            Res.string.device_sign_in_no_server_title
        }

        DeviceCodeProblem.NOT_VALID, DeviceCodeProblem.EXPIRED, DeviceCodeProblem.OTHER -> {
            Res.string.device_sign_in_failed_title
        }
    }

/** Beside the thing that failed. A wrong code is said where it is typed, in words of its own. */
internal fun DeviceCodeProblem.text(): StringResource =
    when (this) {
        DeviceCodeProblem.TOO_MANY_TRIES -> {
            Res.string.device_sign_in_too_many
        }

        DeviceCodeProblem.NO_SERVER -> {
            Res.string.device_sign_in_no_server
        }

        DeviceCodeProblem.NOT_VALID, DeviceCodeProblem.EXPIRED, DeviceCodeProblem.OTHER -> {
            Res.string.device_sign_in_failed
        }
    }

private val ANSWER_HEIGHT = 56.dp
private val QUESTION_HEIGHT = 440.dp
