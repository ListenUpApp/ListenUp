package com.calypsan.listenup.client.features.nowplaying.components

import androidx.compose.runtime.Composable

/**
 * The device's own short clock time for a wall-clock instant ("11:42 PM", or "23:42" on a 24-hour phone), for the
 * sleep sheet's "Pauses at": a timer is about the clock on the nightstand, so it must read the way the phone's
 * own clock does — its 12/24-hour setting and its locale.
 *
 * @param timeZone the zone to read the instant in, as an IANA id, or null for the device's own.
 * @return A formatter from epoch milliseconds to the short local time, remembered for the composition.
 */
@Composable
expect fun rememberClockTimeFormatter(timeZone: String? = null): (epochMs: Long) -> String

/**
 * The device's own short clock time for a time of day given in minutes after midnight ("10:00 PM", or "22:00" on a
 * 24-hour phone): bedtime's hours, read the way the phone's own clock reads them.
 *
 * @return A formatter from minutes after midnight to the short local time, remembered for the composition.
 */
@Composable
expect fun rememberTimeOfDayFormatter(): (minuteOfDay: Int) -> String

/**
 * Whether the device's clock is set to 24-hour time, so a time picker opens in the form the phone's clock uses.
 *
 * @return True on a 24-hour phone.
 */
@Composable
expect fun rememberIs24HourClock(): Boolean
