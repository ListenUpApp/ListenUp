package com.calypsan.listenup.client.features.auth

import androidx.compose.ui.focus.focusRequester
import com.calypsan.listenup.client.features.auth.components.rememberFormSending
import com.calypsan.listenup.client.features.devicesignin.remoteFocusRing
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.components.ListenUpTextField
import com.calypsan.listenup.client.design.components.passwordVisibilityDescription
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.features.auth.components.AuthBadge
import com.calypsan.listenup.client.features.auth.components.AuthScaffold
import com.calypsan.listenup.client.features.auth.components.ChangeServerButton
import com.calypsan.listenup.client.presentation.error.localizedString
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.api.result.onFailure
import kotlinx.coroutines.launch
import com.calypsan.listenup.client.presentation.auth.RegisterUiState
import com.calypsan.listenup.client.presentation.auth.RegisterViewModel
import com.calypsan.listenup.client.presentation.auth.SetupErrorType
import com.calypsan.listenup.client.presentation.auth.SetupField
import com.calypsan.listenup.client.presentation.auth.SetupUiState
import com.calypsan.listenup.client.presentation.auth.SetupViewModel
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.getString
import org.koin.compose.viewmodel.koinViewModel
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.setup_error_already_configured
import listenup.composeapp.generated.resources.auth_already_have_account
import listenup.composeapp.generated.resources.auth_confirm_password
import listenup.composeapp.generated.resources.auth_create_account
import listenup.composeapp.generated.resources.auth_create_admin_account
import listenup.composeapp.generated.resources.auth_create_an_account_request_an
import listenup.composeapp.generated.resources.auth_first_name
import listenup.composeapp.generated.resources.auth_last_name
import listenup.composeapp.generated.resources.auth_passwords_dont_match
import listenup.composeapp.generated.resources.auth_request_account
import listenup.composeapp.generated.resources.auth_server_administrator
import listenup.composeapp.generated.resources.auth_set_up_your_listenup_server
import listenup.composeapp.generated.resources.auth_sign_in
import listenup.composeapp.generated.resources.auth_password_label
import listenup.composeapp.generated.resources.common_email

/**
 * The two faces of "create an account" share one form — name, email, password, confirm — and differ
 * only in framing and destination:
 * - [CreateAccountMode.Setup] creates the server's first admin (backs out to another server; success authenticates).
 * - [CreateAccountMode.Register] requests a normal account on a server with open registration
 *   (backs out to sign-in; success lands on pending-approval).
 *
 * Both render through the shared [AuthScaffold] hero/split chrome. [SetupScreen] and [RegisterScreen]
 * own their respective ViewModels and feed the same stateless [CreateAccountScreen].
 */
private enum class CreateAccountMode { Setup, Register }

/**
 * Initial server setup — creates the root admin account.
 *
 * Validation runs client-side in [SetupViewModel], so field-specific [SetupField] errors highlight
 * the right input; network/server failures surface via the snackbar. Success flips `AuthState`,
 * and navigation routes onward without screen-side handling.
 *
 * Back leads to the servers, or to [onBack] where there is one. While the account is being created nothing leads away.
 *
 * @param onChangeServer Disconnects and returns to server selection. A failure shows in the snackbar. Null where the
 *   server is given: someone joining a device others already use signs in to theirs.
 * @param onBack Leads to whatever opened this screen; null when nothing did.
 */
