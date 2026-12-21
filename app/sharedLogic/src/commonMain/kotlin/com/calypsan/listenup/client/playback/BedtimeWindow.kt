package com.calypsan.listenup.client.playback

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.hours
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

    /**
     * The first end strictly after [instant]: when tonight's window closes, if [instant] is inside it. An end that
     * falls in a fall-back night's repeated hour is its second, later occurrence: after the clocks go back, local
     * time is inside the window again until the end comes round once more.
     */
    fun nextEndAfter(
        instant: Instant,
        zone: TimeZone,
    ): Instant = nextOccurrence(minuteOfDay = endMinute, after = instant, zone = zone, laterInOverlap = true)

    /**
     * The start of the window [instant] is inside, read in [zone], or null when it is outside. Bedtime beginning is a
     * new start, not merely being inside again: on a fall-back night the clocks can carry the listener back into the
     * window they already left, and that is still the same night's window.
     */
    fun startOfCurrent(
        instant: Instant,
        zone: TimeZone,
    ): Instant? {
        if (!contains(instant, zone)) return null
        val time = LocalTime(startMinute / MINUTES_PER_HOUR, startMinute % MINUTES_PER_HOUR)
        val today = instant.toLocalDateTime(zone).date
        val startToday = LocalDateTime(today, time).toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE)
        if (startToday <= instant) return startToday
        return LocalDateTime(today.minus(1, DateTimeUnit.DAY), time)
            .toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE)
    }

    /** Window constants and the non-throwing constructor. */
    companion object {
        /** The minutes a day has. */
        val MINUTES_OF_DAY = 0..1439
        private const val MINUTES_PER_HOUR = 60

        // Further ahead than any overlap is long, and nearer than any zone changes its offset twice.
        private val OVERLAP_PROBE = 12.hours

        /** A window from stored values, or null when they don't make one (start = end, out of range). */
        fun orNull(
            startMinute: Int,
            endMinute: Int,
        ): BedtimeWindow? =
            ifOrNull(startMinute in MINUTES_OF_DAY && endMinute in MINUTES_OF_DAY && startMinute != endMinute) {
                BedtimeWindow(startMinute, endMinute)
            }

        private fun nextOccurrence(
            minuteOfDay: Int,
            after: Instant,
            zone: TimeZone,
            laterInOverlap: Boolean = false,
        ): Instant {
            val time = LocalTime(minuteOfDay / MINUTES_PER_HOUR, minuteOfDay % MINUTES_PER_HOUR)
            val today = after.toLocalDateTime(zone).date
            val candidate = LocalDateTime(today, time).resolve(zone, laterInOverlap)
            if (candidate > after) return candidate
            return LocalDateTime(today.plus(1, DateTimeUnit.DAY), time).resolve(zone, laterInOverlap)
        }

        /**
         * This wall time in [zone]. kotlinx-datetime resolves a time that happens twice (a fall-back overlap) to its
         * first occurrence; with [later], it is the second: the same wall time under the offset in force after the
         * change, kept only when it really reads back as this wall time.
         */
        private fun LocalDateTime.resolve(
            zone: TimeZone,
            later: Boolean,
        ): Instant {
            val first = toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE)
            if (!later) return first
            val second = toInstant(zone.offsetAt(first + OVERLAP_PROBE))
            return if (second > first && second.toLocalDateTime(zone) == this) second else first
        }
    }
}
