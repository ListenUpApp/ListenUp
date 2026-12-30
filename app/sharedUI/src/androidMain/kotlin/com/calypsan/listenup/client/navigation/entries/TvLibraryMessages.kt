package com.calypsan.listenup.client.navigation.entries

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.features.profiles.MainButton
import com.calypsan.listenup.client.features.profiles.QuietButton
import com.calypsan.listenup.client.features.profiles.RoomMessage
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_sign_out
import listenup.composeapp.generated.resources.common_try_again
import listenup.composeapp.generated.resources.tv_no_library
import listenup.composeapp.generated.resources.tv_no_library_text
import org.jetbrains.compose.resources.stringResource

/** A television whose administrator hasn't made a library yet. */
@Composable
internal fun NoLibraryScreen(
    onTryAgain: () -> Unit,
    onSignOut: () -> Unit,
) = NoWayInScreen(
    title = stringResource(Res.string.tv_no_library),
    text = stringResource(Res.string.tv_no_library_text),
    onTryAgain = onTryAgain,
    onSignOut = onSignOut,
)

/** Why there is no library to show on a television: asking again comes first, and signing out is the way elsewhere. */
@Composable
private fun NoWayInScreen(
    title: String,
    text: String,
    onTryAgain: () -> Unit,
    onSignOut: () -> Unit,
) {
    RoomMessage(title = title, texts = [text]) {
        MainButton(stringResource(Res.string.common_try_again), onClick = onTryAgain)
        QuietButton(stringResource(Res.string.common_sign_out), onClick = onSignOut)
    }
}
