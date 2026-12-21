package com.calypsan.listenup.domain.stats

import com.calypsan.listenup.api.dto.auth.TIMEZONE_MAX
import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Which time zone a listener's days are counted in for streaks and listening stats.
 *
 * [Automatic] follows the device (the server falls back to the zone the device last reported).
 * [Manual] pins one IANA zone across every device. Clock times and bedtime never use this.
 */
@Serializable
sealed interface StatsTimeZone {
    /** The id persisted in storage: null for [Automatic], the zone id for [Manual]. */
    val storedId: String?

    /**
     * Whether this choice names a zone the platform's tz database lists. A manual zone must be a named region
     * id from [TimeZoneContext.System.availableZoneIds()]: `TimeZone.of` alone also accepts fixed offsets (`+05:30`, `GMT+5`)
     * and, on Kotlin/Native and JS, `SYSTEM` — the host's own zone, which on a server is nobody's day.
     */
    fun isValid(): Boolean

    /** Follow the device's zone. */
    @Serializable
    @SerialName("automatic")
    data object Automatic : StatsTimeZone {
        override val storedId: String? get() = null

        override fun isValid(): Boolean = true
    }

    /** Count days in [zoneId], an IANA zone id such as `Asia/Tokyo`. */
    @Serializable
    @SerialName("manual")
    data class Manual(
        val zoneId: String,
    ) : StatsTimeZone {
        override val storedId: String get() = zoneId

        override fun isValid(): Boolean =
            zoneId.length <= TIMEZONE_MAX && zoneId in TimeZoneContext.System.availableZoneIds() &&
                zoneOrNull(zoneId) != null
    }

    /** Factory for the storage encoding. */
    companion object {
        /** Decodes the stored id: null is [Automatic]. Validity is the reader's concern. */
        fun fromStoredId(id: String?): StatsTimeZone = if (id == null) Automatic else Manual(id)
    }
}

/** The zone for [id], or null when the tz database doesn't know it. */
fun zoneOrNull(id: String): TimeZone? =
    try {
        TimeZoneContext.System.get(id)
    } catch (_: IllegalTimeZoneException) {
        null
    }
