package com.calypsan.listenup.web.features.devices

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.auth.ApproveDeviceUiState
import com.calypsan.listenup.client.presentation.auth.DeviceCodeProblem
import com.calypsan.listenup.client.presentation.auth.DeviceToApprove
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.CellsField
import com.calypsan.listenup.web.design.CellsLook
import com.calypsan.listenup.web.design.DialogActions
import com.calypsan.listenup.web.design.DialogForm
import com.calypsan.listenup.web.design.DialogText
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.LocalToastQueue
import com.calypsan.listenup.web.design.ModalDialog
import com.calypsan.listenup.web.design.ToastTone
import com.calypsan.listenup.web.design.UserAvatar
import com.calypsan.listenup.web.design.focusAsLanding
import com.calypsan.listenup.web.features.profile.PinDialogRoute
import com.calypsan.listenup.web.features.profile.isInDialog
import kotlinx.browser.document
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement

private const val CODE_LENGTH = 8
private const val CODE_ID = "device-code"
private const val PANEL = "dsi"
private const val AVATAR_SIZE = 44
private const val DEVICE_ICON_SIZE = 24

/**
 * Signing another device in, over the list of devices. While someone makes the PIN they need first, that dialog takes
 * this one's place, and the question comes back after it.
 *
 * Closing it answers nothing: only "Not me" tells the other device no. An answer that comes back after the dialog was
 * closed was still given, so what came of it is said.
 */
@Composable
internal fun DeviceSignInRoute(
    session: DeviceSignInSession,
    isOpen: Boolean,
    onClose: () -> Unit,
) {
    val state by session.state.collectAsState()
    val pinState by session.pin.state.collectAsState()
    val toasts = LocalToastQueue.current

    val outcome = state.outcome()
    LaunchedEffect(state) {
        if (outcome == null) return@LaunchedEffect
        onClose()
        toasts?.show(outcome, ToastTone.Notice)
        if (state is ApproveDeviceUiState.Approved) session.onSignedIn()
        session.onStartOver()
    }

    PinDialogRoute(session.pin)
    if (isOpen && outcome == null && !pinState.isInDialog) {
        DeviceSignInDialog(
            state = state,
            onCode = session.onCode,
            onApprove = session.onApprove,
            onDecline = session.onDecline,
            onMakePin = session.pin.onStart,
            onClose = onClose,
        )
    }
}

private fun ApproveDeviceUiState.outcome(): String? =
    when (this) {
        is ApproveDeviceUiState.Approved -> {
            "${device.name ?: "The device"} is signed in"
        }

        ApproveDeviceUiState.Declined -> {
            "Nothing was signed in"
        }

        is ApproveDeviceUiState.EnterCode, is ApproveDeviceUiState.LookingUp, is ApproveDeviceUiState.Asking,
        is ApproveDeviceUiState.PinNeeded, is ApproveDeviceUiState.OtherServer,
        -> {
            null
        }
    }

/** The code, then the question in its place. */
@Composable
internal fun DeviceSignInDialog(
    state: ApproveDeviceUiState,
    onCode: (String) -> Unit,
    onApprove: () -> Unit,
    onDecline: () -> Unit,
    onMakePin: () -> Unit,
    onClose: () -> Unit,
) {
    val asking = state as? ApproveDeviceUiState.Asking
    // On the heading, not on Sign in: an Enter pressed too soon must approve nothing.
    LaunchedEffect(asking != null) { if (asking != null) focus("$PANEL-title") }

    ModalDialog(
        open = true,
        title = state.title(),
        onDismiss = onClose,
        panelClass = PANEL,
        headerStart = asking?.let { { UserAvatar(userId = it.personId, name = it.personName, size = AVATAR_SIZE) } },
    ) {
        when (state) {
            is ApproveDeviceUiState.EnterCode -> {
                EnterCode(state, onCode, onClose)
            }

            is ApproveDeviceUiState.Asking -> {
                Question(state, onApprove, onDecline)
            }

            is ApproveDeviceUiState.PinNeeded -> {
                DialogText("Other people use ${state.device.name ?: "that device"}. A PIN keeps your library yours.")
                Answers(no = "Not now", onNo = onClose, yes = "Make a PIN", onYes = onMakePin)
            }

            // Only a scanned code is looked up by itself or names its server, and those open on a phone. The other two
            // are over, and close this.
            is ApproveDeviceUiState.LookingUp, is ApproveDeviceUiState.OtherServer,
            is ApproveDeviceUiState.Approved, ApproveDeviceUiState.Declined,
            -> {}
        }
    }
}

private fun ApproveDeviceUiState.title(): String =
    when (this) {
        is ApproveDeviceUiState.Asking -> {
            "Sign in to ${device.inQuestion()} as $firstName?"
        }

        is ApproveDeviceUiState.PinNeeded -> {
            "First, a PIN for you"
        }

        is ApproveDeviceUiState.EnterCode, is ApproveDeviceUiState.LookingUp, is ApproveDeviceUiState.OtherServer,
        is ApproveDeviceUiState.Approved, ApproveDeviceUiState.Declined,
        -> {
            "Sign in a device"
        }
    }

private fun DeviceToApprove.inQuestion(): String = name ?: unnamedAs?.let { "this $it" } ?: "this device"

