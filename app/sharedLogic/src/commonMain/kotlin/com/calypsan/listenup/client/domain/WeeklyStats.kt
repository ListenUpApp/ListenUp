package com.calypsan.listenup.client.domain

import kotlin.time.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime

/**
 * Aggregated personal listening stats for the last 7 days.
 *
 * Backed by the `listening_events` table (for day buckets and genre breakdown)
 * and `user_stats` (for server-maintained streak counters). The ViewModel reads
 * this type from [com.calypsan.listenup.client.domain.repository.StatsRepository]
 * and maps it into UI state — no further aggregation needed at presentation layer.
 */
data class WeeklyStats(
    /** 7 buckets ordered by recency: index 0 = today, index 6 = six days ago. */
    val dailyBuckets: List<DayBucket>,
    /** Current consecutive-day streak, as maintained by the server in `user_stats`. */
    val currentStreakDays: Int,
    /** All-time longest streak, as maintained by the server in `user_stats`. */
    val longestStreakDays: Int,
    /** Up to 3 genres ranked by total listening seconds this week, descending. */
    val topGenres: List<GenreShare>,
    /** Sum of all listening seconds recorded within the 7-day window. */
    val totalSecondsThisWeek: Long,
) {
    /**
     * True when the user has never listened to anything — distinct empty state
     * shown before any history exists. Distinguished from a user who listened
     * in the past but not this week.
     */
    val isEverEmpty: Boolean get() = totalSecondsThisWeek == 0L && longestStreakDays == 0

    companion object {
        /**
         * Safe zero value emitted while no user is signed in or before events load, its buckets
         * stamped from [today]: the stats zone's today when the repository has one, otherwise the
         * device's (a placeholder shown only before the first real emission).
         */
        fun empty(
            today: LocalDate =
                Clock.System
                    .now()
                    .toLocalDateTime(TimeZoneContext.System.currentTimeZone())
                    .date,
        ): WeeklyStats =
            WeeklyStats(
                dailyBuckets = zeroWeek(today),
                currentStreakDays = 0,
                longestStreakDays = 0,
                topGenres = [],
                totalSecondsThisWeek = 0L,
            )
    }
}

private const val DAYS_IN_WEEK = 7

/** Seven empty buckets, today first, each stamped with its weekday counted back from [today]. */
internal fun zeroWeek(today: LocalDate): List<DayBucket> =
    List(DAYS_IN_WEEK) { offset ->
        DayBucket(
            dayOffsetFromToday = offset,
            totalSeconds = 0L,
            isoDayOfWeek = today.minus(offset, DateTimeUnit.DAY).dayOfWeek.isoDayNumber,
        )
    }

/**
 * Listening total for a single calendar day.
 *
 * [dayOffsetFromToday] is 0 for today, 1 for yesterday, up to 6 for six days ago.
 * This ordering matches a "today first" bar chart layout.
 */
data class DayBucket(
    val dayOffsetFromToday: Int,
    val totalSeconds: Long,
    /** ISO day of week of this bucket's date in the stats zone: 1 = Monday … 7 = Sunday. */
    val isoDayOfWeek: Int,
) {
    init {
        require(isoDayOfWeek in 1..DAYS_IN_WEEK) { "isoDayOfWeek must be 1 (Monday) to 7 (Sunday), was $isoDayOfWeek" }
    }
}

/** Genre total within the 7-day window, used for the genre breakdown chart. */
data class GenreShare(
    val genreName: String,
    val totalSeconds: Long,
)