@Composable
fun SetupScreen(
    // No defaults: a host that forgets both leaves the listener nowhere to go but out of the app.
    onChangeServer: (suspend () -> Unit)?,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    viewModel: SetupViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state) {
        val current = state
        if (current is SetupUiState.Error) {
            val message =
                when (current.type) {
                    is SetupErrorType.NetworkError -> "Network error. Please check your connection."
                    is SetupErrorType.ServerError -> "Server error. Please try again."
                    is SetupErrorType.AlreadyConfigured -> getString(Res.string.setup_error_already_configured)
                    is SetupErrorType.ValidationError -> null // Handled inline.
                }
            message?.let { text ->
                snackbarHostState.showSnackbar(text)
                viewModel.clearError()
            }
        }
    }

    val validationField =
        ((state as? SetupUiState.Error)?.type as? SetupErrorType.ValidationError)?.field
    val isLoading = state is SetupUiState.Loading
    val scope = rememberCoroutineScope()
    val changeServer: (() -> Unit)? =
        onChangeServer?.let { change ->
            {
                scope.launch {
                    suspendRunCatching { change() }
                        .onFailure { snackbarHostState.showSnackbar(it.localizedString()) }
                }
            }
        }
    PlatformBackHandler(enabled = true) { if (!isLoading) (onBack ?: changeServer)?.invoke() }

    CreateAccountScreen(
        mode = CreateAccountMode.Setup,
        isLoading = isLoading,
        validationField = validationField,
        onSubmit = viewModel::onSetupSubmit,
        onBack = onBack?.let { back -> { if (!isLoading) back() } },
        onChangeServer = changeServer,
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

/**
 * Open-registration sign-up — requests an account pending admin approval.
 *
 * Only reached when the server enables open registration. Success transitions `AuthState` to
 * PendingApproval; the back affordance pops to sign-in.
 *
 * @param onBackClick Pops back to the sign-in screen.
 */
@Composable
fun RegisterScreen(
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: RegisterViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state) {
        val current = state
        if (current is RegisterUiState.Error) {
            snackbarHostState.showSnackbar(current.message)
            viewModel.clearError()
        }
    }

    CreateAccountScreen(
        mode = CreateAccountMode.Register,
        isLoading = state is RegisterUiState.Loading,
        validationField = null,
        onSubmit = { firstName, lastName, email, password, _ ->
            viewModel.onRegisterSubmit(
                email = email,
                password = password,
                firstName = firstName,
                lastName = lastName,
            )
        },
        onBack = onBackClick,
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

@Composable
private fun CreateAccountScreen(
    mode: CreateAccountMode,
    isLoading: Boolean,
    validationField: SetupField?,
    onSubmit: (firstName: String, lastName: String, email: String, password: String, confirm: String) -> Unit,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onChangeServer: (() -> Unit)? = null,
) {
    val title =
        when (mode) {
            CreateAccountMode.Setup -> Res.string.auth_create_admin_account
            CreateAccountMode.Register -> Res.string.auth_request_account
        }
    val subtitle =
        when (mode) {
            CreateAccountMode.Setup -> Res.string.auth_set_up_your_listenup_server
            CreateAccountMode.Register -> Res.string.auth_create_an_account_request_an
        }
    val badge =
        ifOrNull(mode == CreateAccountMode.Setup) {
            AuthBadge(
                icon = ListenUpIcons.AdminPanelSettings,
                label = stringResource(Res.string.auth_server_administrator),
            )
        }

    Box(modifier = modifier.fillMaxSize()) {
        AuthScaffold(
            title = stringResource(title),
            subtitle = stringResource(subtitle),
            badge = badge,
            onBack = onBack,
        ) {
            CreateAccountFields(
                isLoading = isLoading,
                validationField = validationField,
                submitLabel = stringResource(Res.string.auth_create_account),
                requirePasswordMatch = mode == CreateAccountMode.Register,
                onSubmit = onSubmit,
            )
            if (mode == CreateAccountMode.Register && onBack != null) {
                SignInPrompt(onSignIn = onBack)
            }
            if (onChangeServer != null) ChangeServerButton(onChangeServer, enabled = !isLoading)
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .systemBarsPadding()
                    .padding(Spacing.lg),
        )
    }
}

@Suppress("LongMethod")
@Composable
internal fun CreateAccountFields(
    isLoading: Boolean,
    validationField: SetupField?,
    submitLabel: String,
    requirePasswordMatch: Boolean,
    onSubmit: (firstName: String, lastName: String, email: String, password: String, confirm: String) -> Unit,
) {
    val firstName = rememberTextFieldState()
    val lastName = rememberTextFieldState()
    val email = rememberTextFieldState()
    // Never saved: a secret must not reach the saved-instance Bundle.
    val password = remember { TextFieldState() }
    val confirm = remember { TextFieldState() }
    var passwordVisible by remember { mutableStateOf(false) }
    var confirmVisible by remember { mutableStateOf(false) }

    val focusManager = LocalFocusManager.current
    val sending = rememberFormSending()
    val passwordText = password.text.toString()
    val confirmText = confirm.text.toString()
    val confirmMismatch = confirmText.isNotEmpty() && passwordText != confirmText
    val isComplete = !requirePasswordMatch || (passwordText.isNotEmpty() && passwordText == confirmText)

    fun submit() {
        sending.leaveFields()
        if (isComplete && !isLoading) {
            onSubmit(
                firstName.text.toString(),
                lastName.text.toString(),
                email.text.toString(),
                passwordText,
                confirmText,
            )
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ListenUpTextField(
            state = firstName,
            label = stringResource(Res.string.auth_first_name),
            enabled = !isLoading,
            isError = validationField == SetupField.FIRST_NAME,
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Next,
                ),
            onKeyboardAction = { focusManager.moveFocus(FocusDirection.Next) },
            modifier = Modifier.weight(1f).remoteFocusRing(corner = 20.dp),
        )
        ListenUpTextField(
            state = lastName,
            label = stringResource(Res.string.auth_last_name),
            enabled = !isLoading,
            isError = validationField == SetupField.LAST_NAME,
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Next,
                ),
            onKeyboardAction = { focusManager.moveFocus(FocusDirection.Next) },
            modifier = Modifier.weight(1f).remoteFocusRing(corner = 20.dp),
        )
    }

    ListenUpTextField(
        state = email,
        modifier = Modifier.remoteFocusRing(corner = 20.dp),
        label = stringResource(Res.string.common_email),
        enabled = !isLoading,
        isError = validationField == SetupField.EMAIL,
        leadingIcon = ListenUpIcons.MailOutline,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
    )

    ListenUpTextField(
        state = password,
        modifier = Modifier.remoteFocusRing(corner = 20.dp),
        label = stringResource(Res.string.auth_password_label),
        enabled = !isLoading,
        isError = validationField == SetupField.PASSWORD,
        leadingIcon = ListenUpIcons.Lock,
        trailingIcon = if (passwordVisible) ListenUpIcons.VisibilityOff else ListenUpIcons.Visibility,
        onTrailingClick = { passwordVisible = !passwordVisible },
        trailingIconContentDescription = passwordVisibilityDescription(passwordVisible),
        obfuscation = if (passwordVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
        onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
    )

    ListenUpTextField(
        state = confirm,
        modifier = Modifier.remoteFocusRing(corner = 20.dp),
        label = stringResource(Res.string.auth_confirm_password),
        enabled = !isLoading,
        isError = validationField == SetupField.PASSWORD_CONFIRM || confirmMismatch,
        supportingText = if (confirmMismatch) stringResource(Res.string.auth_passwords_dont_match) else null,
        leadingIcon = ListenUpIcons.Lock,
        trailingIcon = if (confirmVisible) ListenUpIcons.VisibilityOff else ListenUpIcons.Visibility,
        onTrailingClick = { confirmVisible = !confirmVisible },
        trailingIconContentDescription = passwordVisibilityDescription(confirmVisible),
        obfuscation = if (confirmVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        onKeyboardAction = { submit() },
    )

    ListenUpButton(
        onClick = { submit() },
        modifier = Modifier.focusRequester(sending.button).remoteFocusRing(corner = 28.dp),
        text = submitLabel,
        leadingIcon = ListenUpIcons.PersonAdd,
        enabled = isComplete,
        isLoading = isLoading,
    )
}

@Composable
private fun SignInPrompt(onSignIn: () -> Unit) {
    val haptics = LocalHaptics.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(Res.string.auth_already_have_account),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = {
                haptics.press()
                onSignIn()
            },
            modifier = Modifier.remoteFocusRing(corner = 20.dp),
        ) {
            Text(stringResource(Res.string.auth_sign_in))
        }
    }
}
