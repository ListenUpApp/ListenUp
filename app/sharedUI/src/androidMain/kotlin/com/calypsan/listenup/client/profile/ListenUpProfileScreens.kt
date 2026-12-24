package com.calypsan.listenup.client.profile

import android.app.Application
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.pm.ShortcutManagerCompat
import coil3.SingletonImageLoader
import com.calypsan.listenup.client.MainActivity
import com.calypsan.listenup.client.data.profile.AndroidProfileScreens
import com.calypsan.listenup.client.playback.PlaybackService
import com.calypsan.listenup.client.widget.openWidgetFeed
import com.calypsan.listenup.core.IODispatcher
import kotlinx.coroutines.withContext

/**
 * Takes one person's things off the phone and brings the app back for the next: screens, the player, the widget's book,
 * notifications, launcher shortcuts and the covers held in memory.
 */
internal class ListenUpProfileScreens(
    private val app: Application,
) : AndroidProfileScreens {
    private val screens = OpenScreens().also(app::registerActivityLifecycleCallbacks)

    override suspend fun leave() {
        screens.wasOpened = screens.all.value.isNotEmpty()
        openWidgetFeed.value = null
        // The place in the book is saved here, while its profile is still open to save it in.
        PlaybackService.leaveProfile(app)
        screens.closeAll()
        NotificationManagerCompat.from(app).cancelAll()
        SingletonImageLoader.get(app).memoryCache?.clear()
        withContext(IODispatcher) { ShortcutManagerCompat.removeAllDynamicShortcuts(app) }
    }

    /** Someone who opened ListenUp during the change found it closed ([MainActivity] steps aside), so they count too. */
    override suspend fun enter() {
        PlaybackService.enterProfile()
        if (screens.wasOpened) {
            app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
