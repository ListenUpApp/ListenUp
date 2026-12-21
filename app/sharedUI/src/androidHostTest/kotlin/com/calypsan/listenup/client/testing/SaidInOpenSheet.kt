package com.calypsan.listenup.client.testing

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.features.shell.components.AppMessages
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.matchers.shouldBe

/** Longer than the app keeps a snackbar up. */
private const val PAST_ANY_SNACKBAR_MS = 11_000L

/** [screen] beside the app's own messages, which show what is reported on [errors]. */
internal fun ComposeContentTestRule.setContentWithAppMessages(
    errors: ErrorBus,
    screen: @Composable () -> Unit,
) {
    val snackbars = SnackbarHostState()
    setContent {
        ListenUpTheme(dynamicColor = false) {
            CompositionLocalProvider(LocalSnackbarHostState provides snackbars) {
                Box {
                    screen()
                    AppMessages(snackbars, onReconnect = {}, errorBus = errors)
                }
            }
        }
    }
    waitForIdle()
}

internal fun ComposeContentTestRule.timesOnScreen(text: String): Int =
    onAllNodes(hasText(text)).fetchSemanticsNodes().size

internal fun ComposeContentTestRule.awaitText(text: String) = waitUntil(5_000) { timesOnScreen(text) > 0 }

/**
 * [message] is said in the open sheet or dialog, where it stays, and [close] is the end of it: the app doesn't say it
 * again. A snackbar under the sheet doesn't pass, as it would be gone by the second look.
 */
internal fun ComposeContentTestRule.assertSaidOnlyInOpenSheet(
    message: String,
    close: () -> Unit,
) {
    awaitText(message)
    mainClock.advanceTimeBy(PAST_ANY_SNACKBAR_MS)
    waitForIdle()
    timesOnScreen(message) shouldBe 1

    close()
    repeat(80) {
        mainClock.advanceTimeBy(250)
        waitForIdle()
        timesOnScreen(message) shouldBe 0
    }
}
