package com.calypsan.listenup.client.playback

import android.os.Bundle
import androidx.media3.common.MediaItem

private const val AUDIO_ID = "com.calypsan.listenup.AUDIO_ID"

/**
 * Marks these as the audio prepared as [audioId], for the session to read on the other side ([queuedAudioId]). The
 * request metadata is what a controller's item keeps on the way there: its tag and its URI are dropped.
 */
internal fun MediaItem.Builder.setQueuedAudioId(audioId: Long?): MediaItem.Builder =
    if (audioId == null) {
        this
    } else {
        val extras = Bundle().apply { putLong(AUDIO_ID, audioId) }
        setRequestMetadata(
            MediaItem.RequestMetadata
                .Builder()
                .setExtras(extras)
                .build(),
        )
    }

/** The audio the app queued these items as, or null for items that aren't the app's own. */
internal val List<MediaItem>.queuedAudioId: Long?
    get() =
        firstOrNull()
            ?.requestMetadata
            ?.extras
            ?.takeIf { it.containsKey(AUDIO_ID) }
            ?.getLong(AUDIO_ID)
