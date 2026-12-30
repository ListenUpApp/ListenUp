package com.calypsan.listenup.client.features.readingorder

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import com.calypsan.listenup.client.design.components.LocalNowPlayingInsets
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import io.kotest.matchers.collections.shouldBeEmpty
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Rotation recreates the activity. The editor comes back where the reader was, the name they were typing unsaved. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadingOrderEditorRotationTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val log = ActionLog()

    /** One call site for both activities, as an app's own onCreate is: saved state is found again by where it was. */
    private fun ComponentActivity.show() =
        setContent {
            ListenUpTheme(dynamicColor = false) {
                CompositionLocalProvider(
                    LocalSnackbarHostState provides remember { SnackbarHostState() },
                    LocalNowPlayingInsets provides WindowInsets(bottom = 0.dp),
                ) {
                    ReadingOrderEditor(
                        state = EditorFixtures.ready(EditorFixtures.manyRows(40)),
                        addBooks = MutableStateFlow(EditorFixtures.addBooks),
                        chooser = PartChooserUiState.Closed,
                        events = emptyFlow(),
                        partsAdded = emptyFlow(),
                        actions = log.actions,
                        onBack = {},
                        onGone = {},
                    )
                }
            }
        }

    private fun book(title: String) = composeRule.onNode(hasText(title) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))

    @Test
    @Config(qualifiers = "w411dp-h800dp")
    fun `turning a phone on its side keeps the books in view where they were, and saves nothing`() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.show() }
            // The details, the heading, then the books: Title 21 is item 22.
            composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(22)
            composeRule.waitForIdle()
            book("Title 21").assertIsDisplayed()

            RuntimeEnvironment.setQualifiers("w800dp-h411dp-land")
            scenario.recreate()
            scenario.onActivity { it.show() }
            composeRule.waitForIdle()

            book("Title 21").assertIsDisplayed()
            log.calls.filter { it.startsWith("commit") || it.startsWith("leave") }.shouldBeEmpty()
        }
    }

    private val nameField get() = composeRule.onNode(hasSetTextAction())

    private fun ActivityScenario<ComponentActivity>.turnTo(qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        recreate()
        onActivity { it.show() }
        composeRule.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w411dp-h800dp")
    fun `a phone turned on its side and back at the top of the order is still at the top`() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.show() }
            nameField.assertIsDisplayed()

            scenario.turnTo("w800dp-h411dp-land")
            nameField.assertIsDisplayed()
            scenario.turnTo("w411dp-h800dp")

            nameField.assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h800dp")
    fun `turning the device halfway through typing a name saves nothing, and keeps what was typed`() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.show() }
            nameField.performClick()
            nameField.performTextReplacement("Cosmere, my w")
            composeRule.waitForIdle()

            scenario.turnTo("w800dp-h411dp-land")

            nameField.assertTextContains("Cosmere, my w")
            log.calls.filter { it.startsWith("commit") || it.startsWith("leave") }.shouldBeEmpty()
        }
    }
}
