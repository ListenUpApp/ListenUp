package com.calypsan.listenup.client.features.auth

import androidx.compose.ui.focus.focusRequester
import com.calypsan.listenup.client.features.auth.components.rememberFormSending
import com.calypsan.listenup.client.features.devicesignin.remoteFocusRing
import androidx.compose.runtime.setValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.text.input.TextFieldState
import com.calypsan.listenup.client.design.components.ForwardEdits
import com.calypsan.listenup.client.core.suspendRunCatching
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import com.calypsan.listenup.client.design.components.ListenUpAlertDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.api.result.onFailure
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.components.ListenUpTextField
import com.calypsan.listenup.client.design.components.passwordVisibilityDescription
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.repository.PasswordResetRepository
import com.calypsan.listenup.client.features.auth.components.AuthScaffold
import com.calypsan.listenup.client.features.auth.components.ChangeServerButton
import com.calypsan.listenup.client.presentation.auth.LoginErrorType
import com.calypsan.listenup.client.presentation.error.localizedString
import com.calypsan.listenup.client.presentation.auth.LoginField
import com.calypsan.listenup.client.presentation.auth.LoginUiState
import com.calypsan.listenup.client.presentation.auth.LoginViewModel
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.auth_create_account
import listenup.composeapp.generated.resources.auth_forgot_password
import listenup.composeapp.generated.resources.auth_forgot_password_complete
import listenup.composeapp.generated.resources.auth_new_to_listenup
import listenup.composeapp.generated.resources.auth_password_label
import listenup.composeapp.generated.resources.auth_reset_root
import listenup.composeapp.generated.resources.auth_reset_root_explainer
import listenup.composeapp.generated.resources.auth_reset_root_token_label
import listenup.composeapp.generated.resources.auth_sign_in
import listenup.composeapp.generated.resources.auth_sign_in_to_access_your
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.common_continue
import listenup.composeapp.generated.resources.common_done
import listenup.composeapp.generated.resources.common_email
import listenup.composeapp.generated.resources.invite_enter_code
import listenup.composeapp.generated.resources.invite_have_invite_prompt

/**
 * Sign-in screen — the entry point when a server is configured but the app holds no valid session.
 *
 * Renders through the shared [AuthScaffold]. Field validation highlights the offending input;
 * credential/network/server failures surface via the snackbar. Success flips `AuthState` and
 * navigation proceeds without screen-side routing.
 *
 * @param openRegistration Whether the "Create Account" link is shown.
 * @param onChangeServer Disconnects and returns to server selection. A failure shows in the snackbar.
 * @param onRegister Opens the account-request screen (only when [openRegistration]).
 * @param onForgotPassword Opens the admin-approval password-reset flow.
 * @param onClaimInvite Opens invite-code entry against the connected server; null where claiming
 *   makes no sense (re-signing-in to a lapsed session), which hides the entry.
 * @param onFormInUseChange Told whether the listener has typed anything, as it first shows and as that changes.
 */
