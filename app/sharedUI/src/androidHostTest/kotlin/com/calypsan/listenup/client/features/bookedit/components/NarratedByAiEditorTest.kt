package com.calypsan.listenup.client.features.bookedit.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.api.dto.ContributorRole
import com.calypsan.listenup.client.domain.model.EditableContributor
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.presentation.bookedit.BookEditForm
import com.calypsan.listenup.client.testing.assertTouchTargetAtLeast
import com.calypsan.listenup.client.testing.setOptionContent
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Narrated by AI" in the editor: one checkbox row, and what it does to the names under it. */
@RunWith(RobolectricTestRunner::class)
class NarratedByAiEditorTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var ticked: Boolean? = null

    @Test
    fun `the whole row is one checkbox a finger can hit`() {
        show(form())

        composeRule
            .onNodeWithText(LABEL)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assertIsOff()
            .assertTouchTargetAtLeast()
            .performClick()

        ticked shouldBe true
    }

    @Test
    fun `ticked, the names stay but nothing can be done with them, and the row says what Save does`() {
        show(form().copy(narratedByAi = true))

        composeRule.onNodeWithText(LABEL).assertIsOn()
        composeRule
            .onNodeWithText("Saving takes the narrators below off this book. Untick to keep them.", substring = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText("Mina Harker").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Remove Mina Harker").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Remove Narrator section").assertDoesNotExist()
        // A disabled field takes no text, so it isn't found by its text action.
        composeRule.onNode(hasSetTextAction() and hasText("Add narrator…")).assertDoesNotExist()
        composeRule.onNodeWithText("Add narrator…").assertIsNotEnabled()
        composeRule.onNode(hasSetTextAction() and hasText("Add author…")).assertIsEnabled()
    }

    @Test
    fun `on an older server a tap explains, and the names work as ever`() {
        show(form().copy(aiNarrationSupport = FeatureAvailability.NeedsNewerServer(null, "0.9.21", isAdmin = true)))

        composeRule.onNodeWithText("Needs a newer ListenUp server", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText(LABEL).performClick()

        composeRule.onNodeWithText("Marking a book as narrated by AI needs a newer server").assertIsDisplayed()
        composeRule.onNodeWithText("Update ListenUp on the server to mark books as narrated by AI.").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Remove Mina Harker").assertExists()
        ticked shouldBe null
    }

    private fun form() =
        BookEditForm(
            contributors =
                [
                    EditableContributor(id = "c1", name = "Mina Harker", roles = [ContributorRole.NARRATOR]),
                    EditableContributor(id = "c2", name = "Bram Stoker", roles = [ContributorRole.AUTHOR]),
                ],
            hasStoredNarrators = true,
            visibleRoles = [ContributorRole.AUTHOR, ContributorRole.NARRATOR],
        )

    private fun show(form: BookEditForm) =
        composeRule.setOptionContent {
            MaterialTheme {
                TalentSection(
                    visibleRoles = form.visibleRoles,
                    availableRolesToAdd = [],
                    contributorsForRole = form::contributorsForRole,
                    roleSearchQueries = emptyMap(),
                    roleSearchResults = emptyMap(),
                    roleSearchLoading = emptyMap(),
                    roleOfflineResults = emptyMap(),
                    onRoleSearchQueryChange = { _, _ -> },
                    onContributorSelected = { _, _ -> },
                    onContributorEntered = { _, _ -> },
                    onRemoveContributor = { _, _ -> },
                    onAddRoleSection = {},
                    onRemoveRoleSection = {},
                    canClearRole = form::canClearRole,
                    narratedByAi = form.narratedByAi,
                    narratorOptions = {
                        NarratedByAiRow(
                            checked = form.narratedByAi,
                            note = form.aiNarrationNote,
                            support = form.aiNarrationSupport,
                            onCheckedChange = { ticked = it },
                        )
                    },
                )
            }
        }

    private companion object {
        const val LABEL = "Narrated by AI"
    }
}
