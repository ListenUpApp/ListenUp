package com.calypsan.listenup.client.profile

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/** The activities that show someone's library, from creation until they are destroyed. */
internal class OpenScreens : Application.ActivityLifecycleCallbacks {
    val all: StateFlow<Set<Activity>>
        field = MutableStateFlow(emptySet())

    /** The one opened or brought forward last. */
    private var front: Activity? = null

    /**
     * Shows [ProfilesActivity] in place of the library, and returns once the library's last screen is destroyed: until
     * then one can still reach its view models.
     */
    suspend fun leaveLibrary() {
        val shown = front
        shown?.startActivity(ProfilesActivity.intent(shown))
        // The profile screens take over the front one's task. Any other task would keep a picture of the library.
        all.value.forEach { if (it.taskId == shown?.taskId) it.finish() else it.finishAndRemoveTask() }
        val _ = all.first { it.isEmpty() }
    }

    override fun onActivityCreated(
        activity: Activity,
        savedInstanceState: Bundle?,
    ) {
        if (activity !is ProfilesActivity) all.update { it + activity }
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (front === activity) front = null
        all.update { it - activity }
    }

    override fun onActivityStarted(activity: Activity) = Unit

    override fun onActivityResumed(activity: Activity) {
        if (activity !is ProfilesActivity) front = activity
    }

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(
        activity: Activity,
        outState: Bundle,
    ) = Unit
}
