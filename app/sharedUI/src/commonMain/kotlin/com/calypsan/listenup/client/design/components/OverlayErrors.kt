package com.calypsan.listenup.client.design.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics

/**
 * What went wrong while a sheet or dialog is open, for one that stays open when its request fails. Passed to its
 * wrapper ([ListenUpAlertDialog], [ListenUpBasicDialog], [AdaptiveSheet]), it takes the errors the app would otherwise
 * keep back until the sheet or dialog closes. An error it takes is said here only.
 */
@Stable
class OverlayErrors internal constructor(
    initial: String? = null,
) {
    /** The latest error, in words for the reader; null when there is none. */
    var message: String? by mutableStateOf(initial)
        private set

    /** Say [message], in place of any before it. */
    fun show(message: String) {
        this.message = message
    }

    /** Take the message away: the reader is trying again. */
    fun clear() {
        message = null
    }

    internal companion object {
        val Saver = Saver<OverlayErrors, String>(save = { it.message }, restore = ::OverlayErrors)
    }
}

/** An [OverlayErrors] for the sheet or dialog this is called beside. The message outlives the device being turned. */
@Composable
fun rememberOverlayErrors(): OverlayErrors = rememberSaveable(saver = OverlayErrors.Saver) { OverlayErrors() }

/** What [errors] has to say, announced as it appears; nothing while there is no error. */
@Composable
internal fun OverlayErrorText(
    errors: OverlayErrors,
    modifier: Modifier = Modifier,
) {
    val message = errors.message ?: return
    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}
