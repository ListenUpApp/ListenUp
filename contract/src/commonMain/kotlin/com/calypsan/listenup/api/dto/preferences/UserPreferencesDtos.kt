package com.calypsan.listenup.api.dto.preferences

import com.calypsan.listenup.domain.stats.StatsTimeZone
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private const val MINUTES_PER_HOUR = 60
private const val DEFAULT_BEDTIME_START_HOUR = 22
private const val DEFAULT_BEDTIME_END_HOUR = 7

/**
 * The caller's playback preferences, as returned by [com.calypsan.listenup.api.UserPreferencesService].
 * Named `…Dto` to avoid colliding with the client-side domain `UserPreferences`; the client repository
 * maps this to that domain type.
 */
@Serializable
@SerialName("UserPreferencesDto")
data class UserPreferencesDto(
    val defaultPlaybackSpeed: Float,
    val defaultSkipForwardSec: Int,
    val defaultSkipBackwardSec: Int,
    val defaultSleepTimerMin: Int? = null,
    val shakeToResetSleepTimer: Boolean,
    @SerialName("defaultVolumeBoostDb") val defaultVolumeBoostDb: Float = 0f,
    @SerialName("bedtime") val bedtime: BedtimePreferencesDto = BedtimePreferencesDto(),
    @SerialName("statsTimeZone") val statsTimeZone: StatsTimeZone = StatsTimeZone.Automatic,
)

/**
 * Partial update for playback preferences — every field is nullable; only non-null fields are merged
 * onto the caller's stored preferences (PATCH semantics).
 */
@Serializable
@SerialName("UpdateUserPreferencesRequest")
data class UpdateUserPreferencesRequest(
    val defaultPlaybackSpeed: Float? = null,
    val defaultSkipForwardSec: Int? = null,
    val defaultSkipBackwardSec: Int? = null,
    val defaultSleepTimerMin: Int? = null,
    val shakeToResetSleepTimer: Boolean? = null,
    @SerialName("defaultVolumeBoostDb") val defaultVolumeBoostDb: Float? = null,
    /** True turns the default sleep timer Off; [defaultSleepTimerMin] null means "unchanged", so Off needs its own flag. */
    @SerialName("clearDefaultSleepTimer") val clearDefaultSleepTimer: Boolean? = null,
    /** A whole new bedtime block, or null to leave bedtime unchanged. */
    @SerialName("bedtime") val bedtime: BedtimePreferencesDto? = null,
    /** A new stats time zone, or null to leave it unchanged. Automatic is an explicit value, never null. */
    @SerialName("statsTimeZone") val statsTimeZone: StatsTimeZone? = null,
)

/**
 * The listener's bedtime: daily hours, in the device's local time, during which starting playback starts the sleep
 * timer. Replaced as a whole on update, so a null [sleepMinutes] (end of chapter) is never confused with "unchanged".
 */
@Serializable
@SerialName("BedtimePreferencesDto")
data class BedtimePreferencesDto(
    val enabled: Boolean = false,
    /** Minute of the local day bedtime starts, 0-1439. */
    val startMinute: Int = DEFAULT_BEDTIME_START_HOUR * MINUTES_PER_HOUR,
    /** Minute of the local day bedtime ends, 0-1439; at or before [startMinute] means the next morning. */
    val endMinute: Int = DEFAULT_BEDTIME_END_HOUR * MINUTES_PER_HOUR,
    /** Length of the bedtime sleep timer in minutes; null means end of chapter. */
    val sleepMinutes: Int? = 30,
)
