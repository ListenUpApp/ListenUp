package com.calypsan.listenup.client.features.admin.import

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.api.dto.auth.UserId
import com.calypsan.listenup.api.dto.imports.AbsUserMatch
import com.calypsan.listenup.api.dto.imports.MatchTier
import com.calypsan.listenup.client.domain.model.AdminUserInfo
import com.calypsan.listenup.core.AbsUserId
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The server suggests an account for an Audiobookshelf user it can match exactly. The card offers it
 * as one tap; nothing is assigned until the admin takes it.
 */
@RunWith(RobolectricTestRunner::class)
class UserMatchCardTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val ada =
        AdminUserInfo(
            id = "u1",
            email = "ada@example.com",
            displayName = "Ada Lovelace",
            firstName = null,
            lastName = null,
            isRoot = false,
            role = "member",
            status = "active",
            createdAt = "2026-01-01T00:00:00Z",
        )

    private val assigned = mutableListOf<String>()

    @Test
    fun `a suggested account is named, and Accept assigns it`() {
        render(suggested = "u1")

        composeRule.onNodeWithText("Suggested: Ada Lovelace").assertIsDisplayed()
        composeRule.onNodeWithText("Accept").performClick()

        composeRule.runOnIdle { assigned shouldContainExactly ["u1"] }
    }

    @Test
    fun `no suggestion shows without a match`() {
        render(suggested = null)

        composeRule.onNodeWithText("Assign").assertIsDisplayed()
        composeRule.onNodeWithText("Accept").assertDoesNotExist()
    }

    @Test
    fun `no suggestion shows for an account that is not in the list`() {
        render(suggested = "someone-else")

        composeRule.onNodeWithText("Accept").assertDoesNotExist()
    }

    @Test
    fun `the suggestion goes once the user is skipped`() {
        render(suggested = "u1", isSkipped = true)

        composeRule.onNodeWithText("Accept").assertDoesNotExist()
    }

    private fun render(
        suggested: String?,
        isSkipped: Boolean = false,
    ) {
        composeRule.setContent {
            MaterialTheme {
                UserMatchCard(
                    match =
                        AbsUserMatch(
                            absUserId = AbsUserId("au1"),
                            absUsername = "ada",
                            absEmail = "ada@example.com",
                            suggestedUserId = suggested?.let(::UserId),
                            confidence = if (suggested == null) MatchTier.UNMATCHED else MatchTier.STRONG,
                        ),
                    assignedUserId = null,
                    isSkipped = isSkipped,
                    listenupUsers = [ada],
                    onAssign = { assigned += it.id },
                    onSkip = {},
                )
            }
        }
    }
}
