package com.calypsan.listenup.client.features.shell.components

import com.calypsan.listenup.client.features.devicesignin.remoteFocusRing
import com.calypsan.listenup.client.features.devicesignin.TouchTargetsOnlyForTouch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.presentation.connection.ConnectionHealthUi
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_dismiss
import listenup.composeapp.generated.resources.shell_session_lapsed_body
import listenup.composeapp.generated.resources.shell_session_lapsed_sign_in
import listenup.composeapp.generated.resources.shell_session_lapsed_title
import listenup.composeapp.generated.resources.shell_update_available_body
import listenup.composeapp.generated.resources.shell_update_available_title
import org.jetbrains.compose.resources.stringResource
import com.calypsan.listenup.client.design.theme.ContentShapes

/**
 * Shell-level connection-health banner. Renders one pill per non-[ConnectionHealthUi.Hidden]
 * state: session-lapse ("Signed out — sign in to sync" + Sign-in) and contract-version-skew
 * ("Update available" + Dismiss). Deliberately has no unreachable-server state — offline-first
 * means there's no ambient "offline" banner; connectivity surfaces only at point of need (book
 * detail, player), not as shell chrome.
 *
 * Hard rules (spec §10): never modal, never blocks navigation/playback/browse; no
 * auto-navigation on state entry — the only navigation is the user tapping Sign in.
 *
 * **[ConnectionHealthUi.SessionExpired] is not dismissible** — it is the only sign-in affordance in
 * the authenticated shell, so hiding it strands the user in a session they cannot repair. Only
 * [ConnectionHealthUi.Outdated] can be dismissed, through the persisted dismissal [onDismiss].
 * A colour-container pill.
 */
@Composable
fun ConnectionHealthBanner(
    state: ConnectionHealthUi,
    onSignIn: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        ConnectionHealthUi.Hidden -> {
            return
        }

        ConnectionHealthUi.SessionExpired -> {
            BannerPill(
                modifier = modifier,
                container = MaterialTheme.colorScheme.errorContainer,
                onContainer = MaterialTheme.colorScheme.onErrorContainer,
                icon = ListenUpIcons.AccountCircleFilled,
                title = stringResource(Res.string.shell_session_lapsed_title),
                body = stringResource(Res.string.shell_session_lapsed_body),
                actionLabel = stringResource(Res.string.shell_session_lapsed_sign_in),
                onAction = onSignIn,
                // Deliberately NOT dismissible. This banner is the only route to sign-in from the
                // authenticated shell, so a close button removes the user's sole way back to a
                // working session. It was also stickier than it looked: [ConnectionHealthUi] is a
                // `data object` here, so `remember(state)` never re-keyed and one tap hid it for
                // the life of the composition — surviving every navigation, until the app was
                // relaunched. The lapse is not transient chrome; it is resolved by signing in.
                onClose = null,
            )
        }

        is ConnectionHealthUi.Outdated -> {
            BannerPill(
                modifier = modifier,
                container = MaterialTheme.colorScheme.tertiaryContainer,
                onContainer = MaterialTheme.colorScheme.onTertiaryContainer,
                icon = ListenUpIcons.InfoFilled,
                title = stringResource(Res.string.shell_update_available_title),
                body =
                    stringResource(
                        Res.string.shell_update_available_body,
                        state.clientVersion,
                        state.serverVersion,
                    ),
                actionLabel = stringResource(Res.string.common_dismiss),
                onAction = onDismiss,
                onClose = null,
            )
        }
    }
}

/**
 * Shared pill scaffold for [ConnectionHealthBanner]'s visible states: a rounded [Surface] with a
 * leading icon, title/body text column, a primary action [Button], and an optional trailing
 * dismiss [IconButton] ([onClose] is `null` when the primary action already is the dismissal).
 */
@Composable
private fun BannerPill(
    container: Color,
    onContainer: Color,
    icon: ImageVector,
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = ContentShapes.card,
        color = container,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.lg, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = onContainer,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = onContainer,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    color = onContainer.copy(alpha = 0.85f),
                )
            }
            TouchTargetsOnlyForTouch {
                Button(
                    onClick = {
                        haptics.press()
                        onAction()
                    },
                    modifier = Modifier.remoteFocusRing(corner = 20.dp),
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = onContainer,
                            contentColor = container,
                        ),
                ) {
                    Text(actionLabel)
                }
            }
            if (onClose != null) {
                IconButton(
                    onClick = {
                        haptics.press()
                        onClose()
                    },
                ) {
                    Icon(
                        imageVector = ListenUpIcons.CloseFilled,
                        contentDescription = stringResource(Res.string.common_dismiss),
                        tint = onContainer,
                    )
                }
            }
        }
    }
}
