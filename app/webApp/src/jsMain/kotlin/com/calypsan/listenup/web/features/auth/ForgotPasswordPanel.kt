package com.calypsan.listenup.web.features.auth

import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.auth.ForgotPasswordUiState
import com.calypsan.listenup.web.design.Field
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.LinkButton
import com.calypsan.listenup.web.design.PasswordField
import com.calypsan.listenup.web.design.WebIcon
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.attributes.disabled
import org.jetbrains.compose.web.attributes.onSubmit
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Form
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Text

/**
 * Recovering an account whose password is gone. Pure in [state].
 *
 * The flow is deliberately not the emailed-link one the web has trained everyone to expect: a
 * self-hosted ListenUp server has no mail relay to send from, so recovery goes through the
 * server's admin instead. Request, wait for them to approve, then finish with a code they convey
 * out of band. That is why the middle of this panel is a waiting room rather than "check your
 * inbox" — the copy has to say what actually happens, or a listener sits watching an inbox
 * nothing will ever arrive in.
 *
 * The field values live here rather than per-state, so they survive the state changes that happen
 * underneath them — an address typed in [ForgotPasswordUiState.EnterEmail] must still be there
 * during [ForgotPasswordUiState.Submitting], which is a different state object entirely.
 *
 * @param knownEmail Whose password it is, when that isn't a question: it is named instead of asked for.
 * @param backLabel Names where [onBackToSignIn] leads when that isn't the sign-in.
 */
@Composable
fun ForgotPasswordPanel(
    state: ForgotPasswordUiState,
    onRequestReset: (email: String) -> Unit,
    onCompleteReset: (code: String, newPassword: String) -> Unit,
    onCheckStatus: () -> Unit,
    onRetryRequest: () -> Unit,
    onBackToSignIn: () -> Unit,
    knownEmail: String? = null,
    backLabel: String = "Back to sign in",
) {
    val back: @Composable () -> Unit = { BackLink(backLabel, onBackToSignIn) }
    when (state) {
        ForgotPasswordUiState.EnterEmail,
        ForgotPasswordUiState.Submitting,
        -> {
            RequestStep(submitting = state is ForgotPasswordUiState.Submitting, knownEmail, onRequestReset, back)
        }

        is ForgotPasswordUiState.AwaitingApproval -> {
            WaitingStep(onCheckStatus, back)
        }

        is ForgotPasswordUiState.EnterCode -> {
            CodeStep(state, onCompleteReset, back)
        }

        ForgotPasswordUiState.Denied -> {
            OutcomeStep(
                message = "Your server's admin declined this request.",
                isError = true,
                actionLabel = "Ask again",
                actionIcon = WebIcon.Lock,
                onAction = onRetryRequest,
                back = back,
            )
        }

        ForgotPasswordUiState.Complete -> {
            OutcomeStep(
                message = "Your password is set. Sign in with it.",
                isError = false,
                actionLabel = "Sign in",
                actionIcon = WebIcon.LogIn,
                onAction = onBackToSignIn,
                back = null,
            )
        }

        is ForgotPasswordUiState.Error -> {
            OutcomeStep(
                message = state.message,
                isError = true,
                actionLabel = "Try again",
                actionIcon = WebIcon.Lock,
                onAction = onRetryRequest,
                back = back,
            )
        }
    }
}

/** Step one: the address to recover. */
@Composable
private fun RequestStep(
    submitting: Boolean,
    knownEmail: String?,
    onRequestReset: (email: String) -> Unit,
    back: @Composable () -> Unit,
) {
    var email by remember { mutableStateOf(knownEmail.orEmpty()) }

    // A real <form> for the same reason LoginForm uses one: Enter in a text field submits the form
    // it is in, and no keydown listener reproduces that — implicit submission is driven by real
    // user input. preventDefault stops the browser's own navigation, which here would reload the
    // page and take the Kotlin/JS runtime with it.
    Form(attrs = {
        classes(FIELDS_CLASS)
        // `this.` is load-bearing: the parameter list has no `onSubmit`, but keeping the same
        // shape as every other form here means a later parameter cannot silently shadow it.
        this.onSubmit { event ->
            event.preventDefault()
            onRequestReset(email)
        }
    }) {
        P { Text("We'll ask this server's admin to approve a reset. They'll give you a code to finish with.") }

        if (knownEmail == null) {
            Field(
                label = "Email",
                value = email,
                onInput = { email = it },
                leading = WebIcon.Mail,
                placeholder = "you@example.com",
                type = InputType.Email,
                id = RESET_EMAIL_ID,
                autocomplete = "username",
            )
        } else {
            P { Text("This resets the password for $knownEmail and signs you out on your other devices.") }
        }

        Button(
            kind = ButtonKind.Primary,
            size = ButtonSize.Lg,
            fill = true,
            submit = true,
            attrs = {
                if (submitting) disabled()
            },
        ) {
            Icon(WebIcon.Lock, size = BUTTON_ICON_SIZE)
            Text(if (submitting) "Asking…" else "Ask for a reset")
        }

        back()
    }
}

