package com.calypsan.listenup.client.features.invite

import androidx.compose.ui.focus.focusRequester
import com.calypsan.listenup.client.features.auth.components.rememberFormSending
import com.calypsan.listenup.client.features.devicesignin.remoteFocusRing
import androidx.compose.runtime.getValue
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.api.dto.invite.InvitePreview
import com.calypsan.listenup.client.design.components.FullScreenLoadingIndicator
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.components.ListenUpTextField
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.features.auth.components.AuthBadge
import com.calypsan.listenup.client.features.auth.components.AuthScaffold
import com.calypsan.listenup.client.presentation.invite.ClaimInviteUiState
import com.calypsan.listenup.client.presentation.invite.ClaimInviteViewModel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.auth_your_email
import listenup.composeapp.generated.resources.invite_confirm_server_body
import listenup.composeapp.generated.resources.invite_confirm_server_cancel
import listenup.composeapp.generated.resources.invite_confirm_server_continue
import listenup.composeapp.generated.resources.invite_confirm_server_signed_out_warning
import listenup.composeapp.generated.resources.invite_confirm_server_title
import listenup.composeapp.generated.resources.common_continue
import listenup.composeapp.generated.resources.invite_get_started
import listenup.composeapp.generated.resources.common_dismiss
import listenup.composeapp.generated.resources.invite_invited_by
import listenup.composeapp.generated.resources.auth_last_name
import listenup.composeapp.generated.resources.invite_join_title
import listenup.composeapp.generated.resources.invite_no_longer_valid
import listenup.composeapp.generated.resources.auth_first_name
import listenup.composeapp.generated.resources.invite_invited_title
import listenup.composeapp.generated.resources.auth_password_label
import listenup.composeapp.generated.resources.invite_code_placeholder
import listenup.composeapp.generated.resources.invite_problem_title
import listenup.composeapp.generated.resources.common_server

/**
 * Public invite-claim landing screen — the redeem half of the invite vertical.
 *
 * Drives [ClaimInviteViewModel] through lookup → preview → claim. When the app
 * is opened via an invite deep link the [initialCode] is supplied and the screen
 * auto-submits it via [ClaimInviteViewModel.start], landing directly on the
 * [ClaimInviteUiState.Preview] step. The deep link also carries its own [serverUrl];
 * the ViewModel persists it before the lookup so the RPC factory can resolve a base
 * URL even on a fresh install. With no code (manual entry) the screen opens on a
 * code-entry field.
 *
 * A successful claim lands the user logged-in (the repository persists the issued
 * session); the screen signals that via [onClaimed] so the host can dismiss the
 * deep link / route to the authenticated shell.
 *
 * @param onClaimed Invoked once when the claim succeeds.
 * @param onCancel Invoked when the user backs out of the flow.
 * @param initialCode Optional deep-link code; auto-submitted for lookup on first composition.
 * @param serverUrl Optional deep-link server URL; persisted before lookup so the
 *   anonymous RPC surface has a base URL to connect to on a fresh install.
 */
@Composable
fun JoinScreen(
    onClaimed: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    initialCode: String? = null,
    serverUrl: String? = null,
    remoteUrl: String? = null,
    viewModel: ClaimInviteViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // Deep-link entry contract: when a code arrives with the link, hand it to the
    // ViewModel's start() so a reachable server URL is persisted before the lookup fires,
    // landing the user on Preview rather than an empty field. The link's optional remote
    // URL rides along so an off-LAN invitee still connects (local-first, remote fallback).
    LaunchedEffect(initialCode, serverUrl, remoteUrl) {
        if (!initialCode.isNullOrBlank()) {
            viewModel.start(serverUrl = serverUrl, code = initialCode, remoteUrl = remoteUrl)
        }
    }

    LaunchedEffect(state) {
        if (state is ClaimInviteUiState.Claimed) {
            onClaimed()
        }
    }

    when (val current = state) {
        ClaimInviteUiState.Idle -> {
            CodeEntryStep(onCodeEntered = viewModel::onCodeEntered, onCancel = onCancel, modifier = modifier)
        }

        is ClaimInviteUiState.ConfirmServer -> {
            ConfirmServerStep(
                host = current.host,
                signedInElsewhere = current.signedInElsewhere,
                onConfirm = viewModel::onConfirmServer,
                onCancel = viewModel::onCancelServer,
                modifier = modifier,
            )
        }

        ClaimInviteUiState.LookingUp -> {
            FullScreenLoadingIndicator()
        }

        is ClaimInviteUiState.Preview -> {
            ClaimStep(
                preview = current.preview,
                onClaim = viewModel::onClaimSubmit,
                onCancel = onCancel,
                modifier = modifier,
            )
        }

        ClaimInviteUiState.Submitting -> {
            FullScreenLoadingIndicator()
        }

        ClaimInviteUiState.Claimed -> {
            FullScreenLoadingIndicator()
        }

        is ClaimInviteUiState.Error -> {
            ErrorStep(message = current.message, onCancel = onCancel, modifier = modifier)
        }
    }
}

