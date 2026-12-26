package com.calypsan.listenup.web.features.profile

import com.calypsan.listenup.web.nav.rememberSession
import com.calypsan.listenup.web.features.auth.ForgotPasswordPanel
import com.calypsan.listenup.client.presentation.auth.ForgotPasswordUiState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.profiles.NewPinProblem
import com.calypsan.listenup.client.presentation.profiles.PasswordProblem
import com.calypsan.listenup.client.presentation.profiles.PasswordReason
import com.calypsan.listenup.client.presentation.profiles.PinOffer
import com.calypsan.listenup.client.presentation.profiles.PinProblem
import com.calypsan.listenup.client.presentation.profiles.PinSetupUiState
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.CellsField
import com.calypsan.listenup.web.design.CellsLook
import com.calypsan.listenup.web.design.DialogActions
import com.calypsan.listenup.web.design.DialogForm
import com.calypsan.listenup.web.design.DialogText
import com.calypsan.listenup.web.design.LocalToastQueue
import com.calypsan.listenup.web.design.ModalDialog
import com.calypsan.listenup.web.design.PasswordField
import com.calypsan.listenup.web.design.ToastTone
import kotlinx.browser.document
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLElement

private const val PIN_LENGTH = 4
private const val PROOF_ID = "pin-proof"
private const val NEW_ID = "pin-new"
private const val AGAIN_ID = "pin-again"
private const val CANT_CHECK = "ListenUp can’t check your PIN right now. Try again in a moment."
private const val NO_SERVER = "ListenUp can’t reach your server. Try again in a moment."

/** The dialog over the page, from the button's press until the PIN is saved and a toast has said so. */
@Composable
internal fun PinDialogRoute(session: PinSetupSession) {
    val state by session.state.collectAsState()
    val offer by session.offer.collectAsState()
    val toasts = LocalToastQueue.current
    // Saving the first PIN turns the offer into "change" while the dialog is still up.
    var hadPin by remember { mutableStateOf(false) }

    LaunchedEffect(state) {
        when (val now = state) {
            PinSetupUiState.Starting -> {
                hadPin = offer == PinOffer.Change
            }

            is PinSetupUiState.Saved -> {
                toasts?.show(if (now.isNew) "PIN added" else "PIN changed", ToastTone.Notice)
                session.onClose()
            }

            PinSetupUiState.Closed, PinSetupUiState.HandOver, PinSetupUiState.ReadyToAdd,
            is PinSetupUiState.EnterPassword, is PinSetupUiState.ResetPassword, is PinSetupUiState.EnterCurrentPin,
            is PinSetupUiState.ChoosePin,
            -> {
                return@LaunchedEffect
            }
        }
    }

    (state as? PinSetupUiState.ResetPassword)?.let { ResetDialog(it, session) }
    if (state.isInDialog) {
        PinDialog(
            state = state,
            hadPin = hadPin,
            onSubmit = session.onSubmit,
            onForgotPin = session.onForgotPin,
            onForgotPassword = session.onForgotPassword,
            onDismiss = session.onClose,
        )
    }
}

/** The reset of a forgotten password, in the PIN's place until there is a new one. */
@Composable
private fun ResetDialog(
    state: PinSetupUiState.ResetPassword,
    session: PinSetupSession,
) {
    val reset = rememberSession { session.openReset() }
    val progress by reset.state.collectAsState()
    val isReset = progress == ForgotPasswordUiState.Complete
    LaunchedEffect(isReset) { if (isReset) session.onPasswordReset() }
    ModalDialog(open = true, title = "Reset your password", onDismiss = session.onClose) {
        if (isReset) {
            DialogText("Your password is set. Signing you in…")
        } else {
            ForgotPasswordPanel(
                state = progress,
                onRequestReset = reset.requestReset,
                onCompleteReset = reset.completeReset,
                onCheckStatus = reset.checkStatus,
                onRetryRequest = reset.retryRequest,
                onBackToSignIn = session.onBack,
                knownEmail = state.email.ifBlank { null },
                backLabel = "Back",
            )
        }
    }
}

/** What is typed in the dialog so far. */
private class PinForm {
    var password by mutableStateOf("")
    var currentPin by mutableStateOf("")
    var newPin by mutableStateOf("")
    var again by mutableStateOf("")
    var differ by mutableStateOf(false)

