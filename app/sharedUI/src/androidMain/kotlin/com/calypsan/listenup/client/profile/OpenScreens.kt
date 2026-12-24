package com.calypsan.listenup.client.profile

import android.app.Activity
import android.app.Application
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/** The app's activities, from creation until they are destroyed. */
internal class OpenScreens : Application.ActivityLifecycleCallbacks {
    val all: StateFlow<Set<Activity>>
        field = MutableStateFlow(emptySet())

    /** Whether anyone has opened a screen since this was last set to false. */
    var wasOpened = false

    /** Closes every screen, and returns once the last is destroyed: until then one can still reach its view models. */
    suspend fun closeAll() {
        all.value.forEach { it.finishAndRemoveTask() }
        val _ = all.first { it.isEmpty() }
    }

    override fun onActivityCreated(
        activity: Activity,
        savedInstanceState: Bundle?,
    ) {
        wasOpened = true
        all.update { it + activity }
    }

    override fun onActivityDestroyed(activity: Activity) = all.update { it - activity }

    override fun onActivityStarted(activity: Activity) = Unit

    override fun onActivityResumed(activity: Activity) = Unit

    override fun onActivityPaused(activity: Activity) = Unit

    override fun onActivityStopped(activity: Activity) = Unit

    override fun onActivitySaveInstanceState(
        activity: Activity,
        outState: Bundle,
    ) = Unit
}
