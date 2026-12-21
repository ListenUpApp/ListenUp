package com.calypsan.listenup.client.design.components

import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.common_ok
import org.jetbrains.compose.resources.stringResource

/**
 * A dialog that draws all of its own content, at the Material dialog width. Every raw dialog in the app is one of the
 * wrappers in this package, because each counts itself as an open overlay: a message shown meanwhile waits for it.
 *
 * @param errors for a dialog that stays open when its request fails; [content] shows them, with [OverlayErrorText].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListenUpBasicDialog(
    onDismissRequest: () -> Unit,
    errors: OverlayErrors? = null,
    content: @Composable () -> Unit,
) {
    CountAsOpenOverlay(errors)
    BasicAlertDialog(onDismissRequest = onDismissRequest, content = content)
}

/** A dialog that fills the window, for an editor on a phone. */
@Composable
internal fun ListenUpFullScreenDialog(
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit,
) {
    CountAsOpenOverlay()
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        content = content,
    )
}

/**
 * The Material date picker in its dialog. OK commits the picked day and closes, Cancel presses and closes.
 *
 * @param onPick the picked day at UTC midnight, in epoch milliseconds. Not called when no day is selected, which plays
 *   no commit haptic either: nothing was committed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListenUpDatePickerDialog(
    state: DatePickerState,
    onPick: (utcMidnightMs: Long) -> Unit,
    onDismiss: () -> Unit,
) {
    CountAsOpenOverlay()
    val haptics = LocalHaptics.current
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let { picked ->
                        haptics.commit()
                        onPick(picked)
                    }
                    onDismiss()
                },
            ) {
                Text(stringResource(Res.string.common_ok))
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    haptics.press()
                    onDismiss()
                },
            ) {
                Text(stringResource(Res.string.common_cancel))
            }
        },
        shape = MaterialTheme.shapes.large,
    ) {
        DatePicker(state = state)
    }
}
