package com.calypsan.listenup.client.features.shell.components

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.calypsan.listenup.api.error.SyncError
import com.calypsan.listenup.client.design.components.AppSnackbarHost
import com.calypsan.listenup.core.error.ErrorBus
import org.koin.compose.koinInject

/**
 * The app's one place for messages: the snackbar every screen shows its own on, and the errors any part of the app
 * reports. It sits above every screen, so an error reaches the reader whichever one is up, and is shown once.
 *
 * @param onReconnect tries the realtime connection again, the one error the app can retry for the reader.
 */
@Composable
internal fun AppMessages(
    snackbarHostState: SnackbarHostState,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier,
    errorBus: ErrorBus = koinInject(),
) {
    AppSnackbarHost(hostState = snackbarHostState, modifier = modifier)
    GlobalErrorSnackbar(
        snackbarHostState = snackbarHostState,
        canRetry = { it is SyncError.RealtimeDisconnected },
        onRetry = { error -> if (error is SyncError.RealtimeDisconnected) onReconnect() },
        errorBus = errorBus,
    )
}
