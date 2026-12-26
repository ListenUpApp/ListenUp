package com.calypsan.listenup.client.features.devicesignin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.design.components.AvatarSize
import com.calypsan.listenup.client.design.components.NamedAvatar
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.device_sign_in_tv_pin_joining
import listenup.composeapp.generated.resources.device_sign_in_tv_pin_password
import listenup.composeapp.generated.resources.device_sign_in_tv_pin_staying
import listenup.composeapp.generated.resources.device_sign_in_tv_pin_step_add
import listenup.composeapp.generated.resources.device_sign_in_tv_pin_step_profile
import listenup.composeapp.generated.resources.device_sign_in_tv_pin_title
import listenup.composeapp.generated.resources.device_sign_in_tv_pin_waits
import listenup.composeapp.generated.resources.device_sign_in_tv_pin_where
import listenup.composeapp.generated.resources.profile_edit_profile
import listenup.composeapp.generated.resources.profiles_pin_add
import org.jetbrains.compose.resources.stringResource

/** How often to look whether the PIN is there. */
private val LookEvery = 4.seconds

/**
 * Someone needs a PIN before two people can use this device, and makes it on their phone rather than with a remote.
 *
 * @param isJoining Whether they are the new person, rather than the one who was here first.
 * @param onLook Goes on if they have a PIN by now. Asked again and again while this shows.
 */
@Composable
internal fun PinOnPhoneScreen(
    face: ProfileFace,
    serverName: String?,
    isJoining: Boolean,
    onLook: suspend () -> Unit,
    onPassword: () -> Unit,
) {
    val currentOnLook by rememberUpdatedState(onLook)
    LaunchedEffect(Unit) {
        while (true) {
            delay(LookEvery)
            currentOnLook()
        }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val name = face.firstName
    RoomTheme {
        RoomColumns(
            words = {
                RoomServer(serverName)
                NamedAvatar(
                    userId = face.userId,
                    name = face.name,
                    modifier = Modifier.padding(top = 24.dp),
                    size = AvatarSize.Tile,
                )
                RoomTitle(stringResource(Res.string.device_sign_in_tv_pin_title, name))
                RoomLead(
                    if (isJoining) {
                        stringResource(Res.string.device_sign_in_tv_pin_joining, name)
                    } else {
                        stringResource(Res.string.device_sign_in_tv_pin_staying)
                    },
                )
            },
            buttons = {
                RemoteButton(
                    text = stringResource(Res.string.device_sign_in_tv_pin_password, name),
                    onClick = onPassword,
                    modifier = Modifier.focusRequester(focus),
                )
            },
            panel = {
                RoomPanel {
                    Text(
                        text = stringResource(Res.string.device_sign_in_tv_pin_where, name),
                        style = roomText(size = 24.sp, line = 30.sp, weight = FontWeight.Bold),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Step(1, AnnotatedString(stringResource(Res.string.device_sign_in_tv_pin_step_profile)))
                    Step(
                        2,
                        stringResource(Res.string.device_sign_in_tv_pin_step_add)
                            .withBold(
                                stringResource(Res.string.profile_edit_profile),
                                stringResource(Res.string.profiles_pin_add),
                            ),
                    )
                    Text(
                        text = stringResource(Res.string.device_sign_in_tv_pin_waits),
                        style = roomText(size = 17.sp, line = 23.sp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
        )
    }
}

@Composable
private fun Step(
    number: Int,
    text: AnnotatedString,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            modifier =
                Modifier
                    .size(28.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape)
                    .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(number.toString(), style = roomText(size = 14.5.sp, line = 18.sp, weight = FontWeight.Bold))
        }
        Text(text, style = roomText(size = 18.sp, line = 24.sp))
    }
}
