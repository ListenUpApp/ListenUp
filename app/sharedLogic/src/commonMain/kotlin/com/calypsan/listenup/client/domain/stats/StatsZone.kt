package com.calypsan.listenup.client.domain.stats

import com.calypsan.listenup.client.domain.repository.UserPreferences
import com.calypsan.listenup.domain.stats.StatsTimeZone
import com.calypsan.listenup.domain.stats.zoneOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext

/**
 * The time zone listening days are counted in on this client: the listener's manual stats zone when
 * set and known, otherwise the device's ([system]). The only client place this choice is made — Home's
 * buckets, labels and streak all read it, matching the server's `homeTimeZone`.
 *
 * Each emission is a resolver rather than a zone, so a consumer calls it at every recompute: on
 * Automatic that re-reads the device's zone each time, and a listener who travels sees the new zone's
 * days on the next recompute without any preference changing. A Manual choice resolves to its pinned
 * zone. A new resolver is emitted only when the choice itself changes.
 */
internal fun statsZone(
    preferences: Flow<UserPreferences>,
    system: () -> TimeZone = { TimeZoneContext.System.currentTimeZone() },
): Flow<() -> TimeZone> =
    preferences
        .map { it.statsTimeZone }
        .distinctUntilChanged()
        .map { choice -> (choice as? StatsTimeZone.Manual)?.let { zoneOrNull(it.zoneId) }?.let(::pinnedTo) ?: system }

private fun pinnedTo(zone: TimeZone): () -> TimeZone = { zone }