    /** What shows it is the account's owner, or nothing while that is unfinished or no longer asked for. */
    fun proof(state: PinSetupUiState): String =
        when (state) {
            is PinSetupUiState.EnterPassword -> password

            is PinSetupUiState.EnterCurrentPin -> currentPin.takeIf { it.length == PIN_LENGTH }.orEmpty()

            PinSetupUiState.Closed, PinSetupUiState.Starting, PinSetupUiState.HandOver, PinSetupUiState.ReadyToAdd,
            is PinSetupUiState.ResetPassword, is PinSetupUiState.ChoosePin, is PinSetupUiState.Saved,
            -> ""
        }

    fun isReady(state: PinSetupUiState): Boolean {
        val isProven = proof(state).isNotEmpty() || state is PinSetupUiState.ChoosePin
        return isProven && newPin.length == PIN_LENGTH && again.length == PIN_LENGTH && state.isOnline
    }

    /** Hands both over to [onSubmit] once the new PIN was typed the same twice. */
    fun submit(
        state: PinSetupUiState,
        onSubmit: (String, String) -> Unit,
    ) {
        if (newPin == again) {
            onSubmit(proof(state), newPin)
        } else {
            differ = true
            again = ""
            focus(AGAIN_ID)
        }
    }
}

/**
 * Adding or changing your PIN: what proves it is you, and the new PIN twice, all in one form.
 *
 * Nothing typed is lost to a refusal except what was wrong: a new PIN stays while the password is typed again.
 */
@Composable
internal fun PinDialog(
    state: PinSetupUiState,
    hadPin: Boolean,
    onSubmit: (String, String) -> Unit,
    onForgotPin: () -> Unit,
    onForgotPassword: () -> Unit,
    onDismiss: () -> Unit,
) {
    val form = remember { PinForm() }

    // The dialog can open before it is known what to ask for, and "Forgot PIN?" asks for something else.
    val asksPassword = state is PinSetupUiState.EnterPassword
    val asksPin = state is PinSetupUiState.EnterCurrentPin
    LaunchedEffect(asksPassword, asksPin) {
        if (asksPassword || asksPin) focus(PROOF_ID)
    }

    LaunchedEffect(state) {
        if (state is PinSetupUiState.EnterCurrentPin && state.problem is PinProblem.Wrong) {
            form.currentPin = ""
            focus(PROOF_ID)
        }
    }

    ModalDialog(open = true, title = if (hadPin) "Change PIN" else "Add a PIN", onDismiss = onDismiss) {
        DialogForm(
            enabled = form.isReady(state) && !state.isBusy,
            onSubmit = { form.submit(state, onSubmit) },
        ) {
            if (!hadPin) {
                DialogText(
                    "Your PIN opens your profile on a device you share. It isn’t used on the web, and it doesn’t " +
                        "lock the app.",
                )
            }
            if (state is PinSetupUiState.EnterPassword) {
                PasswordProof(state, form.password, { form.password = it }, onForgotPassword)
            }
            if (state is PinSetupUiState.EnterCurrentPin) {
                CurrentPinProof(state, form.currentPin, { form.currentPin = it }, onForgotPin)
            }
            NewPinFields(form)
            state.banner(hadPin)?.let { message ->
                Div(attrs = { classes("edit-error") }) { P(attrs = { attr("role", "alert") }) { Text(message) } }
            }
            DialogActions(
                confirmLabel = confirmLabel(hadPin, state.isBusy),
                onConfirm = {},
                onDismiss = onDismiss,
                confirmEnabled = form.isReady(state),
                submit = true,
                busy = state.isBusy,
            )
        }
    }
}

private fun confirmLabel(
    hadPin: Boolean,
    isBusy: Boolean,
): String =
    when {
        isBusy -> if (hadPin) "Changing…" else "Adding…"
        hadPin -> "Change PIN"
        else -> "Add PIN"
    }

@Composable
private fun NewPinFields(form: PinForm) {
    PinCells(label = "New PIN", id = NEW_ID, value = form.newPin) {
        form.newPin = it
        if (it.length == PIN_LENGTH) focus(AGAIN_ID)
    }
    PinCells(
        label = "New PIN again",
        id = AGAIN_ID,
        value = form.again,
        errorText = if (form.differ) "Those PINs don’t match. Type the new one again." else null,
    ) {
        form.again = it
        form.differ = false
    }
}