@Composable
internal fun CodeEntryStep(
    onCodeEntered: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val code = rememberTextFieldState()
    val sending = rememberFormSending()

    AuthScaffold(
        title = stringResource(Res.string.invite_join_title),
        subtitle = "Enter your invite code to get started.",
        onBack = onCancel,
        modifier = modifier,
    ) {
        ListenUpTextField(
            state = code,
            modifier = Modifier.remoteFocusRing(corner = 20.dp),
            label = stringResource(Res.string.invite_code_placeholder),
            leadingIcon = ListenUpIcons.Badge,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            onKeyboardAction = {
                sending.leaveFields()
                if (code.text.isNotBlank()) onCodeEntered(code.text.toString().trim())
            },
        )
        ListenUpButton(
            onClick = { onCodeEntered(code.text.toString().trim()) },
            modifier = Modifier.focusRequester(sending.button).remoteFocusRing(corner = 28.dp),
            text = stringResource(Res.string.common_continue),
            enabled = code.text.isNotBlank(),
        )
    }
}

/**
 * The link named a server this device is not already pointed at. The whole value of this step is
 * that the user SEES the address before the client moves to it, so [host] is rendered in full — in
 * the subtitle and again in its own card — never truncated. Declining is not a dead end: it falls
 * back to manual code entry against the server the device already uses.
 */
@Composable
private fun ConfirmServerStep(
    host: String,
    signedInElsewhere: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AuthScaffold(
        title = stringResource(Res.string.invite_confirm_server_title),
        subtitle = stringResource(Res.string.invite_confirm_server_body, host),
        onBack = onCancel,
        modifier = modifier,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Row(
                modifier = Modifier.padding(Spacing.lg),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(ListenUpIcons.Storage, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = host,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        if (signedInElsewhere) {
            Text(
                text = stringResource(Res.string.invite_confirm_server_signed_out_warning),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }

        ListenUpButton(
            onClick = onConfirm,
            modifier = Modifier.remoteFocusRing(corner = 28.dp),
            text = stringResource(Res.string.invite_confirm_server_continue),
        )
        ListenUpButton(
            onClick = onCancel,
            modifier = Modifier.remoteFocusRing(corner = 28.dp),
            text = stringResource(Res.string.invite_confirm_server_cancel),
            filled = false,
        )
    }
}

@Composable
internal fun ClaimStep(
    preview: InvitePreview,
    onClaim: (password: String, firstName: String, lastName: String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!preview.valid) {
        ErrorStep(
            message =
                preview.invalidReason
                    ?: stringResource(Res.string.invite_no_longer_valid),
            onCancel = onCancel,
            modifier = modifier,
        )
        return
    }

    // Never saved: a secret must not reach the saved-instance Bundle.
    val password = remember { TextFieldState() }
    val firstName = rememberTextFieldState()
    val lastName = rememberTextFieldState()
    val focusManager = LocalFocusManager.current
    val sending = rememberFormSending()

    AuthScaffold(
        title = stringResource(Res.string.invite_invited_title),
        subtitle = "${preview.invitedByName} invited you to ${preview.serverName}. Set a password to finish.",
        badge = AuthBadge(icon = ListenUpIcons.Storage, label = preview.serverName),
        onBack = onCancel,
        modifier = modifier,
    ) {
        InvitePreviewCard(preview)

        ListenUpTextField(
            state = firstName,
            modifier = Modifier.remoteFocusRing(corner = 20.dp),
            label = stringResource(Res.string.auth_first_name),
            leadingIcon = ListenUpIcons.Person,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
        )

        ListenUpTextField(
            state = lastName,
            modifier = Modifier.remoteFocusRing(corner = 20.dp),
            label = stringResource(Res.string.auth_last_name),
            leadingIcon = ListenUpIcons.Person,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
        )

        ListenUpTextField(
            state = password,
            modifier = Modifier.remoteFocusRing(corner = 20.dp),
            label = stringResource(Res.string.auth_password_label),
            supportingText = "At least 8 characters",
            leadingIcon = ListenUpIcons.Lock,
            obfuscation = TextObfuscationMode.Hidden,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            onKeyboardAction = {
                sending.leaveFields()
                onClaim(password.text.toString(), firstName.text.toString(), lastName.text.toString())
            },
        )

        ListenUpButton(
            onClick = { onClaim(password.text.toString(), firstName.text.toString(), lastName.text.toString()) },
            modifier = Modifier.focusRequester(sending.button).remoteFocusRing(corner = 28.dp),
            text = stringResource(Res.string.invite_get_started),
            leadingIcon = ListenUpIcons.Login,
            enabled = firstName.text.isNotBlank() && lastName.text.isNotBlank() && password.text.isNotBlank(),
        )
    }
}

@Composable
private fun InvitePreviewCard(
    preview: InvitePreview,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PreviewRow(
                label = stringResource(Res.string.common_server),
                value = preview.serverName,
                icon = ListenUpIcons.Storage,
            )
            PreviewRow(
                label = stringResource(Res.string.invite_invited_by),
                value = preview.invitedByName,
                icon = ListenUpIcons.Person,
            )
            Text(
                text = stringResource(Res.string.auth_your_email, preview.email),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PreviewRow(
    label: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun ErrorStep(
    message: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        AuthScaffold(
            title = stringResource(Res.string.invite_problem_title),
            subtitle = message,
            onBack = onCancel,
        ) {
            ListenUpButton(
                onClick = onCancel,
                text = stringResource(Res.string.common_dismiss),
                modifier = Modifier.remoteFocusRing(corner = 28.dp),
            )
        }
    }
}
