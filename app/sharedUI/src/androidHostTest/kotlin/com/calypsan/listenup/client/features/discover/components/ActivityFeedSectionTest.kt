package com.calypsan.listenup.client.features.discover.components

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.calypsan.listenup.client.features.discover.NOW_MS
import com.calypsan.listenup.client.features.discover.WithAvatarDependencies
import com.calypsan.listenup.client.presentation.discover.ActivityFeedUiState
import com.calypsan.listenup.client.presentation.discover.ActivityUiModel
import com.calypsan.listenup.client.presentation.discover.ListeningNowUiModel
import org.junit.After
import io.kotest.matchers.shouldBe
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Activity: one wording ("Activity"), six rows then "See all activity" (its own screen, X33), your
 * own rows read "You", every row leads somewhere, book rows carry a cover,
 * and the avatar is its own profile link.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], qualifiers = "w412dp-h3000dp")
class ActivityFeedSectionTest {
    // Compose 1.13 starts a blank rule in touch mode, where controls are not keyboard-focusable; these specs drive a
    // keyboard, as a real key press would switch the device into.
    @get:Rule
    val composeRule = createComposeRule(ComposeUiTestConfig(inputMode = InputMode.Keyboard))

    @After
    fun stopGlobalKoin() {
        stopKoin()
    }

    private fun row(
        id: String,
        type: String,
        userId: String = "maya",
        name: String = "Maya Chen",
        bookId: String? = "b-$id",
        shelfId: String? = null,
        isYou: Boolean = false,
    ) = ActivityUiModel(
        id = id,
        userId = userId,
        type = type,
        occurredAt = NOW_MS,
        userDisplayName = name,
        bookId = bookId,
        bookTitle = "Piranesi",
        bookAuthorName = "Susanna Clarke",
        bookCoverPath = "/tmp/$id.webp",
        bookCoverHash = null,
        isReread = false,
        durationMs = 2_880_000,
        milestoneValue = 30,
        milestoneUnit = null,
        shelfId = shelfId,
        shelfName = shelfId?.let { "Sci-fi" },
        isYou = isYou,
    )

    private fun listener(
        userId: String = "kyle",
        name: String = "Kyle Harnett",
    ) = ListeningNowUiModel(
        userId = userId,
        userDisplayName = name,
        bookId = "red-rising",
        bookTitle = "Red Rising",
        bookAuthorName = "Pierce Brown",
        bookCoverPath = "/tmp/red-rising.webp",
        bookCoverHash = null,
        startedAt = NOW_MS,
    )

    private fun show(
        rows: List<ActivityUiModel>,
        listeningNow: List<ListeningNowUiModel> = emptyList(),
        onBookClick: (String) -> Unit = {},
        onShelfClick: (String) -> Unit = {},
        onUserClick: (String) -> Unit = {},
        onAddToShelf: (String) -> Unit = {},
        onSeeAll: (() -> Unit)? = {},
    ) {
        composeRule.setContent {
            WithAvatarDependencies {
                ActivityFeedSection(
                    state = ActivityFeedUiState.Ready(rows, listeningNow),
                    onBookClick = onBookClick,
                    onShelfClick = onShelfClick,
                    onUserClick = onUserClick,
                    onRetry = {},
                    onAddToShelf = onAddToShelf,
                    onSeeAll = onSeeAll,
                )
            }
        }
    }

    @Test
    fun theHeadingIsActivity() {
        show(listOf(row("a", "finished_book")))
        composeRule.onNode(hasText("Activity") and isHeading()).assertExists()
    }

    @Test
    fun sixRowsThenSeeAllActivityOpensTheFullFeedInsteadOfExpanding() {
        // Rewritten from "See all expands in place": rows 7–100 are still reachable, now on their own screen.
        var opened = 0
        show((1..9).map { row("a$it", "finished_book") }, onSeeAll = { opened++ })
        composeRule.onAllNodesWithTag("activity-row").assertCountEquals(6)
        composeRule.onNode(hasText("See all activity") and hasClickAction()).performClick()
        assertEquals(1, opened)
        composeRule.onAllNodesWithTag("activity-row").assertCountEquals(6)
    }

    @Test
    fun aHostWithNoSeeAllScreenShowsNoLink() {
        show((1..9).map { row("a$it", "finished_book") }, onSeeAll = null)
        composeRule.onNodeWithText("See all activity").assertDoesNotExist()
    }

    @Test
    fun noSeeAllWhenEverythingFits() {
        show((1..4).map { row("a$it", "finished_book") })
        composeRule.onNodeWithText("See all activity").assertDoesNotExist()
    }

    @Test
    fun yourRowReadsYou() {
        show(listOf(row("a", "finished_book", userId = "me", name = "Simon Hull", isYou = true)))
        composeRule.onNodeWithText("You finished Piranesi by Susanna Clarke", substring = true).assertExists()
    }

    @Test
    fun aBookRowOpensTheBookAShelfRowTheShelfAndAJoinTheActor() {
        val opened = mutableListOf<String>()
        show(
            listOf(
                row("b", "finished_book"),
                row("s", "shelf_created", bookId = null, shelfId = "sh1"),
                row("j", "user_joined", userId = "ellie", name = "Ellie Ward", bookId = null),
            ),
            onBookClick = { opened += "book:$it" },
            onShelfClick = { opened += "shelf:$it" },
            onUserClick = { opened += "user:$it" },
        )
        composeRule.onNode(hasText("finished", substring = true) and hasClickAction()).performClick()
        composeRule.onNode(hasText("created the shelf", substring = true) and hasClickAction()).performClick()
        composeRule.onNode(hasText("joined the server", substring = true) and hasClickAction()).performClick()
        assertEquals(listOf("book:b-b", "shelf:sh1", "user:ellie"), opened)
    }

