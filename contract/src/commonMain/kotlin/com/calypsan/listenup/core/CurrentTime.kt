package com.calypsan.listenup.core

import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/**
 * Get current epoch milliseconds.
 */
fun currentEpochMilliseconds(): Long = Clock.System.now().toEpochMilliseconds()

/**
 * Get current hour of day (0-23) in the user's local timezone.
 * Used for time-aware greetings.
 */
fun currentHourOfDay(): Int {
    val now = Clock.System.now()
    val tz = TimeZoneContext.System.currentTimeZone()
    return now.toLocalDateTime(tz).hour
}
