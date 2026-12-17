package com.calypsan.listenup.client.domain.stats

import com.calypsan.listenup.domain.stats.zoneOrNull
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * One row of the time zone picker.
 *
 * @property id The IANA id, e.g. `America/New_York`.
 * @property city The last id segment with underscores as spaces, e.g. `New York`.
 * @property region The first id segment, e.g. `America`.
 * @property offsetLabel The current UTC offset, e.g. `GMT+9`, `GMT+5:30`, `GMT−3:30` (U+2212 minus).
 */
data class TimeZoneEntry(
    val id: String,
    val city: String,
    val region: String,
    val offsetLabel: String,
)

/** Every zone the platform knows, labelled and sorted for the picker, plus search. Shared so all clients agree. */
object TimeZoneCatalog {
    private const val MINUS = '−'
    private const val SECONDS_PER_MINUTE = 60
    private const val MINUTES_PER_HOUR = 60

    /** The IANA areas whose `Area/City` ids name a place; `Etc/…`, `UTC` and legacy aliases are left out. */
    private val areas =
        setOf("Africa", "America", "Antarctica", "Asia", "Atlantic", "Australia", "Europe", "Indian", "Pacific")

    /** All `Area/City` zones, alphabetical by city, offsets as of now. */
    fun entries(): List<TimeZoneEntry> = entries(TimeZone.availableZoneIds, Clock.System.now())

    /** [entries] for the given [ids], offsets as of [now]. */
    internal fun entries(
        ids: Set<String>,
        now: Instant,
    ): List<TimeZoneEntry> =
        ids
            .filter { '/' in it && it.substringBefore('/') in areas }
            .mapNotNull { entry(it, now) }
            .sortedWith(compareBy({ it.city }, { it.region }))

    /** The entry for [id] as of now, or null when the zone isn't known. */
    fun entry(id: String): TimeZoneEntry? = entry(id, Clock.System.now())

    /** [entry] with its offset as of [now]. */
    internal fun entry(
        id: String,
        now: Instant,
    ): TimeZoneEntry? {
        val zone = zoneOrNull(id) ?: return null
        return TimeZoneEntry(
            id = id,
            city = id.substringAfterLast('/').replace('_', ' '),
            region = id.substringBefore('/'),
            offsetLabel = offsetLabel(zone.offsetAt(now).totalSeconds),
        )
    }

    /** [entries] whose city, region or offset contains [query], ignoring case; a blank query keeps all. */
    fun search(
        entries: List<TimeZoneEntry>,
        query: String,
    ): List<TimeZoneEntry> {
        val typed = query.trim()
        if (typed.isEmpty()) return entries
        // People type "-" for the minus sign the labels show.
        val withMinus = typed.replace('-', MINUS)
        return entries.filter { entry ->
            [entry.city, entry.region, entry.offsetLabel].any {
                it.contains(typed, ignoreCase = true) || it.contains(withMinus, ignoreCase = true)
            }
        }
    }

    private fun offsetLabel(totalSeconds: Int): String {
        val sign = if (totalSeconds < 0) MINUS else '+'
        val totalMinutes = abs(totalSeconds) / SECONDS_PER_MINUTE
        val hours = totalMinutes / MINUTES_PER_HOUR
        val minutes = totalMinutes % MINUTES_PER_HOUR
        return if (minutes == 0) "GMT$sign$hours" else "GMT$sign$hours:${minutes.toString().padStart(2, '0')}"
    }
}
