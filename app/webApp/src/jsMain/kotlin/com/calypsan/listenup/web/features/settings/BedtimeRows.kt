package com.calypsan.listenup.web.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.playback.BedtimeWindow
import com.calypsan.listenup.client.playback.SleepTimerChoices
import com.calypsan.listenup.client.playback.SleepTimerMode
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Field
import com.calypsan.listenup.web.design.SelectField
import com.calypsan.listenup.web.design.SelectOption
import com.calypsan.listenup.web.design.SwitchField
import com.calypsan.listenup.web.design.TimeField
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/**
 * The Sleep timer section's bedtime rows: the Bedtime switch and, while it is on, Starts, Ends and Sleep after, worded
 * as en.json's `settings.bedtime_*`.
 *
 * An end before the start is the next morning, and the Ends field says so. An hour equal to the other would be a bedtime
 * that never runs: it is not saved, and the field it was typed in says why until either hour changes.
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

    BedtimeHours(window = bedtime.window, onWindow = onWindow)
    SettingRow(SettingId.BEDTIME_SLEEP_AFTER, "set-fields") {
        SleepAfter(length = bedtime.length, defaultSleepMinutes = defaultSleepMinutes, onLength = onLength)
    }
}

/**
 * Starts and Ends, each saved when the reader finishes typing it.
 *
 * Every save is of the pair on screen. An hour stays there from the moment it is typed, not from when its save comes
 * back as [window], so one typed straight after the other is never paired with the hour that one replaced.
 */
@Composable
private fun BedtimeHours(
    window: BedtimeWindow,
    onWindow: (startMinute: Int, endMinute: Int) -> Unit,
) {
    // Each keyed by its own hour: the save of one coming back says nothing about the other, which may still be on its way.
    var start by remember(window.startMinute) { mutableStateOf(window.startMinute) }
    var end by remember(window.endMinute) { mutableStateOf(window.endMinute) }
    // The hour last typed as equal to the other. It shows as typed, unsaved, until either hour changes.
    var refused by remember(window) { mutableStateOf<BedtimeHour?>(null) }

    // Read as each hour settles, not as the page was last drawn: the other may have settled since.
    fun shownStart() = if (refused == BedtimeHour.Starts) end else start

    fun shownEnd() = if (refused == BedtimeHour.Ends) start else end

    fun settle(
        typed: BedtimeHour,
        newStart: Int,
        newEnd: Int,
    ) {
        if (newStart == newEnd) {
            refused = typed
            return
        }
        refused = null
        start = newStart
        end = newEnd
        onWindow(newStart, newEnd)
    }

    SettingRow(SettingId.BEDTIME_STARTS) {
        TimeField(
            label = "Starts",
            minuteOfDay = shownStart(),
            onSettled = { typed -> settle(BedtimeHour.Starts, typed, shownEnd()) },
            errorText = if (refused == BedtimeHour.Starts) "Can’t be the same as the end" else null,
        )
    }
    SettingRow(SettingId.BEDTIME_ENDS) {
        TimeField(
            label = "Ends",
            minuteOfDay = shownEnd(),
            onSettled = { typed -> settle(BedtimeHour.Ends, shownStart(), typed) },
            errorText = if (refused == BedtimeHour.Ends) "Can’t be the same as the start" else null,
            hint = if (shownEnd() < shownStart()) "Next day" else null,
        )
    }
}

private enum class BedtimeHour { Starts, Ends }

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

private const val BEDTIME_HINT_ID = "set-bedtime-d"

private const val END_OF_CHAPTER_KEY = "end-of-chapter"

private const val CUSTOM_KEY = "custom"
