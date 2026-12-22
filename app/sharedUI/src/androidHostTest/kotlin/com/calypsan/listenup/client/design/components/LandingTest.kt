package com.calypsan.listenup.client.design.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.calypsan.listenup.client.design.motion.LocalReduceMotion
import io.kotest.matchers.floats.shouldBeBetween
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Being taken to a row: the page scrolls to it, it lights up once, and the focus goes with it. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp")
class LandingTest {
    @get:Rule
    val composeRule = createComposeRule()

    private data class To(
        override val anchor: Any,
        override val visit: String = "first",
    ) : Landing

    private lateinit var landing: LandingState
    private lateinit var scroll: ScrollState

    @Composable
    private fun Page(
        to: Landing?,
        isLoaded: Boolean = true,
        reduceMotion: Boolean = false,
        rows: Int = 30,
    ) {
        MaterialTheme {
            CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                LandingHost(landing = to, isLoaded = isLoaded) {
                    landing = checkNotNull(LocalLanding.current)
                    scroll = rememberScrollState()
                    Column(Modifier.fillMaxSize().landingViewport(scroll).verticalScroll(scroll)) {
                        repeat(rows) { SettingRow(title = "Row $it", anchor = it) }
                    }
                }
            }
        }
    }

    private fun topOf(text: String): Float =
        composeRule
            .onNodeWithText(text)
            .fetchSemanticsNode()
            .boundsInRoot.top /
            composeRule
                .onRoot()
                .fetchSemanticsNode()
                .size.height

    private fun advance(millis: Long) = composeRule.mainClock.advanceTimeBy(millis)

    @Test
    fun `the row comes to rest in the upper third, focused`() {
        composeRule.setContent { Page(to = To(15)) }

        topOf("Row 15").shouldBeBetween(0.2f, 0.34f, 0f)
        composeRule.onNodeWithText("Row 15").assertIsFocused()
        composeRule.onAllNodes(isFocused()).assertCountEquals(1)
    }

    @Test
    fun `a row near the end is brought as high as the page goes`() {
        composeRule.setContent { Page(to = To(29)) }

        scroll.value shouldBe scroll.maxValue
        composeRule.onNodeWithText("Row 29").assertIsFocused()
    }

    @Test
    fun `it lights up for about a second and a half, and only it`() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { Page(to = To(15)) }

        advance(400)
        landing.glowOn(15) shouldBe 1f
        landing.glowOn(14) shouldBe 0f
        advance(1_400)
        landing.glowOn(15) shouldBe 0f
    }

    @Test
    fun `without motion it is lit and then not, with nothing in between`() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { Page(to = To(15), reduceMotion = true) }

        val seen = mutableSetOf<Float>()
        repeat(120) {
            composeRule.mainClock.advanceTimeByFrame()
            seen += landing.glowOn(15)
        }
        seen shouldBe setOf(0f, 1f)
        landing.glowOn(15) shouldBe 0f
    }

    @Test
    fun `a page rebuilt after landing stays where it was and doesn't light up again`() {
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { Page(to = To(15)) }
        composeRule.waitForIdle()
        composeRule.runOnIdle { scroll.dispatchRawDelta(-400f) }
        val place = composeRule.runOnIdle { scroll.value }

        restoration.emulateSavedInstanceStateRestore()

        composeRule.runOnIdle { scroll.value } shouldBe place
        landing.target shouldBe null
    }

    @Test
    fun `asking for the same row again lands again`() {
        var to by mutableStateOf(To(15))
        composeRule.setContent { Page(to = to) }
        composeRule.runOnIdle { scroll.dispatchRawDelta(-900f) }
        composeRule.waitForIdle()

        to = To(15, visit = "second")

        composeRule.waitForIdle()
        topOf("Row 15").shouldBeBetween(0.2f, 0.34f, 0f)
    }

    @Test
    fun `it waits for the page to load`() {
        var isLoaded by mutableStateOf(false)
        composeRule.setContent { Page(to = To(15), isLoaded = isLoaded, rows = if (isLoaded) 30 else 0) }
        composeRule.waitForIdle()

        isLoaded = true

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Row 15").assertIsFocused()
    }

    @Test
    fun `a row that isn't there leaves the page alone, also when it turns up later`() {
        var rows by mutableStateOf(10)
        composeRule.setContent { Page(to = To(25), rows = rows) }
        composeRule.waitForIdle()

        rows = 30

        composeRule.waitForIdle()
        scroll.value shouldBe 0
        composeRule.onNodeWithText("Row 25").assertIsNotFocused()
        landing.glowOn(25) shouldBe 0f
    }

    @Test
    fun `a row a lazy list hasn't composed yet is found by its item`() {
        composeRule.setContent {
            MaterialTheme {
                LandingHost(landing = To(40), isLoaded = true) {
                    val list = rememberLazyListState()
                    LazyColumn(Modifier.fillMaxSize().landingViewport(list) { it as Int }, state = list) {
                        items(60) { SettingRow(title = "Row $it", anchor = it) }
                    }
                }
            }
        }

        topOf("Row 40").shouldBeBetween(0.2f, 0.34f, 0f)
        composeRule.onNodeWithText("Row 40").assertIsFocused()
    }
}
