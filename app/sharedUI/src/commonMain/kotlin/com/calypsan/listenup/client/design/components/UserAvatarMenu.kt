
package com.calypsan.listenup.client.design.components

import androidx.compose.runtime.Immutable
import listenup.composeapp.generated.resources.profiles_menu_switch_playing
import listenup.composeapp.generated.resources.profiles_menu_switch
import listenup.composeapp.generated.resources.profiles_menu_add
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.model.User
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import org.jetbrains.compose.resources.stringResource
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_administration
import listenup.composeapp.generated.resources.common_loading
import listenup.composeapp.generated.resources.common_my_profile
import listenup.composeapp.generated.resources.common_settings
import listenup.composeapp.generated.resources.common_sign_out
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import listenup.composeapp.generated.resources.common_profile

/**
 * Circular avatar for the logged-in user with a dropdown menu.
 *
 * Used in the shell top bar to give the current user access to profile,
 * settings, administration, and sign-out actions.
 *
 * For displaying any user's avatar without a menu, use [UserAvatar] instead.
 *
 * @param user The current user entity (null shows placeholder)
 * @param expanded Whether the dropdown menu is expanded
 * @param onExpandedChange Callback when expanded state changes
 * @param onMyProfileClick Callback when My Profile is clicked
 * @param onAdminClick Callback when Administration is clicked (only shown for admin users)
 * @param onSettingsClick Callback when Settings is clicked
 * @param onSignOutClick Callback when Sign out is clicked
 * @param modifier Optional modifier
 * @param profileEntry Adding someone to this device, or switching to someone else on it. Null leaves the row out.
 */
@Composable
fun UserAvatarMenu(
    user: User?,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onMyProfileClick: () -> Unit,
    onAdminClick: (() -> Unit)? = null,
    onSettingsClick: (() -> Unit)? = null,
    onSignOutClick: () -> Unit,
    modifier: Modifier = Modifier,
    showLabel: Boolean = false,
    profileEntry: ProfileMenuEntry? = null,
) {
    Box(modifier = modifier) {
        // Anchor: a labelled pill (name + email + chevron) on wide chrome, or the bare circle.
        if (showLabel && user != null) {
            UserAvatarPill(user = user, onClick = { onExpandedChange(true) })
        } else {
            UserAvatarCircle(
                user = user,
                onClick = { onExpandedChange(true) },
            )
        }

        // Dropdown menu
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            UserAvatarMenuContent(
                user = user,
                onExpandedChange = onExpandedChange,
                onMyProfileClick = onMyProfileClick,
                onAdminClick = onAdminClick,
                onSettingsClick = onSettingsClick,
                onSignOutClick = onSignOutClick,
                profileEntry = profileEntry,
            )
        }
    }
}

/**
 * Labelled avatar anchor for wide chrome (top bar): a tonal pill showing the avatar, the user's
 * display name and email, and an expand chevron. The whole pill is the click target.
 */
@Composable
private fun UserAvatarPill(
    user: User,
    onClick: () -> Unit,
) {
    val haptics = LocalHaptics.current
    Surface(
        onClick = {
            haptics.press()
            onClick()
        },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.semantics { role = Role.Button },
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            UserAvatar(userId = user.id.value, size = AvatarSize.Small, fallbackName = user.displayName)
            Column {
                Text(
                    text = user.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = user.email,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = ListenUpIcons.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun UserAvatarCircle(
    user: User?,
    onClick: () -> Unit,
) {
    val haptics = LocalHaptics.current
    // On its own the circle reads as the user's initials; it is the way into the profile menu.
    val profileLabel = stringResource(Res.string.common_profile)
    val anchorSemantics =
        Modifier.clearAndSetSemantics {
            contentDescription = profileLabel
            role = Role.Button
            onClick {
                onClick()
                true
            }
        }
    if (user != null) {
        UserAvatar(
            userId = user.id.value,
            size = AvatarSize.Medium,
            modifier = anchorSemantics,
            onClick = onClick,
            fallbackName = user.displayName,
        )
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                anchorSemantics
                    .size(AvatarSize.Medium.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable {
                        haptics.press()
                        onClick()
                    },
        ) {
            Text(
                text = "?",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun UserAvatarMenuContent(
    user: User?,
    onExpandedChange: (Boolean) -> Unit,
    onMyProfileClick: () -> Unit,
    onAdminClick: (() -> Unit)?,
    onSettingsClick: (() -> Unit)?,
    onSignOutClick: () -> Unit,
    profileEntry: ProfileMenuEntry?,
) {
    val haptics = LocalHaptics.current

    // Header with user info (non-clickable)
    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (user != null) {
            Text(
                text = user.displayName,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = user.email,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            // Loading state - user data not yet available
            Text(
                text = stringResource(Res.string.common_loading),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    HorizontalDivider()

    // My Profile menu item
    DropdownMenuItem(
        text = { Text(stringResource(Res.string.common_my_profile)) },
        leadingIcon = { Icon(ListenUpIcons.AccountCircle, contentDescription = null) },
        onClick = {
            haptics.press()
            onExpandedChange(false)
            onMyProfileClick()
        },
    )

    // Administration menu item - only shown for admin users
    if (user?.isAdmin == true && onAdminClick != null) {
        DropdownMenuItem(
            text = { Text(stringResource(Res.string.common_administration)) },
            leadingIcon = { Icon(ListenUpIcons.AdminPanelSettings, contentDescription = null) },
            onClick = {
                haptics.press()
                onExpandedChange(false)
                onAdminClick()
            },
        )
    }

    if (onSettingsClick != null) {
        DropdownMenuItem(
            text = { Text(stringResource(Res.string.common_settings)) },
            leadingIcon = { Icon(ListenUpIcons.Settings, contentDescription = null) },
            onClick = {
                haptics.press()
                onExpandedChange(false)
                onSettingsClick()
            },
        )
    }

    if (profileEntry != null) {
        DropdownMenuItem(
            text = { ProfileEntryText(profileEntry) },
            leadingIcon = {
                Icon(
                    if (profileEntry.isShared) ListenUpIcons.Group else ListenUpIcons.PersonAdd,
                    contentDescription = null,
                )
            },
            onClick = {
                haptics.press()
                onExpandedChange(false)
                profileEntry.onClick()
            },
        )
    }

    DropdownMenuItem(
        text = { Text(stringResource(Res.string.common_sign_out)) },
        leadingIcon = { Icon(ListenUpIcons.Logout, contentDescription = null) },
        onClick = {
            haptics.press()
            onExpandedChange(false)
            onSignOutClick()
        },
    )
}

/**
 * The menu's one row about the people on this device: "Switch profile" once it [isShared], "Add profile" until then.
 *
 * @property isPlaying A book is playing, which switching stops: the row says so, and nothing has to interrupt later.
 */
@Immutable
data class ProfileMenuEntry(
    val isShared: Boolean,
    val isPlaying: Boolean,
    val onClick: () -> Unit,
)

@Composable
private fun ProfileEntryText(entry: ProfileMenuEntry) {
    if (!entry.isShared) {
        Text(stringResource(Res.string.profiles_menu_add))
        return
    }
    Column {
        Text(stringResource(Res.string.profiles_menu_switch))
        if (entry.isPlaying) {
            Text(
                stringResource(Res.string.profiles_menu_switch_playing),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
