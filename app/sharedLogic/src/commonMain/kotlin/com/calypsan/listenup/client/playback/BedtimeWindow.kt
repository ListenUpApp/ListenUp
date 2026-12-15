package com.calypsan.listenup.client.playback

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Daily bedtime hours, as minutes of the local day. A window whose end is at or before its start crosses midnight
 * (22:00–07:00). Start-inclusive, end-exclusive. Always read against the device's own clock and zone, never the
 * account's stats zone, so a traveller's bedtime follows the room they are sleeping in.
 */
data class BedtimeWindow(
    val startMinute: Int,
    val endMinute: Int,
) {
    init {
        require(startMinute in MINUTES_OF_DAY && endMinute in MINUTES_OF_DAY) { "Minutes of the day run 0..1439." }
        require(startMinute != endMinute) { "A bedtime cannot start and end at the same minute." }
    }

    /** Whether [time] falls inside the window. */
    fun contains(time: LocalTime): Boolean {
        val minute = time.hour * MINUTES_PER_HOUR + time.minute
        return if (endMinute < startMinute) {
            minute >= startMinute || minute < endMinute
        } else {
            minute in startMinute until endMinute
        }
    }

    /** Whether [instant], read in [zone], falls inside the window. */
    fun contains(
        instant: Instant,
        zone: TimeZone,
    ): Boolean = contains(instant.toLocalDateTime(zone).time)

    /**
     * The first start strictly after [instant]. A start that falls in a spring-forward gap shifts forward by
     * the length of the gap (01:30 on a night the clocks skip 01:00 → 02:00 fires at 02:30), which is how
     * kotlinx-datetime resolves any nonexistent local time.
     */
    fun nextStartAfter(
        instant: Instant,
        zone: TimeZone,
    ): Instant = nextOccurrence(startMinute, instant, zone)

    /** The first end strictly after [instant]: when tonight's window closes, if [instant] is inside it. */
    fun nextEndAfter(
        instant: Instant,
        zone: TimeZone,
    ): Instant = nextOccurrence(endMinute, instant, zone)

    /** Window constants and the non-throwing constructor. */
    companion object {
        /** The minutes a day has. */
        val MINUTES_OF_DAY = 0..1439
        private const val MINUTES_PER_HOUR = 60

        /** A window from stored values, or null when they don't make one (start = end, out of range). */
        fun orNull(
            startMinute: Int,
            endMinute: Int,
        ): BedtimeWindow? =
            if (startMinute in MINUTES_OF_DAY && endMinute in MINUTES_OF_DAY && startMinute != endMinute) {
                BedtimeWindow(startMinute, endMinute)
            } else {
                null
            }

        private fun nextOccurrence(
            minuteOfDay: Int,
            after: Instant,
            zone: TimeZone,
        ): Instant {
            val time = LocalTime(minuteOfDay / MINUTES_PER_HOUR, minuteOfDay % MINUTES_PER_HOUR)
            val today = after.toLocalDateTime(zone).date
            val candidate = LocalDateTime(today, time).toInstant(zone)
            if (candidate > after) return candidate
            return LocalDateTime(today.plus(1, DateTimeUnit.DAY), time).toInstant(zone)
        }
    }
}
