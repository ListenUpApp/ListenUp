package com.calypsan.listenup.client.profile

import android.app.Application
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.ViewModelStore
import coil3.SingletonImageLoader
import com.calypsan.listenup.client.data.profile.AndroidProfileScreens
import com.calypsan.listenup.client.playback.PlaybackService
import com.calypsan.listenup.client.widget.openWidgetFeed
import com.calypsan.listenup.core.IODispatcher
import kotlinx.coroutines.withContext

/**
 * Takes one person's things off the phone before the next: screens, the player, the widget's book, notifications,
 * launcher shortcuts and the covers held in memory. [followLibrary] starts what runs while a library is open.
 */
internal class ListenUpProfileScreens(
    private val app: Application,
    private val followLibrary: () -> Unit,
) : AndroidProfileScreens {
    private val screens = OpenScreens().also(app::registerActivityLifecycleCallbacks)

    override suspend fun leaveLibrary() {
        openWidgetFeed.value = null
        // The place in the book is saved here, while its profile is still open to save it in.
        PlaybackService.leaveProfile(app)
        screens.leaveLibrary()
        NotificationManagerCompat.from(app).cancelAll()
        SingletonImageLoader.get(app).memoryCache?.clear()
        withContext(IODispatcher) { ShortcutManagerCompat.removeAllDynamicShortcuts(app) }
    }

    override fun leaveSignIn() = signInViewModels.clear()

    /** [ProfilesActivity] opens the library's own screen, if it is showing. */
    override fun enterLibrary() {
        followLibrary()
        PlaybackService.enterProfile()
    }

    companion object {
        /**
         * The view models of the sign-in screens. Not an activity's: they belong to the graph someone new signs in to,
         * and must be gone before it closes, whether or not anything is on screen to say so.
         */
        val signInViewModels = ViewModelStore()
    }
}
