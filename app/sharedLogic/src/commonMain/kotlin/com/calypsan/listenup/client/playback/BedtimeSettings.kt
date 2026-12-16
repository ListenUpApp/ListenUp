package com.calypsan.listenup.client.playback

/**
 * The listener's bedtime: while [enabled], starting playback inside [window] starts a sleep timer of [length].
 * Synced across devices; each device applies [window] in its own local time.
 */
data class BedtimeSettings(
    val enabled: Boolean,
    val window: BedtimeWindow,
    val length: SleepTimerMode,
) {
    /** The stock bedtime values. */
    companion object {
        /** Off, 22:00-07:00, 30 minutes: what a listener who never touched bedtime has. */
        val DEFAULT =
            BedtimeSettings(
                enabled = false,
                window = BedtimeWindow(startMinute = 22 * 60, endMinute = 7 * 60),
                length = SleepTimerMode.Duration(30),
            )
    }
}
