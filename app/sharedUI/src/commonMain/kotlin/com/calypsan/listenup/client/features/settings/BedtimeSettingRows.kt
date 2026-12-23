package com.calypsan.listenup.client.features.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.calypsan.listenup.client.design.components.ListenUpAlertDialog
import com.calypsan.listenup.client.design.components.ListenUpTimePickerDialog
import com.calypsan.listenup.client.design.components.SettingRow
import com.calypsan.listenup.client.design.components.SettingToggleRow
import com.calypsan.listenup.client.design.components.ValuePill
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.features.nowplaying.components.SleepCustomStepper
import com.calypsan.listenup.client.features.nowplaying.components.rememberIs24HourClock
import com.calypsan.listenup.client.features.nowplaying.components.rememberTimeOfDayFormatter
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.playback.SleepTimerChoices
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.common_ok
import listenup.composeapp.generated.resources.player_end_of_chapter
import listenup.composeapp.generated.resources.player_sheet_custom
import listenup.composeapp.generated.resources.settings_bedtime
import listenup.composeapp.generated.resources.settings_bedtime_ends
import listenup.composeapp.generated.resources.settings_bedtime_next_day
import listenup.composeapp.generated.resources.settings_bedtime_off_hint
import listenup.composeapp.generated.resources.settings_bedtime_on_hint
import listenup.composeapp.generated.resources.settings_bedtime_pick_end
import listenup.composeapp.generated.resources.settings_bedtime_pick_start
import listenup.composeapp.generated.resources.settings_bedtime_same_time
import listenup.composeapp.generated.resources.settings_bedtime_sleep_after
import listenup.composeapp.generated.resources.settings_bedtime_starts
import org.jetbrains.compose.resources.stringResource

/**
 * The Sleep timer group's bedtime rows: the Bedtime switch and, while it is on, Starts, Ends and Sleep after — plain
 * rows under the switch's tile, since they are its details rather than settings of their own.
 * A pick that would end bedtime at the minute it starts is not saved; the Ends row says why until a valid pick.
 *
 * @param bedtime The saved bedtime.
 * @param defaultSleepMinutes The default sleep timer, where Custom opens when the length is End of chapter.
 * @param availability Whether the server can keep bedtime. While it can't, every row is grayed and explains.
 * @param accent The group's accent, for the leading tile.
 * @param actions Where the changes go.
 */
@Composable
internal fun BedtimeSettingRows(
    bedtime: BedtimeSettings,
    availability: FeatureAvailability,
    defaultSleepMinutes: Int?,
    accent: Color,
    actions: SettingsActions,
) {
    SettingToggleRow(
        icon = ListenUpIcons.BedtimeFilled,
        accent = accent,
        title = stringResource(Res.string.settings_bedtime),
        anchor = SettingId.BEDTIME,
        subtitle =
            stringResource(
                if (bedtime.enabled) Res.string.settings_bedtime_on_hint else Res.string.settings_bedtime_off_hint,
            ),
        checked = bedtime.enabled,
        onCheckedChange = actions.onBedtimeEnabledChange,
        availability = availability,
    )
    if (!bedtime.enabled) return

    var sameAsStart by rememberSaveable { mutableStateOf(false) }
    val window = bedtime.window
    val pickWindow = { start: Int, end: Int ->
        sameAsStart = start == end
        if (!sameAsStart && (start != window.startMinute || end != window.endMinute)) {
            actions.onBedtimeWindowChange(start, end)
        }
    }
    val formatTime = rememberTimeOfDayFormatter()
    TimeOfDayRow(
        title = stringResource(Res.string.settings_bedtime_starts),
        anchor = SettingId.BEDTIME_STARTS,
        minuteOfDay = window.startMinute,
        value = formatTime(window.startMinute),
        availability = availability,
        pickerTitle = stringResource(Res.string.settings_bedtime_pick_start),
        onPick = { start -> pickWindow(start, window.endMinute) },
    )
    val endTime = formatTime(window.endMinute)
    TimeOfDayRow(
        title = stringResource(Res.string.settings_bedtime_ends),
        anchor = SettingId.BEDTIME_ENDS,
        minuteOfDay = window.endMinute,
        value =
            if (window.endMinute <= window.startMinute) {
                stringResource(Res.string.settings_bedtime_next_day, endTime)
            } else {
                endTime
            },
        availability = availability,
        pickerTitle = stringResource(Res.string.settings_bedtime_pick_end),
        onPick = { end -> pickWindow(window.startMinute, end) },
        error = if (sameAsStart) stringResource(Res.string.settings_bedtime_same_time) else null,
    )
    SleepAfterRow(
        length = bedtime.length,
        availability = availability,
        defaultSleepMinutes = defaultSleepMinutes,
        onLengthChange = actions.onBedtimeLengthChange,
    )
}

/**
 * A setting that holds a time of day: the time in a value pill, which opens the Material 3 time picker in the
 * device's 12- or 24-hour form.
 *
 * @param title What the time is, e.g. "Starts".
 * @param minuteOfDay The time, in minutes after midnight; the picker opens at it.
 * @param value The time as the row shows it, e.g. "7:00 AM · next day".
 * @param pickerTitle The picker's title, e.g. "Select start time".
 * @param availability Whether the server can keep bedtime.
 * @param onPick Invoked with the picked time, in minutes after midnight.
 * @param anchor Which setting this is, for a search result to land on.
 * @param error Why the row refused the last pick, or null.
 */
