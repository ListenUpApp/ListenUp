package com.calypsan.listenup.client.features.tv

import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe

/** A television is never touched. */
internal object RemoteKeys : InputModeManager {
    override val inputMode = InputMode.Keyboard

    override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
}

internal val Remote =
    mapOf(
        "OK" to Key.DirectionCenter,
        "Left" to Key.DirectionLeft,
        "Right" to Key.DirectionRight,
        "Up" to Key.DirectionUp,
        "Down" to Key.DirectionDown,
        "Play" to Key.MediaPlayPause,
    )

/** Presses the [keys] of a remote one after another. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeTestRule.press(vararg keys: String) {
    for (key in keys) {
        onNode(isRoot()).performKeyInput { pressKey(Remote.getValue(key)) }
        waitForIdle()
    }
}

/** What matches [matcher] has the focus, and all of it is on the screen. */
internal fun ComposeTestRule.assertFocusInView(matcher: SemanticsMatcher) {
    val focused = onNode(isFocused() and matcher).assertExists().fetchSemanticsNode()
    val root = onNode(isRoot()).fetchSemanticsNode()
    withClue("${focused.positionInRoot} of ${focused.size} on ${root.size}") {
        val right = focused.positionInRoot.x + focused.size.width
        val bottom = focused.positionInRoot.y + focused.size.height
        (focused.positionInRoot.x >= 0f && right <= root.size.width) shouldBe true
        (focused.positionInRoot.y >= 0f && bottom <= root.size.height) shouldBe true
    }
}
