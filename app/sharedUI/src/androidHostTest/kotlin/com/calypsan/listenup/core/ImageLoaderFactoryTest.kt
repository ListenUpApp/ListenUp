package com.calypsan.listenup.core

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.ints.shouldNotBeExactly
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImageLoaderFactoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `the large heap for long books leaves the cover cache at a quarter of the normal heap`() {
        context.applicationInfo.flags and ApplicationInfo.FLAG_LARGE_HEAP shouldNotBeExactly 0

        mapOf(96 to 24L, 192 to 48L, 256 to 64L).forEach { [heapMb, cacheMb] ->
            shadowOf(context.getSystemService(ActivityManager::class.java)).setMemoryClass(heapMb)

            ImageLoaderFactory.create(context).memoryCache?.maxSize shouldBe cacheMb * 1024 * 1024
        }
    }
}