@Composable
private fun TimeOfDayRow(
    title: String,
    minuteOfDay: Int,
    value: String,
    availability: FeatureAvailability,
    pickerTitle: String,
    onPick: (minuteOfDay: Int) -> Unit,
    anchor: SettingId,
    error: String? = null,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    SettingRow(
        title = title,
        anchor = anchor,
        error = error,
        availability = availability,
        optionName = stringResource(Res.string.settings_bedtime),
    ) {
        ValuePill(
            value = value,
            onClick = if (availability.isAvailable) ({ picking = true }) else null,
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
    if (picking) {
        ListenUpTimePickerDialog(
            title = pickerTitle,
            initialMinuteOfDay = minuteOfDay,
            is24Hour = rememberIs24HourClock(),
            onConfirm = { picked ->
                picking = false
                onPick(picked)
            },
            onDismiss = { picking = false },
        )
    }
}

/** One entry of the Sleep after menu: a length to save, or Custom, which opens the stepper. */
private sealed interface SleepAfterChoice {
    /** Save [mode] as bedtime's length. */
    data class Length(
        val mode: SleepTimerMode,
    ) : SleepAfterChoice

    /** Open the stepper to choose any length. */
    data object Custom : SleepAfterChoice
}

/**
 * How long bedtime's timer runs: the sleep sheet's choices in its order — End of chapter, the durations, then Custom,
 * which opens the sheet's stepper in a dialog. A custom length already saved is listed, and checked, among the
 * durations.
 */
@Composable
private fun SleepAfterRow(
    length: SleepTimerMode,
    availability: FeatureAvailability,
    defaultSleepMinutes: Int?,
    onLengthChange: (SleepTimerMode) -> Unit,
) {
    var customOpen by rememberSaveable { mutableStateOf(false) }
    val endOfChapter = stringResource(Res.string.player_end_of_chapter)
    val custom = stringResource(Res.string.player_sheet_custom)
    val savedMinutes = (length as? SleepTimerMode.Duration)?.minutes
    val minutes =
        savedMinutes
            ?.takeUnless { it in SleepTimerChoices.DURATION_MINUTES }
            ?.let { (SleepTimerChoices.DURATION_MINUTES + it).sorted() }
            ?: SleepTimerChoices.DURATION_MINUTES
    SelectorRow(
        icon = null,
        accent = MaterialTheme.colorScheme.secondary,
        title = stringResource(Res.string.settings_bedtime_sleep_after),
        anchor = SettingId.BEDTIME_SLEEP_AFTER,
        subtitle = null,
        selectedValue = SleepAfterChoice.Length(length),
        options =
            buildList<SleepAfterChoice> {
                add(SleepAfterChoice.Length(SleepTimerMode.EndOfChapter))
                minutes.forEach { add(SleepAfterChoice.Length(SleepTimerMode.Duration(it))) }
                add(SleepAfterChoice.Custom)
            },
        formatValue = { choice ->
            when (choice) {
                SleepAfterChoice.Custom -> custom
                is SleepAfterChoice.Length -> choice.mode.label(endOfChapter)
            }
        },
        onValueSelected = { choice ->
            when (choice) {
                SleepAfterChoice.Custom -> customOpen = true
                is SleepAfterChoice.Length -> onLengthChange(choice.mode)
            }
        },
        pillContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        pillContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        availability = availability,
        optionName = stringResource(Res.string.settings_bedtime),
    )
    if (customOpen) {
        CustomLengthDialog(
            startMinutes = savedMinutes ?: SleepTimerChoices.startingCustomMinutes(defaultSleepMinutes),
            onConfirm = { picked ->
                customOpen = false
                onLengthChange(SleepTimerMode.Duration(picked))
            },
            onDismiss = { customOpen = false },
        )
    }
}

/** The sleep sheet's custom stepper in a dialog: OK saves the minutes, Cancel leaves the length as it was. */
@Composable
private fun CustomLengthDialog(
    startMinutes: Int,
    onConfirm: (minutes: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var minutes by rememberSaveable { mutableIntStateOf(startMinutes) }
    ListenUpAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.settings_bedtime_sleep_after),
        confirmText = stringResource(Res.string.common_ok),
        onConfirm = { onConfirm(minutes) },
        dismissText = stringResource(Res.string.common_cancel),
        onDismiss = onDismiss,
    ) {
        SleepCustomStepper(
            minutes = minutes,
            onStep = { up -> minutes = SleepTimerChoices.stepCustom(minutes, up) },
            onStart = null,
        )
    }
}

/** A length as the menu names it: "30 min", "1 hour", or End of chapter. */
private fun SleepTimerMode.label(endOfChapter: String): String =
    when (this) {
        is SleepTimerMode.Duration -> label
        SleepTimerMode.EndOfChapter -> endOfChapter
    }
