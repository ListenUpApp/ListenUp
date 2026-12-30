package com.calypsan.listenup.client.features.readingorder

import android.view.View
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.api.error.ReadingOrderError
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.design.components.AppSnackbarHost
import com.calypsan.listenup.client.design.components.LocalAskServerAgain
import com.calypsan.listenup.client.design.components.LocalNowPlayingInsets
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.features.seriesdetail.Cosmere
import com.calypsan.listenup.client.features.seriesdetail.CosmereOrders
import com.calypsan.listenup.client.features.shell.components.GlobalErrorSnackbar
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.OrderDeletionUi
import com.calypsan.listenup.client.presentation.readingorder.OrderFollowersUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserPurpose
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartsAdded
import com.calypsan.listenup.client.presentation.readingorder.PartsAddedToken
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorEvent
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.client.presentation.readingorder.RemovedBookToken
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.client.testing.TalkBackOrder
import com.calypsan.listenup.client.testing.assertNotClipped
import com.calypsan.listenup.client.testing.assertTouchTargetAtLeast
import com.calypsan.listenup.client.testing.isLiveRegion
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.core.error.ErrorBus
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The reading-order editor: its name field, its rows, what it says aloud, and how it closes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h1200dp")
class ReadingOrderEditorTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var composeView: View
    private lateinit var backDispatcher: OnBackPressedDispatcher
    private val log = ActionLog()
    private val events = Channel<ReadingOrderEditorEvent>(Channel.BUFFERED)
    private val eventFlow = events.receiveAsFlow()
    private val addBooks = MutableStateFlow<AddBooksUiState>(EditorFixtures.addBooks)
    private var chooser by mutableStateOf<PartChooserUiState>(PartChooserUiState.Closed)
    private val addedChannel = Channel<PartsAdded>(Channel.BUFFERED)
    private val partsAdded = addedChannel.receiveAsFlow()
    private val snackbars = SnackbarHostState()
    private var state by mutableStateOf<ReadingOrderEditorUiState>(EditorFixtures.ready())
    private var isOpen by mutableStateOf(true)
    private var backs = 0
    private val gone = mutableListOf<String?>()

    /** What the view model does with a move while a row is held: the rows follow it at once. */
    private fun moveHeldRow(
        entryId: String,
        toIndex: Int,
    ) {
        val rows = (state as ReadingOrderEditorUiState.Ready).rows
        val others = rows.filterNot { it.entryId == entryId }
        val moved = others.take(toIndex) + rows.filter { it.entryId == entryId } + others.drop(toIndex)
        state = EditorFixtures.ready(moved.mapIndexed { index, row -> row.copy(number = index + 1) })
    }

    private fun render(
        initial: ReadingOrderEditorUiState = EditorFixtures.ready(),
        fontScale: Float = 1f,
        actions: ReadingOrderEditorActions = log.actions,
        errors: ErrorBus? = null,
    ) {
        state = initial
        composeRule.setContent {
            val view = LocalView.current
            val back = LocalOnBackPressedDispatcherOwner.current
            SideEffect {
                composeView = view
                back?.let { backDispatcher = it.onBackPressedDispatcher }
            }
            errors?.let { GlobalErrorSnackbar(snackbarHostState = snackbars, errorBus = it) }
            ListenUpTheme(dynamicColor = false) {
                CompositionLocalProvider(
                    LocalSnackbarHostState provides snackbars,
                    LocalNowPlayingInsets provides WindowInsets(bottom = 0.dp),
                    LocalAskServerAgain provides {},
                ) {
                    AtFontScale(fontScale) {
                        Box {
                            if (isOpen) {
                                ReadingOrderEditor(
                                    state = state,
                                    addBooks = addBooks,
                                    chooser = chooser,
                                    events = eventFlow,
                                    partsAdded = partsAdded,
                                    actions = actions,
                                    onBack = { backs++ },
                                    onGone = { gone += it },
                                )
                            }
                            Column { AppSnackbarHost(snackbars) }
                        }
                    }
                }
            }
        }
    }

    private fun send(event: ReadingOrderEditorEvent) {
        val _ = events.trySend(event)
        composeRule.waitForIdle()
    }

    private fun awaitText(text: String) =
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()
        }

    private val nameField get() = composeRule.onNode(hasSetTextAction())

    private fun row(title: String): SemanticsNodeInteraction =
        composeRule.onNode(
            hasText(title) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions),
        )

    private fun actionLabels(title: String): List<String> =
        row(title).fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }

    private fun runAction(
        title: String,
        label: String,
    ) {
        val action =
            row(title).fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == label }
        composeRule.runOnIdle { action.action() shouldBe true }
        composeRule.waitForIdle()
    }

    private fun openMenu(title: String) = composeRule.onNodeWithContentDescription("Options for $title").performClick()

    // ── Parts of books ──────────────────────────────────────────────────────────

    private fun openChooser(entryId: String) = "chooser:${PartChooserEvent.OpenForRow(entryId)}"

    private val dividable get() = EditorFixtures.ready().copy(dividableBooks = [Cosmere.finalEmpire.id])

    @Test
    fun `a book with chapters offers a part of it, in its menu and to a screen reader`() {
        render(dividable)

        openMenu("The Final Empire")
        composeRule.onNodeWithText("Add part of this book…").performClick()
        composeRule.waitForIdle()
        log.calls shouldBe [openChooser("fe")]
        actionLabels("The Final Empire") shouldContain "Add part of this book…"
        actionLabels("Elantris").contains("Add part of this book…") shouldBe false
    }

    @Test
    fun `the chooser takes the editor's place, and gives it back with the row the reader came from`() {
        render(dividable)
        runAction("The Final Empire", "Add part of this book…")

        chooser = ChooserFixtures.chapters(first = 1)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Choose chapters").assertIsDisplayed()
        composeRule.onNodeWithText("Edit reading order").assertDoesNotExist()

        chooser = PartChooserUiState.Closed
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Edit reading order").assertIsDisplayed()
        row("The Final Empire").assertIsFocused()
    }

    @Test
    fun `the system's Back leaves the chooser, not the editor`() {
        render()
        chooser = ChooserFixtures.chapters()
        composeRule.waitForIdle()

        composeRule.runOnIdle { backDispatcher.onBackPressed() }

        log.calls.filter { it.startsWith("chooser") } shouldBe ["chooser:${PartChooserEvent.Close}"]
        log.calls.filter { it.startsWith("finish") }.shouldBeEmpty()
    }

    @Test
    fun `the system's Back asks before it drops chosen chapters`() {
        render()
        chooser = ChooserFixtures.chapters()
        composeRule.waitForIdle()
        chooser = ChooserFixtures.chapters(first = 1)
        composeRule.waitForIdle()

        composeRule.runOnIdle { backDispatcher.onBackPressed() }
        composeRule.waitForIdle()

        log.calls.filter { it.startsWith("chooser") }.shouldBeEmpty()
        composeRule.onNodeWithText("Discard").performClick()
        composeRule.waitForIdle()
        log.calls.filter { it.startsWith("chooser") } shouldBe ["chooser:${PartChooserEvent.Close}"]
    }

    @Test
    fun `a back swipe that is let go neither asks nor leaves`() {
        render()
        chooser = ChooserFixtures.chapters()
        composeRule.waitForIdle()
        chooser = ChooserFixtures.chapters(first = 1)
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            backDispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT))
            backDispatcher.dispatchOnBackProgressed(BackEventCompat(80f, 0f, 0.4f, BackEventCompat.EDGE_LEFT))
            backDispatcher.dispatchOnBackCancelled()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Discard").assertDoesNotExist()
        composeRule.onNodeWithText("Choose chapters").assertIsDisplayed()
        log.calls.filter { it.startsWith("chooser") }.shouldBeEmpty()
    }

    @Test
    @Config(qualifiers = "w400dp-h700dp")
    fun `the list of books is where the reader left it once a part is chosen, and at its top when it opens anew`() {
        val group = EditorFixtures.addBooks.groups.first()
        val many = (1..60).map { n -> group.books.last().run { copy(book = book.copy(id = BookId("b$n"), title = "Volume $n")) } }
        addBooks.value = EditorFixtures.addBooks.copy(groups = [group.copy(books = many)])
        render()
        composeRule.onNodeWithText("Add books").performClick()
        composeRule.waitForIdle()
        booksToAdd().performScrollToNode(hasText("Volume 40"))
        composeRule.waitForIdle()

        chooser = ChooserFixtures.stories(purpose = PartChooserPurpose.Use, bookLeaves = null)
        composeRule.waitForIdle()
        chooser = PartChooserUiState.Closed
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Volume 40").assertIsDisplayed()

        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNode(hasText("Add books") and hasClickAction()).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Volume 1").assertIsDisplayed()
    }

    private fun booksToAdd() = composeRule.onNode(hasScrollToNodeAction() and hasAnyDescendant(hasText("Volume", substring = true)))

    @Test
    fun `the list of books waits under the chooser it opened`() {
        render()
        composeRule.onNodeWithText("Add books").performClick()
        composeRule.waitForIdle()
        composeRule.onNode(isHeading() and hasText("Add books")).assertExists()

        chooser = ChooserFixtures.stories(purpose = PartChooserPurpose.Use, bookLeaves = null)
        composeRule.waitForIdle()
        composeRule.onNode(isHeading() and hasText("Add books")).assertDoesNotExist()
        composeRule.onNodeWithText("Use 4 parts").assertIsDisplayed()

        chooser = PartChooserUiState.Closed
        composeRule.waitForIdle()
        composeRule.onNode(isHeading() and hasText("Add books")).assertExists()
        log.calls.contains("clearPicker") shouldBe false
    }

    @Test
    fun `an added part is named, and Undo takes it out again`() {
        render()

        val _ = addedChannel.trySend(PartsAdded(["Salt and Ivory"], bookCount = 0, undo = PartsAddedToken()))
        awaitText("Added Salt and Ivory")
        composeRule.onNodeWithContentDescription("Undo: added Salt and Ivory").performClick()
        composeRule.waitForIdle()

        log.calls shouldBe ["undoParts"]
    }

    @Test
    fun `several added parts are counted, with the books that came with them`() {
        render()

        val _ = addedChannel.trySend(PartsAdded(["One", "Two"], bookCount = 0, undo = PartsAddedToken()))
        awaitText("Added 2 parts")
        val _ = addedChannel.trySend(PartsAdded(["One", "Two"], bookCount = 1, undo = PartsAddedToken()))
        awaitText("Added 3 to the order")
    }

    /** The order with a story of The Final Empire fourth. */
    private fun withStory(hasLostChapters: Boolean = false) =
        EditorFixtures.ready(
            EditorFixtures.rows.take(3) +
                CosmereOrders.story(4, "Salt and Ivory", Cosmere.finalEmpire, ShownChapters(11, 20), hasLostChapters),
        )

    @Test
    fun `a story goes by its own name, says where it is from, and its menu edits it`() {
        render(withStory())

        row("Salt and Ivory").assert(hasText("from The Final Empire · Ch\u00A011–20"))
        composeRule.onNodeWithText("Chapters changed.").assertDoesNotExist()
        openMenu("Salt and Ivory")
        composeRule.onNodeWithText("Edit part…").performClick()
        composeRule.waitForIdle()

        log.calls shouldBe [openChooser("entry-4")]
    }

    @Test
    fun `a story whose chapters were lost says so, and chooses them again`() {
        render(withStory(hasLostChapters = true))

        composeRule.onNode(hasClickAction() and hasText("Choose again")).assertTouchTargetAtLeast().performClick()

        log.calls shouldBe [openChooser("entry-4")]
    }

    private val olderServer = FeatureAvailability.NeedsNewerServer("0.9.22", "0.9.20", isAdmin = true)

    @Test
    fun `a server that takes no parts fades the row's part, says why, and leaves the rest of the menu`() {
        render(dividable.copy(partsSupport = olderServer))

        actionLabels("The Final Empire").contains("Add part of this book…") shouldBe false
        openMenu("The Final Empire")
        composeRule.onNode(hasClickAction() and hasText("Add part of this book…")).assertIsNotEnabled()
        composeRule.onNode(hasClickAction() and hasText("Move up")).assertIsEnabled()
        composeRule.onNodeWithText("Needs ListenUp server 0.9.22 or newer").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Adding part of a book needs a newer server").assertIsDisplayed()
        composeRule.onNodeWithText("Update ListenUp on the server to add parts of books.").assertIsDisplayed()
        log.calls.shouldBeEmpty()
    }

    @Test
    fun `a server that changes no order says why once`() {
        render(dividable.copy(partsSupport = olderServer, editing = olderServer))

        openMenu("The Final Empire")

        composeRule.onAllNodes(hasText("Needs ListenUp server 0.9.22 or newer") and hasAnyAncestor(isPopup())).assertCountEquals(1)
    }

    // ── What it shows ───────────────────────────────────────────────────────────

    @Test
    fun `the editor names the order, its series and every book in its place`() {
        render()

        composeRule.onNodeWithText("Edit reading order").assertIsDisplayed()
        nameField.assertTextEquals("Name", "Ultimate Read Order")
        composeRule.onNodeWithText("Series").assertIsDisplayed()
        composeRule.onNodeWithText("Cosmere").assertIsDisplayed()
        composeRule.onNodeWithText("In this order · 6").assertIsDisplayed()
        row("The Final Empire").assertTextEquals("2", "The Final Empire", "Mistborn Era 1 · Book 1")
        row("Warbreaker").assertTextEquals("5", "Warbreaker", "Also in Cosmere")
        composeRule.onNodeWithText("You're offline").assertDoesNotExist()
    }

    @Test
    fun `offline it says the order is saved here, and everything still works`() {
        render(EditorFixtures.ready().copy(isOnline = false))

        composeRule.onNodeWithText("You're offline", substring = true).assertIsDisplayed()
        composeRule
            .onNodeWithText(
                "This order is saved on this device. Others will see it once you're back online.",
                substring = true,
            ).assertIsDisplayed()
        openMenu("Warbreaker")
        composeRule.onNodeWithText("Move up").performClick()

        log.calls shouldBe ["up:wb"]
    }

    @Test
    fun `an order with no books says so, and can be given some`() {
        render(EditorFixtures.ready(rows = []))

        composeRule.onNodeWithText("In this order · 0").assertIsDisplayed()
        composeRule.onNodeWithText("No books in this order yet").assertIsDisplayed()
        composeRule.onNodeWithText("Add books").performClick()

        composeRule.onNode(isHeading() and hasText("Add books")).assertExists()
    }

    // ── A server too old to edit its books ──────────────────────────────────────

    private val tooOld =
        FeatureAvailability.NeedsNewerServer(neededVersion = "0.9.21", serverVersion = "0.9.10", isAdmin = false)

    @Test
    fun `on an older server Add books says what it needs, and explains instead of opening the list`() {
        render(EditorFixtures.ready().copy(editing = tooOld))

        composeRule.onNodeWithText("Needs ListenUp server 0.9.21 or newer").assertIsDisplayed()
        composeRule.onNodeWithText("Add books").performClick()

        composeRule.onNode(isHeading() and hasText("Add books")).assertDoesNotExist()
        composeRule.onNodeWithText("Reading order editing needs a newer server").assertIsDisplayed()
    }

    @Test
    fun `on an older server Add books stays at the end of its line`() {
        render(EditorFixtures.ready().copy(editing = tooOld))

        val button = composeRule.onAllNodesWithText("Add books", useUnmergedTree = true).onFirst().getUnclippedBoundsInRoot()
        val heading = composeRule.onNodeWithText("In this order · 6").getUnclippedBoundsInRoot()
        val reason = composeRule.onNodeWithText("Needs ListenUp server 0.9.21 or newer", useUnmergedTree = true)
        button.left shouldBeGreaterThan heading.right
        abs((reason.getUnclippedBoundsInRoot().right - button.right).value) shouldBeLessThan 2f
    }

    @Test
    fun `on an older server a book's menu is grayed, and says why`() {
        render(EditorFixtures.ready().copy(editing = tooOld))

        openMenu("Warbreaker")
        ["Move up", "Move down", "Move to top", "Move to bottom", "Remove from order"].forEach {
            composeRule.onNodeWithText(it).assertIsNotEnabled()
        }
        composeRule.onAllNodesWithText("Needs ListenUp server 0.9.21 or newer").onLast().performClick()

        composeRule.onNodeWithText("Reading order editing needs a newer server").assertIsDisplayed()
        log.calls.shouldBeEmpty()
    }

    @Test
    fun `on an older server the order can still be renamed and deleted`() {
        render(EditorFixtures.ready().copy(editing = tooOld))

        nameField.performTextReplacement("Cosmere, my way")
        nameField.performImeAction()
        composeRule.waitForIdle()

        log.calls shouldContain "commit:Cosmere, my way"
        composeRule.onNodeWithContentDescription("More options").assertIsEnabled()
    }

    // ── Name ────────────────────────────────────────────────────────────────────

    @Test
    fun `typing a name saves nothing until Done`() {
        render()

        nameField.performTextReplacement("Cosmere, my way")
        composeRule.waitForIdle()
        log.calls.filter { it.startsWith("commit") } shouldBe []

        nameField.performImeAction()
        composeRule.waitForIdle()
        log.calls.filter { it.startsWith("commit") } shouldBe ["commit:Cosmere, my way"]
    }

    private val names
        get() = log.calls.filter { call -> ["commit", "finish", "leave"].any { call.startsWith(it) } }

    @Test
    fun `Back saves the name being typed, and closes once it is saved`() {
        render()

        nameField.performTextReplacement("Cosmere, my way")
        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()
        names shouldBe ["finish:Cosmere, my way"]
        backs shouldBe 0

        send(ReadingOrderEditorEvent.Finished)
        backs shouldBe 1
    }

    @Test
    fun `the system Back waits for the name the same way`() {
        render()

        nameField.performTextReplacement("Cosmere, my way")
        composeRule.runOnIdle { backDispatcher.onBackPressed() }
        composeRule.waitForIdle()

        names shouldBe ["finish:Cosmere, my way"]
        backs shouldBe 0
    }

    @Test
    fun `a name refused on the way out keeps the screen, and says why`() {
        render()

        nameField.performTextReplacement("Taken")
        composeRule.onNodeWithContentDescription("Back").performClick()
        state = EditorFixtures.ready().copy(nameError = ReadingOrderError.NameAlreadyExists())
        composeRule.waitForIdle()

        backs shouldBe 0
        composeRule
            .onNodeWithText("This series already has a reading order with that name.", useUnmergedTree = true)
            .assertIsDisplayed()
        nameField.assertTextContains("Taken")
    }

    @Test
    fun `a screen taken away some other way saves the name being typed as it goes`() {
        render()

        nameField.performTextReplacement("Cosmere, my way")
        isOpen = false
        composeRule.waitForIdle()

        names shouldBe ["leave:Cosmere, my way"]
    }

    @Test
    fun `an order that has gone has no name left to save`() {
        render()

        nameField.performTextReplacement("Cosmere, my way")
        state = ReadingOrderEditorUiState.Gone
        composeRule.waitForIdle()
        isOpen = false
        composeRule.waitForIdle()

        names shouldBe []
    }

    @Test
    fun `a refused name says why under the field, and typing takes the reason away`() {
        render(EditorFixtures.ready().copy(nameError = ReadingOrderError.NameAlreadyExists()))

        composeRule
            .onNodeWithText("This series already has a reading order with that name.", useUnmergedTree = true)
            .assertIsDisplayed()
        nameField.performTextReplacement("Another")
        composeRule.waitForIdle()

        log.calls shouldBe ["clearNameError"]
    }

    @Test
    fun `a rename from elsewhere reaches the field, but never over what is being typed`() {
        render()

        state = EditorFixtures.ready().copy(name = "Renamed elsewhere")
        composeRule.waitForIdle()
        nameField.assertTextEquals("Name", "Renamed elsewhere")

        nameField.performTextReplacement("Half a na")
        state = EditorFixtures.ready().copy(name = "Renamed again")
        composeRule.waitForIdle()
        nameField.assertTextEquals("Name", "Half a na")
    }

    // ── Moving and removing ─────────────────────────────────────────────────────

    @Test
    fun `each row's menu moves or removes that book`() {
        render()
        [
            "Move up" to "up:hoa",
            "Move down" to "down:hoa",
            "Move to top" to "top:hoa",
            "Move to bottom" to "bottom:hoa",
            "Remove from order" to "remove:hoa",
        ].forEach { [item, call] ->
            openMenu("The Hero of Ages")
            composeRule.onNodeWithText(item).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText(item).assertDoesNotExist()
            log.calls.last() shouldBe call
        }
    }

    @Test
    fun `a move that leads nowhere is not in the menu`() {
        render()

        openMenu("Elantris")
        composeRule.onNodeWithText("Move up").assertDoesNotExist()
        composeRule.onNodeWithText("Move to top").assertDoesNotExist()
        composeRule.onNodeWithText("Move down").assertExists()
    }

    @Test
    fun `a screen reader can move and remove a row without the menu`() {
        render()

        actionLabels("The Hero of Ages") shouldBe
            ["Move up", "Move down", "Move to top", "Move to bottom", "Remove from order"]
        actionLabels("Elantris") shouldBe ["Move down", "Move to bottom", "Remove from order"]
        actionLabels("The Way of Kings") shouldBe ["Move up", "Move to top", "Remove from order"]
        runAction("The Hero of Ages", "Move to top")

        log.calls shouldBe ["top:hoa"]
    }

    @Test
    fun `a row moved to the top of a long order is followed there`() {
        render(EditorFixtures.ready(EditorFixtures.manyRows(40)))
        val list = composeRule.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasAnyDescendant(hasText("Title 35")) or hasText("Title 35"))

        runAction("Title 35", "Move to top")
        val rows = EditorFixtures.manyRows(40)
        val moved = [rows[34]] + rows.filterNot { it.entryId == "b35" }
        state = EditorFixtures.ready(moved.mapIndexed { index, row -> row.copy(number = index + 1) })
        composeRule.waitForIdle()

        row("Title 35").assertIsDisplayed()
    }

    @Test
    fun `after a removal focus goes to the book that took its place`() {
        render(
            actions =
                log.actions.copy(
                    onRemove = { id ->
                        val left = EditorFixtures.rows.filterNot { it.entryId == id }
                        state = EditorFixtures.ready(left.mapIndexed { index, row -> row.copy(number = index + 1) })
                    },
                ),
        )

        runAction("The Hero of Ages", "Remove from order")
        composeRule.waitForIdle()

        row("Warbreaker").assertIsFocused()
    }

    @Test
    fun `after the last book goes focus goes to the books' heading`() {
        render(
            EditorFixtures.ready(EditorFixtures.rows.take(1)),
            actions = log.actions.copy(onRemove = { state = EditorFixtures.ready([]) }),
        )

        runAction("Elantris", "Remove from order")
        composeRule.waitForIdle()

        composeRule.onNode(isHeading() and hasText("In this order · 0")).assertIsFocused()
    }

    @Test
    fun `after a move focus stays with the book moved`() {
        render(actions = log.actions.copy(onMoveToTop = { id -> moveHeldRow(id, toIndex = 0) }))

        runAction("The Hero of Ages", "Move to top")
        composeRule.waitForIdle()

        row("The Hero of Ages").assertIsFocused()
    }

    @Test
    fun `a move that changed nothing isn't followed when the order changes later`() {
        render(EditorFixtures.ready(EditorFixtures.manyRows(40)))

        runAction("Title 1", "Move to bottom")
        composeRule.mainClock.advanceTimeBy(2_000)
        val rows = EditorFixtures.manyRows(40)
        state = EditorFixtures.ready((rows.drop(1) + rows.first()).mapIndexed { index, row -> row.copy(number = index + 1) })
        composeRule.waitForIdle()

        // Not scrolled down after it: the top of the editor is still in view.
        nameField.assertIsDisplayed()
    }

    @Test
    fun `what was announced is taken away once spoken, so a screen reader can't land on it later`() {
        render()

        send(ReadingOrderEditorEvent.Moved("The Final Empire", 2, 12))
        val announced = isLiveRegion() and hasContentDescription("The Final Empire, position 2 of 12")
        composeRule.onNode(announced).assertExists()
        composeRule.mainClock.advanceTimeBy(5_000)
        composeRule.waitForIdle()

        composeRule.onNode(announced).assertDoesNotExist()
    }

    @Test
    fun `each move, lift and drop is announced where a screen reader can hear it`() {
        TalkBackOrder.enableAccessibility()
        render()

        send(ReadingOrderEditorEvent.Moved("The Final Empire", 2, 12))
        val region = composeRule.onNode(isLiveRegion() and hasContentDescription("The Final Empire, position 2 of 12"))
        region.assertExists()
        composeView.accessibilityNodeProvider
            .createAccessibilityNodeInfo(region.fetchSemanticsNode().id)
            .shouldNotBeNull()
        send(ReadingOrderEditorEvent.Lifted("The Final Empire", 2, 12))
        composeRule.onNodeWithContentDescription("The Final Empire, lifted. Position 2 of 12.").assertExists()
        send(ReadingOrderEditorEvent.Dropped("The Final Empire", 3, 12))
        composeRule.onNodeWithContentDescription("The Final Empire, dropped. Position 3 of 12.").assertExists()
        send(ReadingOrderEditorEvent.LiftCancelled("The Final Empire", 2, 12))
        composeRule.onNodeWithContentDescription("The Final Empire, back at position 2 of 12.").assertExists()
    }

    @Test
    fun `removing a book offers Undo, and a newer removal replaces the offer`() {
        render()

        send(ReadingOrderEditorEvent.Removed("Elantris", RemovedBookToken()))
        awaitText("Removed Elantris")
        send(ReadingOrderEditorEvent.Removed("Warbreaker", RemovedBookToken()))
        awaitText("Removed Warbreaker")
        composeRule.onNodeWithText("Removed Elantris").assertDoesNotExist()
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitForIdle()

        log.calls shouldBe ["undoRemove"]
    }

    @Test
    fun `an Undo that couldn't be saved is offered again`() {
        render()
        val token = RemovedBookToken()

        send(ReadingOrderEditorEvent.Removed("Elantris", token))
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitForIdle()
        send(ReadingOrderEditorEvent.Removed("Elantris", token))
        awaitText("Removed Elantris")
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitForIdle()

        log.calls shouldBe ["undoRemove", "undoRemove"]
    }

    @Test
    fun `a removal replaces a confirmation another screen left showing`() {
        render()
        val elsewhere = CoroutineScope(Dispatchers.Main)
        composeRule.runOnIdle {
            val _ = elsewhere.launch { snackbars.showSnackbar("Following it", duration = SnackbarDuration.Indefinite) }
        }
        awaitText("Following it")

        send(ReadingOrderEditorEvent.Removed("Elantris", RemovedBookToken()))

        awaitText("Removed Elantris")
        composeRule.onNodeWithText("Following it").assertDoesNotExist()
        elsewhere.cancel()
    }

    // ── Dragging ────────────────────────────────────────────────────────────────

    private fun handleOf(title: String): Offset {
        val bounds = row(title).fetchSemanticsNode().boundsInRoot
        return Offset(bounds.left + HANDLE_CENTRE, bounds.center.y)
    }

    private val list get() = composeRule.onNode(hasScrollToIndexAction())

    @Test
    fun `on an older server no book can be dragged, by hand or by a screen reader`() {
        render(EditorFixtures.ready().copy(editing = tooOld))

        actionLabels("Warbreaker").shouldBeEmpty()
        val from = handleOf("Warbreaker")
        val origin = list.fetchSemanticsNode().boundsInRoot.topLeft
        list.performTouchInput {
            down(from - origin)
            moveBy(Offset(0f, viewConfiguration.touchSlop + 1f))
            moveBy(Offset(0f, -200f))
            up()
        }
        composeRule.waitForIdle()

        log.calls.shouldBeEmpty()
    }

    @Test
    fun `dragging a handle lifts the row, moves it past its neighbours and drops it once`() {
        render()
        val height = row("Elantris").fetchSemanticsNode().boundsInRoot.height
        val from = handleOf("The Final Empire")
        val origin = list.fetchSemanticsNode().boundsInRoot.topLeft

        list.performTouchInput {
            down(from - origin)
            moveBy(Offset(0f, viewConfiguration.touchSlop + 1f))
            moveBy(Offset(0f, height))
        }
        composeRule.waitForIdle()
        log.calls shouldBe ["lift:fe", "to:2"]

        list.performTouchInput { up() }
        composeRule.waitForIdle()
        log.calls shouldBe ["lift:fe", "to:2", "drop"]
    }

    @Test
    fun `the lifted row stays under the finger when its slot moves`() {
        render()
        val height = row("Elantris").fetchSemanticsNode().boundsInRoot.height
        val from = handleOf("The Final Empire")
        val origin = list.fetchSemanticsNode().boundsInRoot.topLeft
        list.performTouchInput {
            down(from - origin)
            moveBy(Offset(0f, viewConfiguration.touchSlop + 1f))
            moveBy(Offset(0f, height))
        }
        composeRule.waitForIdle()
        val before = row("The Final Empire").fetchSemanticsNode().positionInRoot.y

        val byId = EditorFixtures.rows.associateBy { it.entryId }
        val ids = ["el", "woa", "fe", "hoa", "wb", "wok"]
        state =
            EditorFixtures
                .ready(ids.mapIndexed { index, id -> byId.getValue(id).copy(number = index + 1) })
                .copy(liftedEntryId = "fe")
        composeRule.waitForIdle()

        val after = row("The Final Empire").fetchSemanticsNode().positionInRoot.y
        abs(after - before) shouldBeLessThan 2f
        row("The Well of Ascension").fetchSemanticsNode().positionInRoot.y shouldBeLessThan after
        list.performTouchInput { up() }
    }

    @Test
    fun `a cancelled drag puts the row back`() {
        render()
        val from = handleOf("Elantris")
        val origin = list.fetchSemanticsNode().boundsInRoot.topLeft

        list.performTouchInput {
            down(from - origin)
            moveBy(Offset(0f, viewConfiguration.touchSlop + 20f))
            cancel()
        }
        composeRule.waitForIdle()

        log.calls.first() shouldBe "lift:el"
        log.calls.last() shouldBe "cancelLift"
    }

    @Test
    fun `a screen taken away in the middle of a drag puts the row back`() {
        render()
        val from = handleOf("Elantris")
        val origin = list.fetchSemanticsNode().boundsInRoot.topLeft
        list.performTouchInput {
            down(from - origin)
            moveBy(Offset(0f, viewConfiguration.touchSlop + 5f))
        }
        composeRule.waitForIdle()

        isOpen = false
        composeRule.waitForIdle()

        // Saving the name on the way out may come after: only that the row went back matters here.
        log.calls shouldContain "cancelLift"
        log.calls.filter { it.startsWith("drop") }.shouldBeEmpty()
    }

    @Test
    @Config(qualifiers = "w400dp-h600dp")
    fun `holding a row at the bottom edge scrolls the order under it`() {
        var furthest = 0
        render(
            EditorFixtures.ready(EditorFixtures.manyRows(40)),
            actions =
                log.actions.copy(
                    onMoveLifted = { index ->
                        furthest = maxOf(furthest, index)
                        moveHeldRow("b1", toIndex = index)
                    },
                ),
        )
        val from = handleOf("Title 1")
        val bounds = list.fetchSemanticsNode().boundsInRoot
        composeRule.mainClock.autoAdvance = false

        list.performTouchInput {
            down(from - bounds.topLeft)
            moveBy(Offset(0f, viewConfiguration.touchSlop + 1f))
            moveTo(Offset(from.x, bounds.height - 4f))
        }
        // A frame at a time: each one's changes to the order reach the list only once the main thread is idle.
        repeat(60) {
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.waitForIdle()
        }

        furthest shouldBeGreaterThan 10
        list.performTouchInput { up() }
        composeRule.mainClock.autoAdvance = true
    }

    /** Picks up The Final Empire, second in the order, and holds it. */
    private fun holdFinalEmpire() {
        val from = handleOf("The Final Empire")
        val origin = list.fetchSemanticsNode().boundsInRoot.topLeft
        list.performTouchInput {
            down(from - origin)
            moveBy(Offset(0f, viewConfiguration.touchSlop + 1f))
        }
        composeRule.waitForIdle()
        log.calls shouldBe ["lift:fe"]
    }

    @Test
    fun `a book arriving during a drag doesn't throw off where the row goes`() {
        render()
        holdFinalEmpire()

        val arrived = EditorFixtures.manyRows(1) + EditorFixtures.rows
        state = EditorFixtures.ready(arrived.mapIndexed { index, row -> row.copy(number = index + 1) })
        composeRule.waitForIdle()
        list.performTouchInput { moveBy(Offset(0f, 1f)) }
        composeRule.waitForIdle()

        // Every slot moved down one, so the row is now over Elantris, which is second.
        log.calls shouldBe ["lift:fe", "to:1"]
        list.performTouchInput { up() }
        composeRule.waitForIdle()
        log.calls.last() shouldBe "drop"
    }

    @Test
    fun `a book added and another taken away during a drag leave the row going where the finger is`() {
        render()
        holdFinalEmpire()

        // One arrives at the top, and one well below goes: the rows above the held one shift down one.
        val changed = EditorFixtures.manyRows(1) + EditorFixtures.rows.filterNot { it.entryId == "wb" }
        state = EditorFixtures.ready(changed.mapIndexed { index, row -> row.copy(number = index + 1) })
        composeRule.waitForIdle()
        list.performTouchInput { moveBy(Offset(0f, 1f)) }
        composeRule.waitForIdle()

        // The held row is third now, under the finger where Elantris, second, has come to be.
        log.calls shouldBe ["lift:fe", "to:1"]
        list.performTouchInput { up() }
        composeRule.waitForIdle()
        log.calls.last() shouldBe "drop"
    }

    @Test
    fun `a book taken away elsewhere while it is being dragged ends the drag`() {
        render()
        holdFinalEmpire()

        state = EditorFixtures.ready(EditorFixtures.rows.filterNot { it.entryId == "fe" })
        composeRule.waitForIdle()

        log.calls shouldBe ["lift:fe", "cancelLift"]
        list.performTouchInput { up() }
        composeRule.waitForIdle()
        log.calls shouldBe ["lift:fe", "cancelLift"]
    }

    // ── Deleting and closing ────────────────────────────────────────────────────

    @Test
    fun `delete is behind More options`() {
        render()

        composeRule.onNodeWithText("Delete reading order").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("More options").performClick()
        composeRule.onNodeWithText("Delete reading order").performClick()

        log.calls shouldBe ["openDelete"]
    }

    @Test
    fun `the dialog waits to say who follows the order, and the ⋮ shows it is waiting`() {
        render(EditorFixtures.ready().copy(deletion = OrderDeletionUi(OrderFollowersUi.Counting, isDeleting = false)))

        composeRule.onNodeWithText("Delete Ultimate Read Order?").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Loading...").assertExists()

        state = EditorFixtures.ready().copy(deletion = OrderDeletionUi(OrderFollowersUi.OnePerson, isDeleting = false))
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Delete Ultimate Read Order?").assertExists()
        composeRule.onNodeWithContentDescription("Loading...").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("More options").assertExists()
    }

    @Test
    fun `the dialog says who follows it, and that they'll stop`() {
        val tail = "Their books and listening progress stay as they are."
        render(EditorFixtures.ready().copy(deletion = OrderDeletionUi(OrderFollowersUi.Unknown, isDeleting = false)))
        composeRule.onNodeWithText("Delete Ultimate Read Order?").assertExists()

        [
            OrderFollowersUi.Unknown to "Anyone who follows it will stop following it. $tail",
            OrderFollowersUi.Nobody to "No one follows it. Books and listening progress stay as they are.",
            OrderFollowersUi.OnlyYou to
                "Only you follow it. You'll stop following it. Your books and listening progress stay as they are.",
            OrderFollowersUi.OnePerson to "1 person follows it. They'll stop following it. $tail",
            OrderFollowersUi.People(3, includesYou = false) to "3 people follow it. They'll stop following it. $tail",
            OrderFollowersUi.People(3, includesYou = true) to
                "3 people follow it, you included. You'll all stop following it. " +
                "Your books and listening progress stay as they are.",
        ].forEach { [followers, sentence] ->
            state = EditorFixtures.ready().copy(deletion = OrderDeletionUi(followers, isDeleting = false))
            composeRule.waitForIdle()
            composeRule.onNodeWithText(sentence).assertExists()
        }
    }

    @Test
    fun `a delete that fails closes the dialog, and the order going later is said to have gone some other way`() {
        render(EditorFixtures.ready().copy(deletion = OrderDeletionUi(OrderFollowersUi.Nobody, isDeleting = false)))
        composeRule.onNodeWithText("Delete").performClick()
        state = EditorFixtures.ready().copy(deletion = OrderDeletionUi(OrderFollowersUi.Nobody, isDeleting = true))
        composeRule.waitForIdle()

        state = EditorFixtures.ready()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Delete Ultimate Read Order?").assertDoesNotExist()

        state = ReadingOrderEditorUiState.Gone
        composeRule.waitForIdle()
        gone shouldBe [null]
    }

    @Test
    fun `while the order is being deleted the dialog's buttons are off`() {
        render(EditorFixtures.ready().copy(deletion = OrderDeletionUi(OrderFollowersUi.Nobody, isDeleting = false)))
        composeRule.onNodeWithText("Delete").performClick()
        composeRule.waitForIdle()
        log.calls shouldBe ["confirmDelete"]

        state = EditorFixtures.ready().copy(deletion = OrderDeletionUi(OrderFollowersUi.Nobody, isDeleting = true))
        composeRule.waitForIdle()

        composeRule.onNode(hasText("Deleting…") and isNotEnabled()).assertExists()
        composeRule.onNode(hasText("Cancel") and isNotEnabled()).assertExists()
    }

    @Test
    fun `once deleted the editor closes, once, naming the order`() {
        render(EditorFixtures.ready().copy(deletion = OrderDeletionUi(OrderFollowersUi.Nobody, isDeleting = false)))
        composeRule.onNodeWithText("Delete").performClick()

        state = ReadingOrderEditorUiState.Gone
        send(ReadingOrderEditorEvent.Deleted("Ultimate Read Order"))

        gone shouldBe ["Ultimate Read Order"]
        composeRule.onNodeWithText("Delete Ultimate Read Order?").assertDoesNotExist()
    }

    @Test
    fun `an order deleted elsewhere closes the editor without a word`() {
        render()

        state = ReadingOrderEditorUiState.Gone
        composeRule.waitForIdle()

        gone shouldBe [null]
    }

    // ── Errors ──────────────────────────────────────────────────────────────────

    private fun renderWithErrors(initial: ReadingOrderEditorUiState = EditorFixtures.ready()): ErrorBus {
        val bus = ErrorBus()
        render(initial, errors = bus)
        return bus
    }

    /** The error has reached the screen: shown, or held until what covers the snackbar closes. */
    private fun errorArrives() = composeRule.waitForIdle()

    @Test
    fun `an error arriving over the list of books leaves the list open`() {
        val bus = renderWithErrors()
        composeRule.onNodeWithText("Add books").performClick()
        composeRule.onNode(isHeading() and hasText("Add books")).assertExists()

        bus.emit(TransportError.NetworkUnavailable())
        errorArrives()

        composeRule.onNode(isHeading() and hasText("Add books")).assertExists()
        log.calls shouldBe []
    }

    @Test
    fun `an error arriving over the delete dialog leaves it open`() {
        val bus =
            renderWithErrors(
                EditorFixtures.ready().copy(deletion = OrderDeletionUi(OrderFollowersUi.Nobody, isDeleting = false)),
            )

        bus.emit(TransportError.NetworkUnavailable())
        errorArrives()

        composeRule.onNodeWithText("Delete Ultimate Read Order?").assertExists()
        log.calls shouldBe []
    }

    // ── Layout ──────────────────────────────────────────────────────────────────

    @Test
    fun `every control is a full-size target`() {
        render()

        [
            composeRule.onNodeWithContentDescription("Back"),
            composeRule.onNodeWithContentDescription("More options"),
            composeRule.onNodeWithContentDescription("Options for Elantris"),
            composeRule.onNodeWithText("Add books"),
        ].forEach { it.assertTouchTargetAtLeast() }
    }

    @Test
    @Config(qualifiers = "w320dp-h3000dp")
    fun `at the largest font on a narrow phone nothing is cut short`() {
        render(fontScale = 2f)

        [
            "In this order · 6", "Add books", "The Well of Ascension", "Mistborn Era 1 · Book 2", "Cosmere",
        ].forEach { composeRule.onNodeWithText(it, useUnmergedTree = true).assertNotClipped() }
        composeRule.onNodeWithContentDescription("Options for Elantris").assertTouchTargetAtLeast()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp")
    fun `a wide window puts the order's name beside its books`() {
        render()

        val name = nameField.getUnclippedBoundsInRoot()
        val book = row("Elantris").getUnclippedBoundsInRoot()
        name.right shouldBeLessThan book.left
        book.right shouldBeGreaterThan 1000.dp
    }

    // ── Adding books ────────────────────────────────────────────────────────────

    @Test
    fun `closing the list without adding forgets what was chosen`() {
        render()

        composeRule.onNodeWithText("Add books").performClick()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()

        log.calls shouldBe ["clearPicker"]
        composeRule.onNode(isHeading() and hasText("Add books")).assertDoesNotExist()
    }

    @Test
    fun `once the books are in, the list closes and says how many`() {
        render()
        composeRule.onNodeWithText("Add books").performClick()
        composeRule.onNodeWithText("Add 1 book").performClick()
        log.calls shouldBe ["add"]

        send(ReadingOrderEditorEvent.BooksAdded(3))

        awaitText("Added 3 books")
        composeRule.onNode(isHeading() and hasText("Add books")).assertDoesNotExist()
        log.calls shouldBe ["add"]
    }

    @Test
    fun `when every chosen book was in already the list closes and nothing is said`() {
        render()
        composeRule.onNodeWithText("Add books").performClick()

        send(ReadingOrderEditorEvent.BooksAdded(0))

        composeRule.onNode(isHeading() and hasText("Add books")).assertDoesNotExist()
        composeRule.onNodeWithText("Added", substring = true).assertDoesNotExist()
        snackbars.currentSnackbarData shouldBe null
    }

    private companion object {
        /** The middle of a 48 dp handle at the test screen's density of 1. */
        const val HANDLE_CENTRE = 24f
    }
}
