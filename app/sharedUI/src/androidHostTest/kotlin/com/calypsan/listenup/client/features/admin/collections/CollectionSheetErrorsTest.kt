package com.calypsan.listenup.client.features.admin.collections

import com.calypsan.listenup.api.dto.SharePermission
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.domain.model.AdminUserInfo
import com.calypsan.listenup.client.domain.model.Collection
import com.calypsan.listenup.client.domain.model.SearchHit
import com.calypsan.listenup.client.domain.model.SearchHitType
import com.calypsan.listenup.client.presentation.admin.AdminCollectionDetailUiState
import com.calypsan.listenup.client.testing.assertSaidOnlyInOpenSheet
import com.calypsan.listenup.client.testing.awaitText
import com.calypsan.listenup.client.testing.setContentWithAppMessages
import com.calypsan.listenup.client.testing.timesOnScreen
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Add member and Add books stay open when their request fails, so they say why, and don't mistake it for an answer. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class CollectionSheetErrorsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val errors = ErrorBus()
    private var state by mutableStateOf(ready)
    private var loads = 0

    /** Fails as the view model does: on the error bus, and in the state until the screen has seen it. */
    private fun fail() {
        errors.emit(TransportError.NetworkUnavailable())
        state = state.copy(isLoadingUsers = false, error = "No internet connection. Check your network.")
        composeRule.waitForIdle()
        state = state.copy(error = null)
    }

    private fun showAddMember() =
        composeRule.setContentWithAppMessages(errors) {
            if (state.showAddMemberSheet) {
                AddMemberBottomSheet(
                    state = state,
                    onReload = {
                        loads++
                        state = state.copy(isLoadingUsers = true)
                    },
                    onDismiss = { state = state.copy(showAddMemberSheet = false) },
                    onUserSelected = { fail() },
                )
            }
        }

    @Test
    fun `people who couldn't be loaded aren't said to be members already`() {
        showAddMember()

        composeRule.runOnIdle { fail() }

        composeRule.awaitText(OFFLINE)
        composeRule.timesOnScreen(ALL_MEMBERS) shouldBe 0
        composeRule.assertSaidOnlyInOpenSheet(OFFLINE) { state = state.copy(showAddMemberSheet = false) }
    }

    @Test
    fun `trying again loads them, and everyone being a member is then said`() {
        showAddMember()
        composeRule.runOnIdle { fail() }
        composeRule.awaitText(OFFLINE)

        composeRule.onNodeWithText("Try again").performClick()
        composeRule.waitForIdle()
        loads shouldBe 1
        composeRule.timesOnScreen(OFFLINE) shouldBe 0

        composeRule.runOnIdle { state = state.copy(isLoadingUsers = false) }
        composeRule.awaitText(ALL_MEMBERS)
    }

    @Test
    fun `a member who wasn't added is explained in the sheet, over the people to choose from`() {
        state = state.copy(availableUsers = [quinn])
        showAddMember()

        composeRule.onNodeWithText("Quinn").performClick()

        composeRule.awaitText(OFFLINE)
        composeRule.timesOnScreen("Quinn") shouldBe 1
        composeRule.assertSaidOnlyInOpenSheet(OFFLINE) { state = state.copy(showAddMemberSheet = false) }
    }

    @Test
    fun `a book search that failed doesn't say there are no such books`() {
        showAddBooks(results = [])

        composeRule.runOnIdle { errors.emit(TransportError.NetworkUnavailable()) }

        composeRule.awaitText(OFFLINE)
        composeRule.timesOnScreen(NO_RESULTS) shouldBe 0
        composeRule.assertSaidOnlyInOpenSheet(OFFLINE) { state = state.copy(showAddBooks = false) }
    }

    @Test
    fun `a book that wasn't added is explained in the sheet`() {
        showAddBooks(results = [SearchHit(id = "b1", type = SearchHitType.BOOK, name = "Joyland")])

        composeRule.onNodeWithText("Joyland").performClick()

        composeRule.assertSaidOnlyInOpenSheet(OFFLINE) { state = state.copy(showAddBooks = false) }
    }

    private fun showAddBooks(results: List<SearchHit>) {
        state = state.copy(showAddBooks = true, bookQuery = "joy", bookResults = results)
        composeRule.setContentWithAppMessages(errors) {
            if (state.showAddBooks) {
                AddBooksToCollectionSheet(
                    query = state.bookQuery,
                    results = state.bookResults,
                    isSearching = false,
                    onQueryChange = {},
                    onBookSelected = { errors.emit(TransportError.NetworkUnavailable()) },
                    onDismiss = {},
                )
            }
        }
    }

    private companion object {
        const val OFFLINE = "Can't reach the server. Check your connection."
        const val ALL_MEMBERS = "All users are already members of this collection"
        const val NO_RESULTS = "No books found."

        val ready =
            AdminCollectionDetailUiState.Ready(
                collection =
                    Collection(
                        id = "c1",
                        name = "Staff picks",
                        ownerId = "root",
                        isInbox = false,
                        isSystem = false,
                        bookCount = 0,
                        callerPermission = SharePermission.Write,
                        isOwner = true,
                    ),
                editedName = "Staff picks",
                showAddMemberSheet = true,
            )

        val quinn =
            AdminUserInfo(
                id = "u1",
                email = "quinn@example.com",
                displayName = "Quinn",
                firstName = null,
                lastName = null,
                isRoot = false,
                role = "MEMBER",
                status = "ACTIVE",
                createdAt = "0",
            )
    }
}
