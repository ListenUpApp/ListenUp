package com.calypsan.listenup.client.design.components

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.compositionLocalOf

/**
 * CompositionLocal for app-wide snackbar access.
 * Allows any screen to show snackbars that appear above the mini player.
 */
val LocalSnackbarHostState =
    compositionLocalOf<SnackbarHostState> {
        error("No SnackbarHostState provided")
    }

/**
 * Shows [message] in place of whatever is showing, so that what the person just did isn't reported late, behind
 * something older.
 */
internal suspend fun SnackbarHostState.showInstead(
    message: String,
    actionLabel: String? = null,
    duration: SnackbarDuration = SnackbarDuration.Short,
): SnackbarResult {
    currentSnackbarData?.dismiss()
    return showSnackbar(message = message, actionLabel = actionLabel, duration = duration)
}
