package com.calypsan.listenup.client.features.tv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import com.calypsan.listenup.client.features.nowplaying.chapteredState
import com.calypsan.listenup.client.presentation.player.PartEdge
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class TvMediaKeysTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val skips = mutableListOf<String>()

    private fun show(
        book: PlayerUiState.Loaded?,
        end: TvEndReached? = null,
    ) {
        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides RemoteKeys) {
                TvMediaKeys(book, onSkip = { skips += if (it) "forward" else "back" }, endReached = { end }) {
                    Row { Button(onClick = {}) { Text("A shelf") } }
                }
            }
        }
        composeRule.onNodeWithText("A shelf").requestFocus()
    }

    private fun press(key: Key) {
        composeRule.onNode(isRoot()).performKeyInput { pressKey(key) }
    }

    @Test
    fun `the forward key skips from any page, says so, and leaves the focus alone`() {
        show(chapteredState())
        composeRule.mainClock.autoAdvance = false
        press(Key.MediaFastForward)
        composeRule.mainClock.advanceTimeBy(500)
        skips shouldContainExactly ["forward"]
        composeRule.onNodeWithText("Forward 30 seconds").assertExists()
        composeRule.onNodeWithText("A shelf").assertIsFocused()

        composeRule.mainClock.advanceTimeBy(3_000)
        composeRule.onNodeWithText("Forward 30 seconds").assertDoesNotExist()
    }

    @Test
    fun `with no book there is nothing to skip`() {
        show(book = null)
        press(Key.MediaRewind)
        skips shouldContainExactly []
    }

    private fun forwardTo(end: TvEndReached) {
        show(collection(), end)
        composeRule.mainClock.autoAdvance = false
        press(Key.MediaFastForward)
        composeRule.mainClock.advanceTimeBy(500)
        skips shouldContainExactly ["forward"]
        composeRule.onNodeWithText("Forward 30 seconds").assertDoesNotExist()
    }

    @Test
    fun `a skip that the story's end cuts short says the end, not the seconds`() {
        forwardTo(TvEndReached("The Ferryman's Bell", PartEdge.End, isOnScreen = false))
        composeRule.onNodeWithText("End of The Ferryman's Bell").assertExists()
        composeRule.onNodeWithText("A shelf").assertIsFocused()
    }

    @Test
    fun `a long name is left out`() {
        forwardTo(TvEndReached(LONG_STORY, PartEdge.Start, isOnScreen = false))
        composeRule.onNodeWithText("Start of this part").assertExists()
    }

    @Test
    fun `where the page says it, nothing else does`() {
        forwardTo(TvEndReached("The Ferryman's Bell", PartEdge.End, isOnScreen = true))
        composeRule.onNodeWithText("End of The Ferryman's Bell").assertDoesNotExist()
    }
}