@Composable
fun LoginScreen(
    // Null where the server is given: someone joining a device others already use signs in to theirs.
    onChangeServer: (suspend () -> Unit)?,
    modifier: Modifier = Modifier,
    title: String = stringResource(Res.string.auth_sign_in),
    subtitle: String = stringResource(Res.string.auth_sign_in_to_access_your),
    onBack: (() -> Unit)? = null,
    openRegistration: Boolean = false,
    onRegister: () -> Unit = {},
    // No default: a call site that forgets this ships a visible button that silently does
    // nothing (androidMain's LoginNavigation did exactly that). Every host must decide.
    onForgotPassword: () -> Unit,
    // No default, for the same reason: every host decides whether an invite can be claimed here.
    onClaimInvite: (() -> Unit)?,
    // Hidden by default — the root escape hatch surfaces only while the server reports
    // `LISTENUP_ROOT_RESET` armed ([ServerInfo.rootResetArmed]), so the once-in-a-blue-moon
    // operator affordance never clutters the everyday sign-in screen.
    showRootResetEntry: Boolean = false,
    onFormInUseChange: (Boolean) -> Unit = {},
    viewModel: LoginViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showRootReset by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(state) {
        val current = state
        if (current is LoginUiState.Error) {
            val message =
                when (val type = current.type) {
                    is LoginErrorType.InvalidCredentials -> "Invalid email or password."
                    is LoginErrorType.NetworkError -> type.detail ?: "Network error. Check your connection."
                    is LoginErrorType.ServerError -> type.detail ?: "Server error. Please try again."
                    is LoginErrorType.ValidationError -> null // Handled inline.
                }
            message?.let { errorText ->
                snackbarHostState.showSnackbar(errorText)
                viewModel.clearError()
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AuthScaffold(
            title = title,
            subtitle = subtitle,
            onBack = onBack,
        ) {
            LoginFields(
                state = state,
                onSubmit = viewModel::onLoginSubmit,
                onForgotPassword = onForgotPassword,
                onInUseChange = onFormInUseChange,
            )
            LoginFooter(
                openRegistration = openRegistration,
                onRegister = onRegister,
                onChangeServer =
                    onChangeServer?.let { change ->
                        {
                            scope.launch {
                                suspendRunCatching { change() }
                                    .onFailure { snackbarHostState.showSnackbar(it.localizedString()) }
                            }
                        }
                    },
                showRootReset = showRootResetEntry,
                onResetRoot = { showRootReset = true },
                onClaimInvite = onClaimInvite,
            )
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

    if (showRootReset) {
        RootResetDialog(onDismissRequest = { showRootReset = false })
    }
}

@Composable
internal fun LoginFields(
    state: LoginUiState,
    onSubmit: (String, String) -> Unit,
    onForgotPassword: () -> Unit = {},
    onInUseChange: (Boolean) -> Unit = {},
) {
    val email = rememberTextFieldState()
    // Never saved: a secret must not reach the saved-instance Bundle.
    val password = remember { TextFieldState() }
    val isInUse by remember { derivedStateOf { email.text.isNotEmpty() || password.text.isNotEmpty() } }
    val currentOnInUseChange by rememberUpdatedState(onInUseChange)
    LaunchedEffect(isInUse) { currentOnInUseChange(isInUse) }
    var passwordVisible by remember { mutableStateOf(false) }

    val focusManager = LocalFocusManager.current
    val sending = rememberFormSending()
    val isLoading = state is LoginUiState.Loading
    val validationField = ((state as? LoginUiState.Error)?.type as? LoginErrorType.ValidationError)?.field

    fun submit() {
        sending.leaveFields()
        if (!isLoading) onSubmit(email.text.toString(), password.text.toString())
    }

    ListenUpTextField(
        state = email,
        modifier = Modifier.remoteFocusRing(corner = 20.dp),
        label = stringResource(Res.string.common_email),
        enabled = !isLoading,
        isError = validationField == LoginField.EMAIL,
        leadingIcon = ListenUpIcons.MailOutline,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
    )

    ListenUpTextField(
        state = password,
        modifier = Modifier.remoteFocusRing(corner = 20.dp),
        label = stringResource(Res.string.auth_password_label),
        enabled = !isLoading,
        isError = validationField == LoginField.PASSWORD,
        leadingIcon = ListenUpIcons.Lock,
        trailingIcon = if (passwordVisible) ListenUpIcons.VisibilityOff else ListenUpIcons.Visibility,
        onTrailingClick = { passwordVisible = !passwordVisible },
        trailingIconContentDescription = passwordVisibilityDescription(passwordVisible),
        obfuscation = if (passwordVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        onKeyboardAction = { submit() },
    )

    val haptics = LocalHaptics.current
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(
            onClick = {
                haptics.press()
                onForgotPassword()
            },
            modifier = Modifier.remoteFocusRing(corner = 20.dp),
        ) {
            Text(stringResource(Res.string.auth_forgot_password))
        }
    }

    ListenUpButton(
        onClick = { submit() },
        modifier = Modifier.focusRequester(sending.button).remoteFocusRing(corner = 28.dp),
        text = stringResource(Res.string.auth_sign_in),
        leadingIcon = ListenUpIcons.Login,
        isLoading = isLoading,
    )
}

@Composable
internal fun LoginFooter(
    openRegistration: Boolean,
    onRegister: () -> Unit,
    onChangeServer: (() -> Unit)?,
    showRootReset: Boolean,
    onResetRoot: () -> Unit = {},
    onClaimInvite: (() -> Unit)?,
) {
    val haptics = LocalHaptics.current
    if (openRegistration) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.auth_new_to_listenup),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = {
                    haptics.press()
                    onRegister()
                },
                modifier = Modifier.remoteFocusRing(corner = 20.dp),
            ) {
                Text(stringResource(Res.string.auth_create_account))
            }
        }
    }

    // Shown whether or not registration is open: with it closed, an invite is the only way in.
    if (onClaimInvite != null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.invite_have_invite_prompt),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = {
                    haptics.press()
                    onClaimInvite()
                },
                modifier = Modifier.remoteFocusRing(corner = 20.dp),
            ) {
                Text(stringResource(Res.string.invite_enter_code))
            }
        }
    }

    if (onChangeServer != null) ChangeServerButton(onChangeServer)

    // Only while the server reports the LISTENUP_ROOT_RESET hatch armed: the operator who just
    // armed it sees the entry for their 15-minute window; everyone else never sees it at all.
    if (showRootReset) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
        ) {
            TextButton(
                onClick = {
                    haptics.press()
                    onResetRoot()
                },
                modifier = Modifier.remoteFocusRing(corner = 20.dp),
            ) {
                Text(
                    text = stringResource(Res.string.auth_reset_root),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * The root escape hatch: `LISTENUP_ROOT_RESET` arms a one-time token the server prints to its
 * log. Root has no admin above them to convey a code out of band, so this collects the token
 * directly instead of routing through the admin-approval flow [ForgotPasswordScreen] uses.
 *
 * Deliberately self-contained rather than backed by a dedicated ViewModel: it is a single
 * fire-and-forget mutation with no state to survive process death, so a locally `remember`ed
 * submission state is sufficient — mirroring how [com.calypsan.listenup.client.navigation
 * .LoginNavigation] already calls `ServerConfig.disconnectFromServer()` directly from a
 * composable rather than through a ViewModel.
 */
@Composable
internal fun RootResetDialog(
    onDismissRequest: () -> Unit,
    repository: PasswordResetRepository = koinInject(),
) {
    // Never saved: a secret must not reach the saved-instance Bundle.
    val token = remember { TextFieldState() }
    val newPassword = remember { TextFieldState() }
    var passwordVisible by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var succeeded by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Typing in either field dismisses the last failure.
    token.ForwardEdits { errorMessage = null }
    newPassword.ForwardEdits { errorMessage = null }

    // One gate for the Continue button and the keyboard's Done, so neither can submit a blank form
    // or a second request while one runs. A function, so a callback captured by an earlier
    // composition still reads the current state.
    fun canSubmit() = !isSubmitting && token.text.isNotBlank() && newPassword.text.isNotBlank()

    fun submit() {
        if (!canSubmit()) return
        isSubmitting = true
        scope.launch {
            when (
                val result =
                    repository.resetRootPassword(
                        token.text.toString().trim(),
                        newPassword.text.toString(),
                    )
            ) {
                is AppResult.Success -> succeeded = true
                is AppResult.Failure -> errorMessage = result.error.message
            }
            isSubmitting = false
        }
    }

    if (succeeded) {
        ListenUpAlertDialog(
            onDismissRequest = onDismissRequest,
            title = stringResource(Res.string.auth_reset_root),
            text = stringResource(Res.string.auth_forgot_password_complete),
            confirmText = stringResource(Res.string.common_done),
            onConfirm = onDismissRequest,
            dismissText = null,
        )
        return
    }

    ListenUpAlertDialog(
        // A stray tap or Back mid-request would cancel it and hide whether the one-time token was spent.
        onDismissRequest = { if (!isSubmitting) onDismissRequest() },
        title = stringResource(Res.string.auth_reset_root),
        confirmText = stringResource(Res.string.common_continue),
        onConfirm = ::submit,
        dismissText = stringResource(Res.string.common_cancel),
        onDismiss = onDismissRequest,
        confirmEnabled = canSubmit(),
        dismissEnabled = !isSubmitting,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = stringResource(Res.string.auth_reset_root_explainer),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ListenUpTextField(
                state = token,
                label = stringResource(Res.string.auth_reset_root_token_label),
                enabled = !isSubmitting,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next),
            )
            ListenUpTextField(
                state = newPassword,
                label = stringResource(Res.string.auth_password_label),
                enabled = !isSubmitting,
                isError = errorMessage != null,
                supportingText = errorMessage,
                trailingIcon = if (passwordVisible) ListenUpIcons.VisibilityOff else ListenUpIcons.Visibility,
                onTrailingClick = { passwordVisible = !passwordVisible },
                trailingIconContentDescription = passwordVisibilityDescription(passwordVisible),
                obfuscation = if (passwordVisible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                onKeyboardAction = { submit() },
            )
        }
    }
}
