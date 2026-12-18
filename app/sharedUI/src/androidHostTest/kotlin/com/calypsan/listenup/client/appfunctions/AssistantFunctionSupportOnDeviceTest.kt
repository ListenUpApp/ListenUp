package com.calypsan.listenup.client.appfunctions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What Settings asks before offering the switch, on a real (emulated) release below Android 16. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssistantFunctionSupportOnDeviceTest {
    @Test
    fun `Android 15 can't host assistant functions, so Settings offers no switch`() {
        supportsAssistantFunctions(ApplicationProvider.getApplicationContext<Context>()) shouldBe false
    }
}