/** The eighth letter sends the code. Continue is there for whoever corrected one, and because dialogs have a verb. */
@Composable
private fun EnterCode(
    state: ApproveDeviceUiState.EnterCode,
    onCode: (String) -> Unit,
    onClose: () -> Unit,
) {
    var code by remember { mutableStateOf("") }
    // A problem is about what was sent, so it goes once that is changed.
    var isEdited by remember { mutableStateOf(false) }
    val problem = state.problem.takeUnless { isEdited || state.isChecking }
    val canRetry = problem != null && !problem.isTheCode
    val isComplete = code.length == CODE_LENGTH

    val send = {
        isEdited = false
        onCode(code)
    }
    LaunchedEffect(Unit) { focus(CODE_ID) }

    DialogText(
        if (state.problem == DeviceCodeProblem.EXPIRED) {
            "Type the new code here."
        } else {
            "Type the code your TV is showing."
        },
    )
    DialogForm(enabled = isComplete && !state.isChecking && problem?.isTheCode != true, onSubmit = { send() }) {
        Div(attrs = { classes("dsi-code") }) {
            CellsField(
                label = "Code, 8 characters",
                isLabelHidden = true,
                id = CODE_ID,
                value = code,
                length = CODE_LENGTH,
                look = CellsLook.Code,
                enabled = problem != DeviceCodeProblem.TOO_MANY_TRIES,
                isWrong = problem?.isTheCode == true,
                errorText = problem?.text(),
                note = if (state.isChecking) "Checking the code" else null,
                onInput = { typed ->
                    val plain = typed.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }.take(CODE_LENGTH)
                    if (plain != code && !state.isChecking) {
                        code = plain
                        isEdited = true
                        if (plain.length == CODE_LENGTH) send()
                    }
                },
            )
        }
        DialogActions(
            confirmLabel =
                when {
                    state.isChecking -> "Checking…"
                    canRetry -> "Try again"
                    else -> "Continue"
                },
            onConfirm = {},
            onDismiss = onClose,
            confirmEnabled = isComplete && !state.isChecking && problem?.isTheCode != true,
            submit = true,
        )
    }
}

@Composable
private fun Question(
    state: ApproveDeviceUiState.Asking,
    onApprove: () -> Unit,
    onDecline: () -> Unit,
) {
    val device = state.device
    Div(attrs = { classes("dsi-card") }) {
        Div(attrs = { classes("dev-card-who") }) {
            Span(attrs = { classes("dev-card-icon") }) { Icon(webIconFor(device.glyph), size = DEVICE_ICON_SIZE) }
            Div(attrs = { classes("dev-card-text") }) {
                Span(attrs = { classes("dev-card-t") }) { Text(device.name ?: device.kind ?: "Unknown device") }
                val under = if (device.name == null) "It has no name of its own" else device.kind
                under?.let { Span(attrs = { classes("dev-card-sub") }) { Text(it) } }
            }
        }
        state.serverName?.let { Fact("Server", it) }
        Fact("Code on the screen", state.code, isCode = true)
    }
    P(attrs = { classes("dsi-caution") }) {
        Text("Only sign in a device that’s in front of you and showing this code.")
    }
    state.problem?.let { problem ->
        Div(attrs = { classes("edit-error") }) { P(attrs = { attr("role", "alert") }) { Text(problem.text()) } }
    }
    Answers(
        no = "Not me",
        onNo = onDecline,
        yes = if (state.isAnswering) "Signing in…" else "Sign in",
        onYes = onApprove,
        isBusy = state.isAnswering,
    )
}

@Composable
private fun Fact(
    label: String,
    value: String,
    isCode: Boolean = false,
) {
    Div(attrs = { classes("dsi-fact") }) {
        Span(attrs = { classes("dev-card-sub") }) { Text(label) }
        Span(attrs = { classes(if (isCode) "dsi-fact-code" else "dsi-fact-v") }) { Text(value) }
    }
}

/** Both answers, the one that does something last. Pressed, they stay focusable, so focus is not lost under the reader. */
@Composable
private fun Answers(
    no: String,
    onNo: () -> Unit,
    yes: String,
    onYes: () -> Unit,
    isBusy: Boolean = false,
) {
    Div(attrs = { classes("dlg-actions") }) {
        Button(kind = ButtonKind.Secondary, onClick = { onNo() }, pressable = !isBusy) { Text(no) }
        Button(kind = ButtonKind.Primary, onClick = { onYes() }, pressable = !isBusy) { Text(yes) }
    }
}

/** Whether only another code will do. */
private val DeviceCodeProblem.isTheCode: Boolean
    get() = this == DeviceCodeProblem.NOT_VALID || this == DeviceCodeProblem.EXPIRED

private fun DeviceCodeProblem.text(): String =
    when (this) {
        DeviceCodeProblem.NOT_VALID -> "That code isn’t right, or it has expired. Check the one on your TV."
        DeviceCodeProblem.EXPIRED -> "That code has expired. Your TV is showing a newer one."
        DeviceCodeProblem.TOO_MANY_TRIES -> "Too many tries. Wait a few minutes, then try again."
        DeviceCodeProblem.NO_SERVER -> "ListenUp can’t reach your server. Try again in a moment."
        DeviceCodeProblem.OTHER -> "Something went wrong. Try again in a moment."
    }

private fun focus(id: String) {
    (document.getElementById(id) as? HTMLElement)?.let(::focusAsLanding)
}
