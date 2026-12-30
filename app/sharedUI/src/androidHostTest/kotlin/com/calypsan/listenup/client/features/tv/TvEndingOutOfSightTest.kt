package com.calypsan.listenup.client.features.tv

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import com.calypsan.listenup.client.features.nowplaying.OnEndingOutOfSight
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** When the page that a story ended on is left, and when it is only out of sight. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w960dp-h540dp-land-television-notouch-dpad")
class TvEndingOutOfSightTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val player = MutableStateFlow(false)

    private fun show() {
        composeRule.setContent {
            OnEndingOutOfSight(isOpen = player, onLeft = { calls += "left" }, onStopped = { calls += "stopped" })
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `it is left each time the player closes, and not while it was never open`() {
        show()
        calls.shouldBeEmpty()
        repeat(2) {
            player.value = true
            composeRule.waitForIdle()
            player.value = false
            composeRule.waitForIdle()
        }
        calls shouldContainExactly ["left", "left"]
    }

    @Test
    fun `a television that is switched off only stops it`() {
        player.value = true
        show()
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        calls shouldContainExactly ["stopped"]
    }
}
