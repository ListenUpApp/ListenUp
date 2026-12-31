package com.calypsan.listenup.client.features.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.design.components.ListenUpDestructiveDialog
import com.calypsan.listenup.client.domain.model.SyncState
import com.calypsan.listenup.client.domain.model.AuthState
import com.calypsan.listenup.client.domain.repository.AuthSession
import com.calypsan.listenup.client.domain.repository.SyncRepository
import com.calypsan.listenup.client.domain.repository.SyncStatusRepository
import com.calypsan.listenup.client.domain.repository.UserRepository
import com.calypsan.listenup.client.features.permission.rememberPostNotificationsPermission
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.jetbrains.compose.resources.stringResource
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.shell_library_changed
import listenup.composeapp.generated.resources.shell_the_servers_library_has_changed

private val logger = KotlinLogging.logger {}

/** What every home of a signed-in person does when it opens, on a phone and on a television alike. */
@Composable
internal fun ShellStart(
    syncRepository: SyncRepository = koinInject(),
    userRepository: UserRepository = koinInject(),
    syncStatusRepository: SyncStatusRepository = koinInject(),
    authSession: AuthSession = koinInject(),
) {
    // Request POST_NOTIFICATIONS once at the post-auth entry point. The composable is
    // fire-and-forget: it prompts exactly once per session and has no effect on playback
    // regardless of whether the user grants or denies.
    rememberPostNotificationsPermission()

    // Trigger sync on shell entry (not just when Library is visible)
    LaunchedEffect(Unit) {
        val isAuthenticated = authSession.getAccessToken() != null
        val lastSyncTime = syncStatusRepository.getLastSyncTime()
        if (isAuthenticated && lastSyncTime == null) {
            val _ = syncRepository.sync()
        } else if (isAuthenticated || authSession.authState.value is AuthState.SessionLapsed) {
            // Already synced before — just reconnect the firehose and delta sync. A lapsed session sends nothing, but
            // is told when its own server is back.
            syncRepository.connectRealtime()
        }
    }

    // Fetch user data if missing from database but authenticated
    LaunchedEffect(Unit) {
        val hasTokens = authSession.getAccessToken() != null
        val existingUser = userRepository.getCurrentUser()

        if (hasTokens && existingUser == null) {
            logger.info { "User data missing but authenticated, fetching from server..." }
            val _ = userRepository.refreshCurrentUser()
        }
    }

    LibraryMismatchQuestion(syncRepository)
}

/** Asks before the library on this device is replaced, once the server says it has a different one. */
@Composable
private fun LibraryMismatchQuestion(syncRepository: SyncRepository) {
    val scope = rememberCoroutineScope()
    val syncState by syncRepository.syncState.collectAsStateWithLifecycle()

    // Library mismatch dialog state
    var libraryMismatchToShow by remember { mutableStateOf<SyncState.LibraryMismatch?>(null) }

    // Detect library mismatch from sync state
    LaunchedEffect(syncState) {
        if (syncState is SyncState.LibraryMismatch) {
            libraryMismatchToShow = syncState as SyncState.LibraryMismatch
        }
    }

    // Library mismatch dialog
    libraryMismatchToShow?.let { mismatch ->
        ListenUpDestructiveDialog(
            onDismissRequest = { libraryMismatchToShow = null },
            title = stringResource(Res.string.shell_library_changed),
            text =
                if (mismatch.hasPendingChanges) {
                    stringResource(Res.string.shell_the_servers_library_has_changed) +
                        "Would you like to resync with the new library?"
                } else {
                    "The server's library has changed. Your local data will be refreshed to match."
                },
            confirmText = if (mismatch.hasPendingChanges) "Discard & Resync" else "Resync",
            onConfirm = {
                libraryMismatchToShow = null
                scope.launch {
                    val _ = syncRepository.resetForNewLibrary(mismatch.actualLibraryId)
                }
            },
            dismissText = stringResource(Res.string.common_cancel),
            onDismiss = { libraryMismatchToShow = null },
        )
    }
}