/**
 * Step two: the waiting room.
 *
 * The manual re-check is not decoration. The status watch is a socket, and a socket can die
 * without saying so — the same Never Stranded reasoning [PendingApprovalPanel] carries. The
 * ViewModel also polls, but a listener staring at an unchanging page needs to be able to ask.
 */
@Composable
private fun WaitingStep(
    onCheckStatus: () -> Unit,
    back: @Composable () -> Unit,
) {
    Div(attrs = { classes(FIELDS_CLASS) }) {
        P {
            Text(
                "Waiting for an admin to approve your reset. They'll pass you a code — this page updates on its own once they do.",
            )
        }

        Button(kind = ButtonKind.Secondary, onClick = { onCheckStatus() }) {
            Icon(WebIcon.Clock, size = BUTTON_ICON_SIZE)
            Text("Check again")
        }

        back()
    }
}

/**
 * Step three: the admin's code, plus the new password.
 *
 * A wrong code is not terminal — the shared ViewModel keeps the screen here and reports the
 * remaining budget, so the form stays on screen with the count beside it. [edited] follows
 * [LoginForm]'s rule: the moment a field is touched, the message describing the previous value
 * goes, because a field asserting something false about its own contents is worse than silence.
 */
@Composable
private fun CodeStep(
    state: ForgotPasswordUiState.EnterCode,
    onCompleteReset: (code: String, newPassword: String) -> Unit,
    back: @Composable () -> Unit,
) {
    var code by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var edited by remember(state.error, state.attemptsRemaining) { mutableStateOf(false) }
    var mismatch by remember { mutableStateOf(false) }

    val serverError = state.error.takeUnless { edited }

    // Nothing to send without a code and a password; and a code being checked must not be sent
    // again — a second send burns another of the ticket's limited attempts.
    val canSubmit = code.isNotBlank() && password.isNotBlank() && !state.isCompleting

    Form(attrs = {
        classes(FIELDS_CLASS)
        this.onSubmit { event ->
            event.preventDefault()
            if (!canSubmit) return@onSubmit
            // Checked here rather than by the ViewModel: `completeReset` takes one password, so
            // the confirm field has no other reader. Refusing locally also spares a live ticket
            // one of its finite attempts on a typo the user can see for themselves.
            if (password != confirm) {
                mismatch = true
            } else {
                mismatch = false
                onCompleteReset(code, password)
            }
        }
    }) {
        P { Text("Approved. Enter the code your admin gave you and choose a new password.") }

        Field(
            label = "Code",
            value = code,
            onInput = {
                code = it
                edited = true
            },
            leading = WebIcon.Hash,
            error = serverError != null,
            id = RESET_CODE_ID,
            autocomplete = "one-time-code",
        )
        PasswordField(
            label = "New password",
            value = password,
            onInput = {
                password = it
                mismatch = false
            },
            id = RESET_PASSWORD_ID,
            autocomplete = "new-password",
        )
        PasswordField(
            label = "Confirm",
            value = confirm,
            onInput = {
                confirm = it
                mismatch = false
            },
            errorText = "The two passwords do not match.".takeIf { mismatch },
            id = RESET_CONFIRM_ID,
            autocomplete = "new-password",
        )

        if (!mismatch) {
            serverError?.let { message ->
                FormAlert {
                    Text(message)
                    state.attemptsRemaining?.let { remaining ->
                        Text(" ")
                        Text(attemptsMessage(remaining))
                    }
                }
            }
        }

        Button(kind = ButtonKind.Primary, size = ButtonSize.Lg, fill = true, submit = true, enabled = canSubmit) {
            Icon(WebIcon.Check, size = BUTTON_ICON_SIZE)
            Text(if (state.isCompleting) "Setting new password…" else "Set new password")
        }

        back()
    }
}

/** A terminal state: one line of copy, one way forward, and optionally a way back. */
@Composable
private fun OutcomeStep(
    message: String,
    isError: Boolean,
    actionLabel: String,
    actionIcon: WebIcon,
    onAction: () -> Unit,
    back: (@Composable () -> Unit)?,
) {
    Div(attrs = { classes(FIELDS_CLASS) }) {
        if (isError) {
            FormAlert(message)
        } else {
            P { Text(message) }
        }

        Button(kind = ButtonKind.Primary, size = ButtonSize.Lg, onClick = { onAction() }, fill = true) {
            Icon(actionIcon, size = BUTTON_ICON_SIZE)
            Text(actionLabel)
        }

        back?.invoke()
    }
}

@Composable
private fun BackLink(
    label: String,
    onBack: () -> Unit,
) {
    Div(attrs = { classes("auth-alt") }) {
        LinkButton(label, onClick = onBack)
    }
}

/** Singular/plural without a formatter, because "1 tries left" reads as a bug in the app. */
private fun attemptsMessage(remaining: Int): String = if (remaining == 1) "1 try left." else "$remaining tries left."

/** The column every step of this flow sits in — four occurrences, so it earns a name. */
private const val FIELDS_CLASS = "auth-fields"

internal const val RESET_EMAIL_ID = "auth-reset-email"

internal const val RESET_CODE_ID = "auth-reset-code"

internal const val RESET_PASSWORD_ID = "auth-reset-password"

internal const val RESET_CONFIRM_ID = "auth-reset-confirm"

private const val BUTTON_ICON_SIZE = 19
