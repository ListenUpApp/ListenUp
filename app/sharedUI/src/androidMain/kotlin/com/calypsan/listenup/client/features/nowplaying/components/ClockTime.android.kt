package com.calypsan.listenup.client.features.nowplaying.components

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.util.Date
import java.util.TimeZone

/** Android's own time format: it follows Settings › Use 24-hour format and the device locale. */
@Composable
actual fun rememberClockTimeFormatter(timeZone: String?): (epochMs: Long) -> String {
    val context = LocalContext.current
    val format =
        remember(context, timeZone) {
            val format = DateFormat.getTimeFormat(context)
            if (timeZone != null) format.timeZone = TimeZone.getTimeZone(timeZone)
            format
        }
    return remember(format) { { epochMs -> format.format(Date(epochMs)) } }
}

/**
 * Android's own time format for a bare time of day. The minutes are formatted as an instant on the epoch's first day
 * read in UTC, so no zone offset or daylight-saving shift can move the time the listener chose.
 */
@Composable
actual fun rememberTimeOfDayFormatter(): (minuteOfDay: Int) -> String {
    val context = LocalContext.current
    val format =
        remember(context) { DateFormat.getTimeFormat(context).apply { timeZone = TimeZone.getTimeZone("UTC") } }
    return remember(format) { { minuteOfDay -> format.format(Date(minuteOfDay * MILLIS_PER_MINUTE)) } }
}

/** Settings › Use 24-hour format, as Android reports it. */
@Composable
actual fun rememberIs24HourClock(): Boolean {
    val context = LocalContext.current
    return remember(context) { DateFormat.is24HourFormat(context) }
}

private const val MILLIS_PER_MINUTE = 60_000L
