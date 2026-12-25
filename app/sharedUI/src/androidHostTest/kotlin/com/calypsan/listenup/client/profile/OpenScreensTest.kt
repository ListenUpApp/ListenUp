package com.calypsan.listenup.client.profile

import android.app.Activity
import android.content.Intent
import android.os.Looper
import androidx.core.net.toUri
import com.calypsan.listenup.client.MainActivity
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** A profile's screens must be gone, not just hidden, before its graph closes: a hidden one still reads its database. */
@RunWith(RobolectricTestRunner::class)
class OpenScreensTest {
    private val screens = OpenScreens()
    private val scope = CoroutineScope(Dispatchers.Main)

    @Before
    fun setUp() {
        stopKoin()
        RuntimeEnvironment.getApplication().registerActivityLifecycleCallbacks(screens)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `closing waits until the last screen is destroyed`() {
        val front = Robolectric.buildActivity(Activity::class.java).setup()
        val hidden =
            Robolectric
                .buildActivity(Activity::class.java)
                .setup()
                .pause()
                .stop()
        val closing = scope.launch { screens.leaveLibrary() }
        shadowOf(Looper.getMainLooper()).idle()

        front.get().isFinishing shouldBe true
        hidden.get().isFinishing shouldBe true
        val _ = front.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
        closing.isCompleted shouldBe false

        val _ = hidden.destroy()
        shadowOf(Looper.getMainLooper()).idle()
        closing.isCompleted shouldBe true
    }

    @Test
    fun `the profile screens take the library's place, and don't count as one of its screens`() {
        val library = Robolectric.buildActivity(Activity::class.java).setup()

        val _ = scope.launch { screens.leaveLibrary() }
        shadowOf(Looper.getMainLooper()).idle()

        shadowOf(library.get()).nextStartedActivity.component?.className shouldBe ProfilesActivity::class.java.name
        screens.onActivityCreated(Robolectric.buildActivity(ProfilesActivity::class.java).get(), null)
        screens.all.value shouldBe setOf(library.get())
    }

    @Test
    fun `ListenUp opened while nobody's library is open asks who is listening, and keeps the link it was opened with`() {
        val link = "https://link.listenup.audio/o?t=book&b=1".toUri()

        val opened =
            Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_VIEW, link)).create()

        opened.get().isFinishing shouldBe true
        val asked = shadowOf(opened.get()).nextStartedActivity
        asked.component?.className shouldBe ProfilesActivity::class.java.name
        asked.data shouldBe link
        val _ = opened.destroy()
        screens.all.value.shouldBeEmpty()
    }
}