    @Test
    fun theAvatarIsItsOwnProfileLink() {
        show(listOf(row("a", "finished_book")))
        composeRule.onNodeWithContentDescription("Maya Chen's profile").assertHasClickAction()
    }

    @Test
    fun aBookRowCarriesItsCover() {
        show(listOf(row("a", "finished_book"), row("j", "user_joined", bookId = null)))
        composeRule.onAllNodesWithTag("activity-cover", useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun longPressingABookRowOpensTheMenuWithTheBoardsWords() {
        show(listOf(row("a1", "finished_book")))
        composeRule.onNode(hasText("Piranesi", substring = true) and hasClickAction()).performTouchInput { longClick() }
        composeRule.onNodeWithText("Open Piranesi").assertIsDisplayed()
        composeRule.onNodeWithText("Maya Chen's profile").assertIsDisplayed()
        composeRule.onNodeWithText("Add Piranesi to a shelf").assertIsDisplayed()
    }

    @Test
    fun talkBackReachesEveryActionWithoutALongPress() {
        show(listOf(row("a1", "finished_book")))
        val labels =
            composeRule
                .onNode(hasClickAction() and hasText("Piranesi", substring = true))
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
                .map { it.label }
        assertEquals(listOf("Open Piranesi", "Maya Chen's profile", "Add Piranesi to a shelf"), labels)
    }

    @Test
    fun addToAShelfAsksToShelveThatOneBook() {
        var shelved: String? = null
        show(listOf(row("a1", "finished_book", bookId = "b-a1")), onAddToShelf = { shelved = it })
        composeRule.onNode(hasText("Piranesi", substring = true) and hasClickAction()).performTouchInput { longClick() }
        composeRule.onNodeWithText("Add Piranesi to a shelf").performClick()
        assertEquals("b-a1", shelved)
    }

    @Test
    fun theMenuKeyOnAFocusedRowOpensTheMenu() {
        show(listOf(row("a1", "finished_book")))
        composeRule.onNode(hasClickAction() and hasText("Piranesi", substring = true)).apply {
            requestFocus()
            performKeyInput { pressKey(Key.Menu) }
        }
        composeRule.onNodeWithText("Open Piranesi").assertIsDisplayed()
    }

    @Test
    fun aJoinRowOffersNoActionsBecauseItsTapIsAlreadyThePerson() {
        show(listOf(row("j", "user_joined", bookId = null)))
        val config =
            composeRule
                .onNode(hasClickAction() and hasText("joined", substring = true))
                .fetchSemanticsNode()
                .config
        assertEquals(false, SemanticsActions.CustomActions in config)
    }

    @Test
    fun aBookRowsSentenceSitsInsideTheBodysRoundedCornersSoNoLetterIsClipped() {
        // The body is clipped to a rounded shape for its ripple; text flush against its corner lost
        // its first letter ("ines Duarte", "?d ago") on rows tall enough to fill it.
        show(listOf(row("a1", "finished_book")))
        val body = composeRule.onNode(hasClickAction() and hasText("Piranesi", substring = true)).fetchSemanticsNode()
        val sentence =
            composeRule
                .onNode(hasText("Maya Chen finished", substring = true), useUnmergedTree = true)
                .fetchSemanticsNode()
        val inset = with(composeRule.density) { 4.dp.toPx() }
        (sentence.boundsInRoot.left - body.boundsInRoot.left >= inset) shouldBe true
        (sentence.boundsInRoot.top - body.boundsInRoot.top >= inset) shouldBe true
    }

    @Test
    fun someoneListeningNowReadsIsListeningToWithListeningNowForTalkBack() {
        show(emptyList(), listeningNow = listOf(listener()))
        // TalkBack reads the merged row: the sentence, then "Listening now" where an event says when.
        composeRule
            .onNode(
                hasClickAction() and
                    hasText("Kyle Harnett is listening to Red Rising by Pierce Brown") and
                    hasText("Listening now"),
            ).assertExists()
        composeRule.onAllNodesWithTag("activity-listening-now", useUnmergedTree = true).assertCountEquals(1)
        composeRule.onAllNodesWithTag("activity-cover", useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun aLiveRowSitsAboveEveryEventAndOpensTheBookItNames() {
        var opened: String? = null
        show(listOf(row("a1", "finished_book")), listeningNow = listOf(listener()), onBookClick = { opened = it })
        val rows = composeRule.onAllNodesWithTag("activity-row").fetchSemanticsNodes()
        val live = composeRule.onNode(hasClickAction() and hasText("is listening to", substring = true))
        (live.fetchSemanticsNode().boundsInRoot.top < rows.last().boundsInRoot.top) shouldBe true
        live.performClick()
        assertEquals("red-rising", opened)
    }

    @Test
    fun aLiveRowOffersTheSameActionsAsABookRow() {
        show(emptyList(), listeningNow = listOf(listener()))
        val labels =
            composeRule
                .onNode(hasClickAction() and hasText("is listening to", substring = true))
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
                .map { it.label }
        assertEquals(listOf("Open Red Rising", "Kyle Harnett's profile", "Add Red Rising to a shelf"), labels)
    }
}
