package com.calypsan.listenup.client.features.contributors

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.calypsan.listenup.client.domain.model.BookContributor
import com.calypsan.listenup.client.testing.Windows
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Book Detail's All credits (spec D8): everyone credited, grouped under their role — the heading says who wrote,
 * who read, who translated — as web's dialog and iOS's Cast & Credits do. A person in two roles is under both.
 */
@RunWith(RobolectricTestRunner::class)
class FullCastByRoleTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val everyone =
        [
            BookContributor(id = "a1", name = "Ann Author", roles = ["author"]),
            BookContributor(id = "n1", name = "Ned Narrator", roles = ["narrator"]),
            BookContributor(id = "n2", name = "Nia Narrator", roles = ["narrator"]),
            BookContributor(id = "t1", name = "Tess Both", roles = ["translator", "narrator"]),
        ]

    private fun show(narratedByAi: Boolean = false) {
        composeRule.setContent {
            MaterialTheme {
                FullCastSheetFor(
                    role = CastRole.All,
                    authors = [],
                    narrators = [],
                    onContributorClick = {},
                    onDismiss = {},
                    everyone = if (narratedByAi) everyone.take(1) else everyone,
                    narratedByAi = narratedByAi,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun assertGroupedByRole() {
        ["Author", "Narrators", "Translator"].forEach { role ->
            composeRule.onNode(isHeading() and hasText(role)).assertExists()
        }
        composeRule.onAllNodesWithText("Tess Both").fetchSemanticsNodes().size shouldBe 2
    }

    @Test
    @Config(qualifiers = Windows.PHONE)
    fun `on a phone the sheet heads each role and lists its people under it`() {
        show()
        assertGroupedByRole()
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `on a tablet the dialog does the same`() {
        show()
        assertGroupedByRole()
    }

    @Test
    @Config(qualifiers = Windows.PHONE)
    fun `on a phone, a book narrated by AI ends its credits with that line, which is nobody to open`() {
        show(narratedByAi = true)
        assertEndsWithAiLine()
    }

    @Test
    @Config(qualifiers = Windows.TABLET)
    fun `on a tablet the dialog ends the same way`() {
        show(narratedByAi = true)
        assertEndsWithAiLine()
    }

    private fun assertEndsWithAiLine() {
        val line = composeRule.onNodeWithText("Narrated by AI").assertHasNoClickAction().fetchSemanticsNode()
        val author = composeRule.onNodeWithText("Ann Author", useUnmergedTree = true).fetchSemanticsNode()
        (line.boundsInRoot.top > author.boundsInRoot.top) shouldBe true
        composeRule.onNode(isHeading() and hasText("Narrators")).assertDoesNotExist()
    }
}