@Composable
private fun PasswordProof(
    state: PinSetupUiState.EnterPassword,
    value: String,
    onInput: (String) -> Unit,
    onForgotPassword: () -> Unit,
) {
    if (state.reason == PasswordReason.TOO_MANY_TRIES) {
        DialogText("Too many tries. Enter your ListenUp password, then choose a new PIN.")
    }
    PasswordField(
        label = "Current password",
        value = value,
        onInput = onInput,
        id = PROOF_ID,
        autocomplete = "current-password",
        errorText =
            when (state.problem) {
                PasswordProblem.WRONG -> "That password isn’t right. Try again."
                PasswordProblem.TOO_MANY_TRIES -> "Too many tries. Wait a few minutes, then try again."
                PasswordProblem.NO_SERVER, PasswordProblem.OTHER, null -> null
            },
    )
    Div {
        Button(kind = ButtonKind.Ghost, onClick = onForgotPassword, enabled = state.isOnline && !state.isSaving) {
            Text("Forgot password?")
        }
    }
}

@Composable
private fun CurrentPinProof(
    state: PinSetupUiState.EnterCurrentPin,
    value: String,
    onInput: (String) -> Unit,
    onForgotPin: () -> Unit,
) {
    val wrong = state.problem as? PinProblem.Wrong
    PinCells(
        label = "Current PIN",
        id = PROOF_ID,
        value = value,
        errorText =
            wrong?.let {
                val left = if (it.triesLeft == 1) "1 try left." else "${it.triesLeft} tries left."
                "That’s not your current PIN. $left"
            },
    ) {
        onInput(it)
        if (it.length == PIN_LENGTH) focus(NEW_ID)
    }
    Div {
        Button(kind = ButtonKind.Ghost, onClick = onForgotPin, enabled = !state.isChecking) { Text("Forgot PIN?") }
    }
}

/** Four dots. */
@Composable
private fun PinCells(
    label: String,
    id: String,
    value: String,
    errorText: String? = null,
    onInput: (String) -> Unit,
) {
    CellsField(
        label = label,
        id = id,
        value = value,
        length = PIN_LENGTH,
        look = CellsLook.Pin,
        errorText = errorText,
        onInput = { typed -> onInput(typed.filter { it in '0'..'9' }.take(PIN_LENGTH)) },
    )
}

private fun focus(id: String) {
    (document.getElementById(id) as? HTMLElement)?.focus()
}

internal val PinSetupUiState.isInDialog: Boolean
    get() =
        when (this) {
            PinSetupUiState.Starting, is PinSetupUiState.EnterPassword, is PinSetupUiState.EnterCurrentPin,
            is PinSetupUiState.ChoosePin,
            -> true

            PinSetupUiState.Closed, PinSetupUiState.HandOver, PinSetupUiState.ReadyToAdd,
            is PinSetupUiState.ResetPassword, is PinSetupUiState.Saved,
            -> false
        }

private val PinSetupUiState.isBusy: Boolean
    get() =
        when (this) {
            is PinSetupUiState.EnterPassword -> isSaving

            is PinSetupUiState.EnterCurrentPin -> isChecking

            is PinSetupUiState.ChoosePin -> isSaving

            PinSetupUiState.Closed, PinSetupUiState.Starting, PinSetupUiState.HandOver, PinSetupUiState.ReadyToAdd,
            is PinSetupUiState.ResetPassword, is PinSetupUiState.Saved,
            -> false
        }

private val PinSetupUiState.isOnline: Boolean
    get() =
        when (this) {
            is PinSetupUiState.EnterPassword -> isOnline

            is PinSetupUiState.EnterCurrentPin -> isOnline

            PinSetupUiState.Closed, PinSetupUiState.Starting, PinSetupUiState.HandOver, PinSetupUiState.ReadyToAdd,
            is PinSetupUiState.ResetPassword, is PinSetupUiState.ChoosePin, is PinSetupUiState.Saved,
            -> true
        }

/** What went wrong with the whole form rather than with one field. */
private fun PinSetupUiState.banner(hadPin: Boolean): String? =
    when {
        !isOnline && hadPin -> "You’re offline. Changing your PIN needs your server."
        !isOnline -> "You’re offline. Adding a PIN needs your server."
        this is PinSetupUiState.EnterPassword && problem == PasswordProblem.NO_SERVER -> NO_SERVER
        this is PinSetupUiState.EnterPassword && problem == PasswordProblem.OTHER -> "Something went wrong. Try again."
        this is PinSetupUiState.EnterCurrentPin && problem == PinProblem.CantCheck -> CANT_CHECK
        this is PinSetupUiState.ChoosePin && problem == NewPinProblem.NO_SERVER -> NO_SERVER
        this is PinSetupUiState.ChoosePin && problem != null -> "Your PIN wasn’t saved. Try again."
        else -> null
    }
