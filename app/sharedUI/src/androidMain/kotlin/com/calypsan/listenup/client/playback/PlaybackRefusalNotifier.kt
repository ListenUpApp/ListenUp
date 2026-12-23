package com.calypsan.listenup.client.playback

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import com.calypsan.listenup.client.composeapp.R
import androidx.core.app.NotificationCompat
import com.calypsan.listenup.api.error.AppError
import com.calypsan.listenup.client.notifications.NotificationChannels
import com.calypsan.listenup.client.presentation.error.localizedString
import com.calypsan.listenup.core.IODispatcher
import kotlinx.coroutines.withContext
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.player_refusal_title
import org.jetbrains.compose.resources.getString
import io.github.oshai.kotlinlogging.KotlinLogging

private val logger = KotlinLogging.logger {}

/**
 * Notification id for the refusal notice.
 *
 * Distinct from [AudiobookNotificationProvider.NOTIFICATION_ID] (1) so posting this can never
 * replace or be replaced by the media notification — the two can legitimately coexist, and the
 * media one is what the listener taps to try again.
 */
internal const val REFUSAL_NOTIFICATION_ID = 2

/** What the notice says: its headline, and why the book did not start. */
internal data class RefusalWords(
    val title: String,
    val text: String,
)

private suspend fun loadRefusalWords(error: AppError) =
    RefusalWords(title = getString(Res.string.player_refusal_title), text = error.localizedString())

/**
 * Offers a way out when the platform refuses to start playback in the background.
 *
 * Android 17 refuses the audio-focus request outright when the app has no visible activity and no
 * foreground service, and refuses the foreground-service start that would have made it eligible.
 * Nothing throws, nothing sounds, and the lock-screen play button simply does nothing. We cannot
 * force playback — but we can stop the dead end from being silent, and name the one action that
 * does work: bring the app to the foreground, which makes the app eligible again.
 *
 * This is the Never Stranded principle applied to a refusal we don't control.
 */
internal class PlaybackRefusalNotifier(
    private val context: Context,
    private val loadWords: suspend (AppError) -> RefusalWords = ::loadRefusalWords,
) {
    /** Held while a notice is posted or taken back, which happen on different threads. */
    private val lock = Any()
    private var timesCleared = 0

    private val notificationManager: NotificationManager?
        get() = context.getSystemService(NotificationManager::class.java)

    /**
     * Posts the "open the app to resume" notice.
     *
     * Takes its copy from [error] so the wording lives with the typed error rather than being
     * duplicated here, in the listener's language. Silently does nothing when the listener has
     * denied notifications — a degraded path, not a crash.
     *
     * Finding the words reads a file, off the caller's thread. A book that plays meanwhile
     * ([clearRefusal]) makes the notice stale, so it is not posted.
     */
    suspend fun notifyRefused(error: AppError) {
        val clearedBefore = synchronized(lock) { timesCleared }
        val words = withContext(IODispatcher) { loadWords(error) }
        synchronized(lock) { if (timesCleared == clearedBefore) post(error, words) }
    }

    private fun post(
        error: AppError,
        words: RefusalWords,
    ) {
        val manager = notificationManager ?: return
        val launchIntent =
            context.packageManager?.getLaunchIntentForPackage(context.packageName) ?: run {
                logger.warn { "No launch intent; cannot offer a way back into the app" }
                return
            }

        val contentIntent =
            PendingIntent.getActivity(
                context,
                0,
                launchIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        // Static R reference — see AudiobookNotificationProvider.loadResourceIds.
        val icon = R.drawable.ic_notification

        val notification =
            NotificationCompat
                .Builder(context, NotificationChannels.PLAYBACK)
                .setSmallIcon(icon)
                .setContentTitle(words.title)
                .setContentText(words.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(words.text))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()

        manager.notify(REFUSAL_NOTIFICATION_ID, notification)
        logger.info { "Posted playback-refusal notice (${error.code})" }
    }

    /** Clears the notice — playback is going, so the dead end is behind us. */
    fun clearRefusal() {
        synchronized(lock) {
            timesCleared++
            notificationManager?.cancel(REFUSAL_NOTIFICATION_ID)
        }
    }
}
