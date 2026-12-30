package com.calypsan.listenup.client.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.calypsan.listenup.api.result.onFailure
import com.calypsan.listenup.client.core.suspendRunCatching
import com.calypsan.listenup.client.features.profiles.MainButton
import com.calypsan.listenup.client.features.profiles.QuietButton
import com.calypsan.listenup.client.features.profiles.RoomMessage
import com.calypsan.listenup.client.presentation.error.localizedString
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
 * @param onChangeServer Leaves the server. A failure is said here, and nothing has been forgotten.
 * @param onBack Leads to whatever opened this screen. When nothing did, Back changes server.
 */
@Composable
internal fun ServerNotSetUpScreen(
    onTryAgain: suspend () -> Unit,
    onChangeServer: suspend () -> Unit,
    onBack: (() -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    val changeServer: () -> Unit = {
        scope.launch {
            problem = null
            suspendRunCatching { onChangeServer() }.onFailure { problem = it.localizedString() }
        }
    }
    BackHandler(onBack = onBack ?: changeServer)
    RoomMessage(
        title = stringResource(Res.string.tv_not_set_up),
        texts = listOfNotNull(stringResource(Res.string.tv_not_set_up_text), problem),
    ) {
        MainButton(stringResource(Res.string.common_try_again), onClick = { scope.launch { onTryAgain() } })
        QuietButton(stringResource(Res.string.auth_change_server), onClick = changeServer)
    }
}
