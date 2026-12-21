package com.calypsan.listenup.client.design.components

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.common_ok
import org.jetbrains.compose.resources.stringResource

/**
 * The Material 3 time picker in its dialog, for choosing a time of day. Built as [ListenUpDatePicker]'s dialog is:
 * the same shape, OK commits with the commit haptic and Cancel presses.
 *
 * @param title What is being chosen, e.g. "Select start time".
 * @param initialMinuteOfDay The time the dial opens at, in minutes after midnight (0..1439).
 * @param is24Hour Whether the dial shows 24-hour time; follow the device's clock setting.
 * @param onConfirm Invoked with the chosen time, in minutes after midnight, when OK is pressed.
 * @param onDismiss Invoked when the dialog is cancelled or dismissed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListenUpTimePickerDialog(
    title: String,
    initialMinuteOfDay: Int,
    is24Hour: Boolean,
    onConfirm: (minuteOfDay: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    CountAsOpenOverlay()
    val haptics = LocalHaptics.current
    val state =
        rememberTimePickerState(
            initialHour = initialMinuteOfDay / MINUTES_PER_HOUR,
            initialMinute = initialMinuteOfDay % MINUTES_PER_HOUR,
            is24Hour = is24Hour,
        )
    TimePickerDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        confirmButton = {
            TextButton(
                onClick = {
                    haptics.commit()
                    onConfirm(state.hour * MINUTES_PER_HOUR + state.minute)
                },
            ) { Text(stringResource(Res.string.common_ok)) }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    haptics.press()
                    onDismiss()
                },
            ) { Text(stringResource(Res.string.common_cancel)) }
        },
        shape = MaterialTheme.shapes.large,
    ) {
        TimePicker(state = state)
    }
}

private const val MINUTES_PER_HOUR = 60
