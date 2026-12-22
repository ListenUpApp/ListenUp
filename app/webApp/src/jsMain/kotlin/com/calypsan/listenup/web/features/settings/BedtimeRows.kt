package com.calypsan.listenup.web.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.playback.SleepTimerChoices
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Field
import com.calypsan.listenup.web.design.SelectField
import com.calypsan.listenup.web.design.SelectOption
import com.calypsan.listenup.web.design.SwitchField
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/**
 * The Sleep timer section's bedtime rows: the Bedtime switch and, while it is on, Starts, Ends and Sleep after, worded
 * as en.json's `settings.bedtime_*`.
 *
 * The times are the browser's own `<input type="time">`: its value is always 24-hour `HH:MM`, and the browser draws it
 * in the reader's locale. An end at or before the start is the next morning, and the Ends field says so. An end equal to
 * the start would be a bedtime that never runs: it is not saved, and Ends says why until the next valid pick.
 *
 * Sleep after offers the sleep panel's lengths in its order, End of chapter first, then Custom, which opens a minutes
 * field (1–720, as the panel's) with Save.
 */
@Composable
internal fun BedtimeRows(
    bedtime: BedtimeSettings,
    defaultSleepMinutes: Int?,
    onEnabled: (Boolean) -> Unit,
    onWindow: (startMinute: Int, endMinute: Int) -> Unit,
    onLength: (SleepTimerMode) -> Unit,
) {
    SettingRow(SettingId.BEDTIME, "set-switch") {
        SwitchField(
            label = "Bedtime",
            checked = bedtime.enabled,
            onChange = onEnabled,
            describedBy = BEDTIME_HINT_ID,
        )
        Span(attrs = {
            classes("set-switch-d")
            attr("id", BEDTIME_HINT_ID)
        }) {
            Text(bedtimeHint(bedtime.enabled))
        }
    }
    if (!bedtime.enabled) return

    var sameAsStart by remember { mutableStateOf(false) }
    val window = bedtime.window
    val pick = { start: Int, end: Int ->
        sameAsStart = start == end
        if (!sameAsStart) onWindow(start, end)
    }
    SettingRow(SettingId.BEDTIME_STARTS) {
        Field(
            label = "Starts",
            value = timeValue(window.startMinute),
            type = InputType.Time,
            onInput = { raw -> minuteOfDay(raw)?.let { start -> pick(start, window.endMinute) } },
        )
    }
    SettingRow(SettingId.BEDTIME_ENDS) {
        Field(
            label = "Ends",
            value = timeValue(window.endMinute),
            type = InputType.Time,
            onInput = { raw -> minuteOfDay(raw)?.let { end -> pick(window.startMinute, end) } },
            errorText = if (sameAsStart) "Can’t be the same as the start" else null,
            hint = if (window.endMinute <= window.startMinute) "Next day" else null,
        )
    }
    SettingRow(SettingId.BEDTIME_SLEEP_AFTER, "set-fields") {
        SleepAfter(length = bedtime.length, defaultSleepMinutes = defaultSleepMinutes, onLength = onLength)
    }
}

/** What Bedtime says under its name: what it does while on, what turning it on would do while off. */
internal fun bedtimeHint(enabled: Boolean): String =
    if (enabled) {
        "Starts a sleep timer when you press play"
    } else {
        "Turn on to start a sleep timer automatically during the hours you choose."
    }

/** Sleep after: End of chapter, the durations (with a saved custom length among them), and Custom. */
@Composable
private fun SleepAfter(
    length: SleepTimerMode,
    defaultSleepMinutes: Int?,
    onLength: (SleepTimerMode) -> Unit,
) {
    var customOpen by remember { mutableStateOf(false) }
    val savedMinutes = (length as? SleepTimerMode.Duration)?.minutes
    SelectField(
        label = "Sleep after",
        value = if (customOpen) CUSTOM_KEY else lengthKey(length),
        options = sleepAfterOptions(savedMinutes),
        onSelect = { raw ->
            customOpen = raw == CUSTOM_KEY
            if (!customOpen) lengthOf(raw)?.let(onLength)
        },
    )
    if (customOpen) {
        CustomLength(
            startMinutes = savedMinutes ?: SleepTimerChoices.startingCustomMinutes(defaultSleepMinutes),
            onSave = { minutes ->
                customOpen = false
                onLength(SleepTimerMode.Duration(minutes))
            },
        )
    }
}

/** Any whole number of minutes the panel's custom field takes; Save is disabled while the field holds nothing it can read. */
@Composable
private fun CustomLength(
    startMinutes: Int,
    onSave: (Int) -> Unit,
) {
    var raw by remember { mutableStateOf(startMinutes.toString()) }
    val minutes = SleepTimerChoices.parseCustom(raw)
    Field(label = "Custom (minutes)", value = raw, inputMode = "numeric", onInput = { raw = it })
    Button(kind = ButtonKind.Secondary, enabled = minutes != null, onClick = { minutes?.let(onSave) }) {
        Text("Save")
    }
}

/** The menu's entries, in the sleep panel's order: End of chapter, the durations, then Custom. */
private fun sleepAfterOptions(savedMinutes: Int?): List<SelectOption> {
    val minutes =
        savedMinutes
            ?.takeUnless { it in SleepTimerChoices.DURATION_MINUTES }
            ?.let { (SleepTimerChoices.DURATION_MINUTES + it).sorted() }
            ?: SleepTimerChoices.DURATION_MINUTES
    return buildList {
        add(SelectOption(END_OF_CHAPTER_KEY, "End of chapter"))
        minutes.forEach { add(SelectOption(it.toString(), SleepTimerMode.Duration(it).label)) }
        add(SelectOption(CUSTOM_KEY, "Custom"))
    }
}

/** A length as its own `<option>` value: minutes for a duration, or the end-of-chapter key. */
private fun lengthKey(length: SleepTimerMode): String =
    when (length) {
        is SleepTimerMode.Duration -> length.minutes.toString()
        SleepTimerMode.EndOfChapter -> END_OF_CHAPTER_KEY
    }

/** The length an `<option>` value names, or null for one this menu never rendered. */
private fun lengthOf(raw: String?): SleepTimerMode? =
    if (raw ==
        END_OF_CHAPTER_KEY
    ) {
        SleepTimerMode.EndOfChapter
    } else {
        raw?.toIntOrNull()?.let { SleepTimerMode.Duration(it) }
    }

/** A minute of the day as the time input's value: always 24-hour `HH:MM`, whatever the reader's locale draws. */
internal fun timeValue(minuteOfDay: Int): String =
    "${(minuteOfDay / MINUTES_PER_HOUR).toString().padStart(2, '0')}:${(minuteOfDay % MINUTES_PER_HOUR).toString().padStart(
        2,
        '0',
    )}"

/** The time input's `HH:MM` (seconds, if a browser adds them, ignored) as a minute of the day; null while half-typed. */
internal fun minuteOfDay(raw: String): Int? {
    val parts = raw.split(':')
    val hour = parts.getOrNull(0)?.toIntOrNull()?.takeIf { it in 0 until HOURS_PER_DAY } ?: return null
    val minute = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 0 until MINUTES_PER_HOUR } ?: return null
    return hour * MINUTES_PER_HOUR + minute
}

private const val BEDTIME_HINT_ID = "set-bedtime-d"

private const val END_OF_CHAPTER_KEY = "end-of-chapter"

private const val CUSTOM_KEY = "custom"

private const val MINUTES_PER_HOUR = 60

private const val HOURS_PER_DAY = 24
