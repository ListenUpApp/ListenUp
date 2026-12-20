package com.calypsan.listenup.client.design.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The space under the mini player closes on the expressive spring, which swings past its target. Space below zero
 * crashed the app each time a snackbar left a detail page, so it must never go there.
 */
@RunWith(RobolectricTestRunner::class)
class AnimatedClearanceTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var isOpen by mutableStateOf(true)
    private val seen = mutableListOf<Dp>()

    @Test
    fun `the space under the bar closes without going below zero`() {
        closing {
            val space = animatedClearance(if (isOpen) OPEN else 0.dp, label = "test")
            seen += space
            Box(Modifier.padding(bottom = space))
        }
    }

    @Test
    fun `the space pages leave for the bar closes without going below zero`() {
        closing {
            ProvideNowPlayingInsets(barVisible = isOpen, latchedFootprint = OPEN) {
                val space = LocalNowPlayingInsets.current.asPaddingValues().calculateBottomPadding()
                seen += space
                Box(Modifier.padding(bottom = space))
            }
        }
    }

    /** Shows [content] open, closes it, and checks every frame until it rests. */
    private fun closing(content: @Composable () -> Unit) {
        composeRule.setContent {
            MaterialExpressiveTheme(motionScheme = MotionScheme.expressive()) { content() }
        }
        composeRule.waitForIdle()
        seen.last() shouldBe OPEN
        isOpen = false
        composeRule.waitForIdle()

        seen.last() shouldBe 0.dp
        seen.count { it > 0.dp && it < OPEN } shouldBeGreaterThan 1
        seen.min() shouldBeGreaterThanOrEqualTo 0.dp
    }

    private companion object {
        val OPEN = 64.dp
    }
}
