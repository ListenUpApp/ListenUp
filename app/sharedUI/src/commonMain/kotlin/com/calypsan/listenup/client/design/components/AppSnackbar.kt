package com.calypsan.listenup.client.design.components

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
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
 * something older. An error is the exception: it is read to its end first, since what went wrong can't be asked for
 * again.
 */
internal suspend fun SnackbarHostState.showInstead(
    message: String,
    actionLabel: String? = null,
    duration: SnackbarDuration = SnackbarDuration.Short,
): SnackbarResult {
    currentSnackbarData?.takeUnless { it.visuals is ErrorSnackbarVisuals }?.dismiss()
    return showSnackbar(message = message, actionLabel = actionLabel, duration = duration)
}

/** A snackbar that reports an error, which [showInstead] lets finish rather than replacing it. */
internal data class ErrorSnackbarVisuals(
    override val message: String,
    override val actionLabel: String?,
    override val duration: SnackbarDuration,
    override val withDismissAction: Boolean = false,
) : SnackbarVisuals
