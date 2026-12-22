package com.calypsan.listenup.client.navigation

import android.os.Bundle
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.serialization.NavBackStackSerializer
import androidx.navigation3.runtime.serialization.NavKeySerializer
import androidx.savedstate.serialization.decodeFromSavedState
import androidx.savedstate.serialization.encodeToSavedState
import io.kotest.matchers.shouldBe
import kotlinx.serialization.Serializable
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.reflect.KClass

/** What a route without arguments was, under another name for as long as it is being saved. */
@Serializable
internal data object PreviousRoute : NavKey

/**
 * A back stack Android saved before an update is restored after it. The pages under Settings were objects then, with
 * nothing saved but their name.
 */
@RunWith(RobolectricTestRunner::class)
class PreviousBackStackTest {
    private val serializer = NavBackStackSerializer(elementSerializer = NavKeySerializer<NavKey>())

    /** The stack restored from one the previous version saved with [route] on it. */
    private fun restored(route: KClass<out NavKey>): List<NavKey> {
        val saved = encodeToSavedState(serializer, NavBackStack(Settings, PreviousRoute))
        saved.rename(from = PreviousRoute::class.java.name, to = route.java.name) shouldBe 1
        return decodeFromSavedState(serializer, saved).toList()
    }

    /** Replaces the text [from] everywhere in this, and says how often it was there. */
    @Suppress("DEPRECATION") // The typed getters need the type, which is what is being looked for.
    private fun Bundle.rename(
        from: String,
        to: String,
    ): Int =
        keySet().toList().sumOf { key ->
            when (val value = get(key)) {
                from -> 1.also { putString(key, to) }
                is Bundle -> value.rename(from, to)
                is List<*> -> value.filterIsInstance<Bundle>().sumOf { it.rename(from, to) }
                else -> 0
            }
        }

    @Test
    fun `pages under Settings restore without a setting to land on`() {
        restored(Devices::class) shouldBe [Settings, Devices(landing = null)]
        restored(NotificationSettings::class) shouldBe [Settings, NotificationSettings(landing = null)]
        restored(HardcoverSettings::class) shouldBe [Settings, HardcoverSettings(landing = null)]
        restored(TimeZoneSettings::class) shouldBe [Settings, TimeZoneSettings(landing = null)]
    }

    @Test
    fun `Admin, which had only its focus, restores without a setting to land on`() {
        restored(Admin::class) shouldBe [Settings, Admin(landing = null)]
    }
}
