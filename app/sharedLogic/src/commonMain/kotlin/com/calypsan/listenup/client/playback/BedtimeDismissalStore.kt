package com.calypsan.listenup.client.playback

import com.calypsan.listenup.core.SecureStorage
import kotlin.time.Instant

/**
 * "Not tonight", per device: the instant until which bedtime stays off after the listener cancelled its timer.
 * Device-local on purpose (a phone's "not tonight" must not silence the tablet) and persisted, so killing the app
 * at 23:30 doesn't bring bedtime back on the next play.
 */
internal class BedtimeDismissalStore(
    private val storage: SecureStorage,
) {
    /** The instant bedtime stays off until, or null when nothing (readable) is stored. */
    suspend fun dismissedUntil(): Instant? = storage.read(KEY)?.toLongOrNull()?.let(Instant::fromEpochMilliseconds)

    /** Keeps bedtime off until [until]. */
    suspend fun dismissUntil(until: Instant) {
        storage.save(KEY, until.toEpochMilliseconds().toString())
    }

    private companion object {
        const val KEY = "bedtime_dismissed_until"
    }
}
