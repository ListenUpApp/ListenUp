package com.calypsan.listenup.client.design.components

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.match_undo
import org.jetbrains.compose.resources.getString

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

/**
 * Offers to undo what [message] says was done, in place of whatever is showing. True when the person wants it undone.
 *
 * @param spokenUndo what a screen reader calls the button, "Undo: added Salt and Ivory", for one who has moved on from
 *   the message; null for the word on it.
 */
internal suspend fun SnackbarHostState.offerUndo(
    message: String,
    spokenUndo: String? = null,
): Boolean {
    currentSnackbarData?.takeUnless { it.visuals is ErrorSnackbarVisuals }?.dismiss()
    val offer = UndoSnackbarVisuals(message, getString(Res.string.match_undo), spokenUndo)
    return showSnackbar(offer) == SnackbarResult.ActionPerformed
}

/** Material's snackbars, with the button of an [offerUndo] under its spoken name. */
@Composable
internal fun AppSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    SnackbarHost(hostState = hostState, modifier = modifier) { data ->
        val offer = data.visuals as? UndoSnackbarVisuals
        if (offer?.spokenUndo == null) Snackbar(data) else UndoSnackbar(offer, onUndo = data::performAction)
    }
}

@Composable
private fun UndoSnackbar(
    offer: UndoSnackbarVisuals,
    onUndo: () -> Unit,
) {
    Snackbar(
        // The space Material leaves around the snackbar it draws itself.
        modifier = Modifier.padding(12.dp),
        action = {
            TextButton(
                onClick = onUndo,
                colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor),
                modifier = Modifier.semantics { offer.spokenUndo?.let { contentDescription = it } },
            ) { Text(offer.actionLabel) }
        },
    ) { Text(offer.message) }
}

private data class UndoSnackbarVisuals(
    override val message: String,
    override val actionLabel: String,
    val spokenUndo: String?,
) : SnackbarVisuals {
    override val duration: SnackbarDuration get() = SnackbarDuration.Long
    override val withDismissAction: Boolean get() = false
}

/** A snackbar that reports an error, which [showInstead] lets finish rather than replacing it. */
internal data class ErrorSnackbarVisuals(
    override val message: String,
    override val actionLabel: String?,
    override val duration: SnackbarDuration,
    override val withDismissAction: Boolean = false,
) : SnackbarVisuals
