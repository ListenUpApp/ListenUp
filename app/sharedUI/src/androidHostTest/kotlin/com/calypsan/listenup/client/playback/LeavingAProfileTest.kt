package com.calypsan.listenup.client.playback

import android.app.Application
import android.content.ComponentName
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.calypsan.listenup.client.testing.AppGraph
import io.kotest.matchers.shouldBe
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The player's service lets go of a profile, whose database closes next. */
@RunWith(RobolectricTestRunner::class)
class LeavingAProfileTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val graph = AppGraph()
    private val service by lazy { Robolectric.buildService(PlaybackService::class.java) }
    private val busy = Job()

    @Before
    fun startGraph() {
        // The app's own controller asks for the service too, and Robolectric has no such binding to give it.
        shadowOf(app).declareComponentUnbindable(ComponentName(app, PlaybackService::class.java))
        graph.start()
    }

    @After
    fun stopGraph() {
        busy.cancel()
        val _ = service.destroy()
        graph.stop()
    }

    @Test
    fun `it is left once what the service was doing has ended`() {
        val leaving = leaveWhileBusy()
        leaving.isCompleted shouldBe false

        busy.cancel()
        idleFor(seconds = 0)
        leaving.isCompleted shouldBe true
    }

    @Test
    fun `work that never ends holds it up for a few seconds and no longer`() {
        val leaving = leaveWhileBusy()
        idleFor(seconds = 1)
        leaving.isCompleted shouldBe false

        idleFor(seconds = 3)
        leaving.isCompleted shouldBe true
    }

    /** Leaves while the service is at something that a cancellation doesn't reach, as a call to the database is. */
    private fun leaveWhileBusy(): Job {
        val scope = service.create().get().serviceScope
        val _ = scope.launch { withContext(NonCancellable) { busy.join() } }
        idleFor(seconds = 0)
        val leaving = CoroutineScope(Dispatchers.Main).launch { PlaybackService.leaveProfile(app) }
        idleFor(seconds = 0)
        return leaving
    }

    private fun idleFor(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(seconds, TimeUnit.SECONDS)
}
