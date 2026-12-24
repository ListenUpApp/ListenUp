package com.calypsan.listenup.client.profile

import android.app.Activity
import android.os.Looper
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
        val closing = scope.launch { screens.closeAll() }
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
    fun `ListenUp opened between two profiles steps aside, and is remembered so it can come back`() {
        screens.wasOpened = false

        val opened = Robolectric.buildActivity(MainActivity::class.java).create()

        opened.get().isFinishing shouldBe true
        screens.wasOpened shouldBe true
        val _ = opened.destroy()
        screens.all.value.shouldBeEmpty()
    }
}
