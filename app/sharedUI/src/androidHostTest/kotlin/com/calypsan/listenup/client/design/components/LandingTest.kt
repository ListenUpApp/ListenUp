package com.calypsan.listenup.client.design.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isOff
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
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
        animateScroll: Boolean = false,
        above: Dp = 0.dp,
    ) {
        MaterialTheme {
            CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                LandingHost(landing = to, isLoaded = isLoaded, animateScroll = animateScroll) {
                    landing = checkNotNull(LocalLanding.current)
                    scroll = rememberScrollState()
                    Column(Modifier.fillMaxSize().landingViewport(scroll).verticalScroll(scroll)) {
                        Spacer(Modifier.height(above))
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
        advance(2_000)
        composeRule.waitForIdle()
        composeRule.runOnIdle { scroll.dispatchRawDelta(-400f) }
        val place = composeRule.runOnIdle { scroll.value }

        restoration.emulateSavedInstanceStateRestore()

        composeRule.runOnIdle { scroll.value } shouldBe place
        landing.target shouldBe null
    }

    @Test
    fun `a page rebuilt while the row is lit lands on it again, in its new shape`() {
        composeRule.mainClock.autoAdvance = false
        var above by mutableStateOf(0.dp)
        var isShown by mutableStateOf(true)
        composeRule.setContent {
            val saved = rememberSaveableStateHolder()
            if (isShown) saved.SaveableStateProvider("page") { Page(to = To(15), above = above) }
        }
        advance(500)
        landing.glowOn(15) shouldBe 1f
        val first = landing

        isShown = false
        composeRule.waitForIdle()
        advance(50)
        above = 900.dp
        isShown = true
        composeRule.waitForIdle()
        advance(500)

        (landing === first) shouldBe false
        assertLitInItsPlace()
    }

    /** Android lets the activity keep its page through a turn, so the page may only be laid out anew. */
    @Test
    fun `a page whose window changes while the row is lit lands on it again, in its new shape`() {
        composeRule.mainClock.autoAdvance = false
        var window by mutableStateOf(IntSize(400, 800))
        composeRule.setContent {
            val info =
                object : WindowInfo {
                    override val isWindowFocused = true
                    override val containerSize = window
                }
            CompositionLocalProvider(LocalWindowInfo provides info) {
                Page(to = To(15), above = if (window.width > window.height) 900.dp else 0.dp)
            }
        }
        advance(500)
        landing.glowOn(15) shouldBe 1f

        window = IntSize(800, 400)
        composeRule.waitForIdle()
        advance(500)
        assertLitInItsPlace()

        advance(2_000)
        composeRule.runOnIdle { scroll.dispatchRawDelta(-400f) }
        val place = scroll.value
        window = IntSize(400, 800)
        composeRule.waitForIdle()
        advance(500)
        landing.glowOn(15) shouldBe 0f
        (scroll.value <= place) shouldBe true
    }

    private fun assertLitInItsPlace() {
        topOf("Row 15").shouldBeBetween(0.2f, 0.34f, 0f)
        landing.glowOn(15) shouldBe 1f
        composeRule.onNodeWithText("Row 15").assertIsFocused()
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

    @Test
    fun `a listener who scrolled before the page had loaded is left where they are, also after a rebuild`() {
        var isLoaded by mutableStateOf(false)
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { Page(to = To(25), isLoaded = isLoaded) }
        composeRule.onRoot().performTouchInput { swipeUp(startY = 700f, endY = 500f) }
        val place = composeRule.runOnIdle { scroll.value }

        isLoaded = true
        composeRule.waitForIdle()
        composeRule.runOnIdle { scroll.value } shouldBe place

        restoration.emulateSavedInstanceStateRestore()
        composeRule.runOnIdle { scroll.value } shouldBe place
        composeRule.onAllNodes(isFocused()).assertCountEquals(0)
    }

    @Test
    fun `a landing stopped by the listener's finger isn't taken up again`() {
        composeRule.mainClock.autoAdvance = false
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { Page(to = To(29), animateScroll = true) }
        advance(100)
        composeRule.onRoot().performTouchInput {
            down(center)
            moveBy(Offset(0f, 60f))
            moveBy(Offset(0f, 60f))
        }
        advance(2_000)
        (scroll.value in 1..<scroll.maxValue) shouldBe true
        landing.glowOn(29) shouldBe 0f
        composeRule.onRoot().performTouchInput { up() }
        composeRule.mainClock.autoAdvance = true
        val rest = composeRule.runOnIdle { scroll.value }

        restoration.emulateSavedInstanceStateRestore()

        composeRule.runOnIdle { scroll.value } shouldBe rest
        composeRule.onAllNodes(isFocused()).assertCountEquals(0)
    }

    /** A page landing on a switch row between two others, reached by [mode]. */
    @Composable
    private fun SwitchPage(
        mode: InputMode,
        onChange: (Boolean) -> Unit,
    ) {
        val inputMode =
            object : InputModeManager {
                override val inputMode = mode

                override fun requestInputMode(inputMode: InputMode) = false
            }
        MaterialTheme {
            CompositionLocalProvider(LocalInputModeManager provides inputMode) {
                LandingHost(landing = To("switch"), isLoaded = true) {
                    Column {
                        SettingRow(title = "Above", anchor = "above", onClick = {})
                        SettingToggleRow(
                            title = "Bedtime",
                            subtitle = "Starts a sleep timer",
                            anchor = "switch",
                            checked = false,
                            onCheckedChange = onChange,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `with a keyboard, Enter works on the row at once, and landing alone changes nothing`() {
        val changes = mutableListOf<Boolean>()
        composeRule.setContent { SwitchPage(InputMode.Keyboard) { changes += it } }
        composeRule.waitForIdle()
        changes shouldBe []

        composeRule.onNodeWithText("Bedtime").assertIsFocused().performKeyInput { pressKey(Key.Enter) }

        changes shouldBe [true]
    }

    @Test
    fun `by touch too the row is focused, and nothing is changed`() {
        val changes = mutableListOf<Boolean>()
        composeRule.setContent { SwitchPage(InputMode.Touch) { changes += it } }

        composeRule.onNodeWithText("Bedtime").assertIsFocused()
        changes shouldBe []
    }

    @Test
    fun `a screen reader finds the whole row and its switch in the one that is focused`() {
        for (mode in [InputMode.Keyboard, InputMode.Touch]) assertWholeRowIsFocused(mode)
    }

    private var shownMode by mutableStateOf<InputMode?>(null)

    private fun assertWholeRowIsFocused(mode: InputMode) {
        if (shownMode == null) {
            composeRule.setContent { shownMode?.let { key(it) { SwitchPage(it) {} } } }
        }
        shownMode = mode
        composeRule.waitForIdle()

        composeRule
            .onNode(isFocused())
            .assert(hasText("Bedtime") and hasText("Starts a sleep timer") and isToggleable() and isOff())
        composeRule.onAllNodes(isFocused(), useUnmergedTree = true).assertCountEquals(1)
    }
}
