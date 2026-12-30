package com.calypsan.listenup.client.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import com.calypsan.listenup.client.features.profiles.MainButton
import com.calypsan.listenup.client.features.profiles.QuietButton
import com.calypsan.listenup.client.features.profiles.RoomMessage
import kotlinx.coroutines.launch
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.auth_change_server
import listenup.composeapp.generated.resources.common_try_again
import listenup.composeapp.generated.resources.tv_not_set_up
import listenup.composeapp.generated.resources.tv_not_set_up_text
import org.jetbrains.compose.resources.stringResource

/**
 * A television on a server that has no administrator yet. Making one takes a keyboard, so it sends for a phone or a
 * browser and waits.
 *
 * @param onChangeServer Shows the servers there are. This one stays until another is chosen.
 * @param onBack Where Back leads; null for out of the app.
 */
@Composable
internal fun ServerNotSetUpScreen(
    onTryAgain: suspend () -> Unit,
    onChangeServer: () -> Unit,
    onBack: (() -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    BackHandler(enabled = onBack != null) { onBack?.invoke() }
    RoomMessage(
        title = stringResource(Res.string.tv_not_set_up),
        texts = [stringResource(Res.string.tv_not_set_up_text)],
    ) {
        MainButton(stringResource(Res.string.common_try_again), onClick = { scope.launch { onTryAgain() } })
        QuietButton(stringResource(Res.string.auth_change_server), onClick = onChangeServer)
    }
}
