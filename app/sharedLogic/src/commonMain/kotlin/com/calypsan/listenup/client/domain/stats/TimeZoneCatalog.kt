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

    /** The IANA areas whose `Area/City` ids name a place; `Etc/…` and `UTC` are left out. */
    private val areas =
        setOf("Africa", "America", "Antarctica", "Asia", "Atlantic", "Australia", "Europe", "Indian", "Pacific")

    /** A leading `UTC` or `GMT` then an hour, with or without a sign: `UTC+9`, `utc 9`, `gmt-3`. */
    private val utcOffset = Regex("""^(?:utc|gmt)\s*([+\-−]?)\s*(?=\d)""", RegexOption.IGNORE_CASE)

    /**
     * All `Area/City` zones, alphabetical by city, offsets as of now. An old name for a place ([ianaBackwardLinks])
     * is left out whenever the platform also knows its current name, so each place is listed once.
     */
    fun entries(): List<TimeZoneEntry> = entries(TimeZone.availableZoneIds, Clock.System.now())

    /** [entries] for the given [ids], offsets as of [now]. */
    internal fun entries(
        ids: Set<String>,
        now: Instant,
    ): List<TimeZoneEntry> =
        ids
            .asSequence()
            .filter { '/' in it && it.substringBefore('/') in areas }
            .filterNot { ianaBackwardLinks[it] in ids }
            .mapNotNull { labelled(it, now) }
            .sortedWith(compareBy({ it.city }, { it.region }))
            .toList()

    /**
     * The entry for [id] as of now, or null when the zone isn't known. An old name for a place resolves to the
     * entry under its current name, so a zone stored or reported under the old name still shows, and matches its row.
     */
    fun entry(id: String): TimeZoneEntry? = entry(id, Clock.System.now())

    /** [entry] with its offset as of [now]. */
    internal fun entry(
        id: String,
        now: Instant,
    ): TimeZoneEntry? = ianaBackwardLinks[id]?.let { labelled(it, now) } ?: labelled(id, now)

    private fun labelled(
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

    /**
     * [entries] whose city, region or offset contains [query], ignoring case; a blank query keeps all. A typed
     * `UTC` reads as the `GMT` the labels show, so `UTC+9` and `utc 9` both find `GMT+9`.
     */
    fun search(
        entries: List<TimeZoneEntry>,
        query: String,
    ): List<TimeZoneEntry> {
        val typed = query.trim()
        if (typed.isEmpty()) return entries
        val asLabel = typed.replace(utcOffset) { match -> "GMT" + match.groupValues[1].ifEmpty { "+" } }
        // People type "-" for the minus sign the labels show.
        val withMinus = asLabel.replace('-', MINUS)
        return entries.filter { entry ->
            [entry.city, entry.region, entry.offsetLabel].any {
                it.contains(asLabel, ignoreCase = true) || it.contains(withMinus, ignoreCase = true)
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
