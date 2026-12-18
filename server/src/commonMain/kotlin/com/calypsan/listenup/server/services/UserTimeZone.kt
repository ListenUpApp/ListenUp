package com.calypsan.listenup.server.services

import com.calypsan.listenup.domain.stats.zoneOrNull
import com.calypsan.listenup.server.db.sqldelight.ListenUpDatabase
import com.calypsan.listenup.server.db.sqldelight.SelectHomeTimezones
import com.calypsan.listenup.server.db.sqldelight.suspendTransaction
import kotlinx.datetime.TimeZone

/**
 * Resolves the home [TimeZone] for [userId]: the listener's manual stats zone when set and valid,
 * else the device-reported `users.timezone`, else [TimeZone.UTC].
 *
 * This is the single frame for all server day-boundary math (streaks, the leaderboard, Hardcover
 * dates, the midnight freshness sweep). The device keeps reporting `users.timezone` (login + live
 * events; never imports) even while a manual zone is set, so switching back to Automatic is current.
 */
internal suspend fun ListenUpDatabase.homeTimeZone(userId: String): TimeZone {
    val row =
        suspendTransaction<SelectHomeTimezones?>(this) {
            usersQueries.selectHomeTimezones(id = userId).executeAsOneOrNull()
        } ?: return TimeZone.UTC
    return row.stats_time_zone?.let(::zoneOrNull)
        ?: zoneOrNull(row.timezone)
        ?: TimeZone.UTC
}
