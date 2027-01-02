package com.calypsan.listenup.client.features.readingorder

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.LocalNowPlayingInsets
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.domain.model.BookContributor
import com.calypsan.listenup.client.domain.model.BookPart
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.ShownChapters
import com.calypsan.listenup.client.features.readingorder.components.AddBooksSheet
import com.calypsan.listenup.client.features.readingorder.partchooser.PartChooserPage
import com.calypsan.listenup.client.features.seriesdetail.Cosmere
import com.calypsan.listenup.client.features.seriesdetail.CosmereOrders
import com.calypsan.listenup.client.features.seriesdetail.SeriesDetailContent
import com.calypsan.listenup.client.features.serversupport.savePicture
import com.calypsan.listenup.client.features.serversupport.showForPicture
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.AddableBookUi
import com.calypsan.listenup.client.presentation.readingorder.PartChooserPurpose
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.PartOverlapUi
import com.calypsan.listenup.client.presentation.readingorder.PartPlayOffer
import com.calypsan.listenup.client.presentation.readingorder.PartSheetUiState
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.client.presentation.readingorder.RestOfLibraryUi
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.EntryProgressUi
import com.calypsan.listenup.client.presentation.seriesdetail.ResumeOrderUi
import com.calypsan.listenup.client.testing.AtFontScale
import java.io.File
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the stories in reading orders to PNGs, so they can be looked at: choosing them, the order that holds them, its
 * series page and a story's sheet. Off unless LU_SNAPSHOT_DIR names a directory, so it never runs in CI.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
@RunWith(RobolectricTestRunner::class)
class StoriesSnapshotExportTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val dir = System.getenv("LU_SNAPSHOT_DIR")
    private val olderServer = FeatureAvailability.NeedsNewerServer("0.9.22", "0.9.20", isAdmin = true)

    @Before
    fun onlyWhenAsked() {
        assumeTrue("Set LU_SNAPSHOT_DIR to export the stories in reading orders", !dir.isNullOrBlank())
    }

    private fun export(
        name: String,
        isDark: Boolean = false,
        fontScale: Float = 1f,
        then: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        if (fontScale != 1f) RuntimeEnvironment.setFontScale(fontScale)
        composeRule.showForPicture(isDark) {
            CompositionLocalProvider(
                LocalSnackbarHostState provides SnackbarHostState(),
                LocalNowPlayingInsets provides WindowInsets(bottom = 0.dp),
            ) { AtFontScale(fontScale, content) }
        }
        then()
        composeRule.savePicture(File(dir, "$name.png"))
    }

    // ── Choosing ────────────────────────────────────────────────────────────────

    private fun chooser(
        name: String,
        state: PartChooserUiState,
        isDark: Boolean = false,
        fontScale: Float = 1f,
        then: () -> Unit = {},
    ) = export(name, isDark, fontScale, then) { PartChooserPage(state = state, onEvent = {}) }

    private fun scrollTo(index: Int) {
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(index)
    }

    private val chosen = ChooserFixtures.chapters(first = 11, last = 20)

    @Test
    fun chooserFirst() = chooser("chooser-1-first-phone", ChooserFixtures.chapters())

    @Test
    fun chooserLast() = chooser("chooser-2-last-phone", ChooserFixtures.chapters(first = 11))

    @Test
    fun chooserBoth() = chooser("chooser-3-both-phone", chosen, then = { scrollTo(8) })

    @Test
    fun chooserBothDark() = chooser("chooser-3-both-phone-dark", chosen, isDark = true)

    @Test
    fun chooserOverlap() =
        chooser("chooser-4-overlap-phone", chosen.copy(overlaps = [PartOverlapUi("The Quiet Lighthouse", ShownChapters(20, 20))]))

    @Test
    fun chooserSearch() = chooser("chooser-5-search-phone", ChooserFixtures.chapters(first = 11, query = "Chapter 3"), then = {})

    @Test
    fun chooserLargeText() = chooser("chooser-3-both-phone-large-text", chosen, fontScale = 2f, then = { scrollTo(0) })

    @Test
    fun chooserLargeTextList() = chooser("chooser-3-both-phone-large-text-list", chosen, fontScale = 2f)

    @Test
    @Config(qualifiers = TABLET)
    fun chooserTablet() = chooser("chooser-3-both-tablet", chosen)

    @Test
    @Config(qualifiers = TABLET)
    fun chooserTabletDark() = chooser("chooser-3-both-tablet-dark", chosen, isDark = true)

    @Test
    @Config(qualifiers = "w844dp-h390dp-land-xhdpi")
    fun chooserLandscape() = chooser("chooser-3-both-phone-on-its-side", chosen)

    @Test
    fun stories() = chooser("chooser-6-stories-phone", ChooserFixtures.stories())

    @Test
    fun storiesDark() = chooser("chooser-6-stories-phone-dark", ChooserFixtures.stories(), isDark = true)

    @Test
    fun storiesLargeText() = chooser("chooser-6-stories-phone-large-text", ChooserFixtures.stories(), fontScale = 2f)

    @Test
    @Config(qualifiers = TABLET)
    fun storiesTablet() = chooser("chooser-6-stories-tablet", ChooserFixtures.stories())

    @Test
    fun storiesToUse() =
        chooser(
            "chooser-7-stories-to-use-phone",
            ChooserFixtures.stories(chosen = [0, 1], purpose = PartChooserPurpose.Use, bookLeaves = null),
        )

    // ── The order and the books to add ──────────────────────────────────────────

    private val lanterns = Cosmere.book("lanterns", ChooserFixtures.BOOK, "other", null)

    private fun place(sequence: Int) = BookPlaceUi("The Marsh Quartet", isAlsoIn = false, sequence = "$sequence")

    private val rows =
        [
            CosmereOrders.row(1, Cosmere.book("m1", "Saltmarsh", "marsh", 1.0), place(1)),
            CosmereOrders.story(2, "The Ferryman's Bell", lanterns, ShownChapters(1, 10)),
            CosmereOrders.row(3, Cosmere.book("m2", "Low Water", "marsh", 2.0), place(2)),
            CosmereOrders.story(4, "Salt and Ivory", lanterns, ShownChapters(11, 20)),
            CosmereOrders.story(5, "A Map of Small Hours", lanterns, ShownChapters(31, 40), hasLostChapters = true),
            CosmereOrders.row(6, Cosmere.book("wt", "Winter Tales", "other", null), place(3)).copy(note = EntryNote.OutsideThisSeries),
            CosmereOrders.row(7, Cosmere.book("m3", "The Reed Cutter", "marsh", 3.0), place(3)),
            CosmereOrders.story(8, ChooserFixtures.BOOK, lanterns, ShownChapters(21, 30)),
        ]

    private fun editor(
        name: String,
        isDark: Boolean = false,
        fontScale: Float = 1f,
        then: () -> Unit = {},
        change: ReadingOrderEditorUiState.Ready.() -> ReadingOrderEditorUiState.Ready = { this },
    ) = export(name, isDark, fontScale, then) {
        ReadingOrderEditor(
            state =
                EditorFixtures
                    .ready(rows)
                    .copy(name = "Tide by tide", seriesName = "The Marsh Quartet", dividableBooks = rows.map { it.book.id }.toSet())
                    .change(),
            addBooks = MutableStateFlow<AddBooksUiState>(EditorFixtures.addBooks),
            chooser = PartChooserUiState.Closed,
            events = emptyFlow(),
            partsAdded = emptyFlow(),
            actions = ActionLog().actions,
            onBack = {},
            onGone = {},
        )
    }

    private fun openMenu(title: String) {
        composeRule.onNodeWithContentDescription("Options for $title").performClick()
    }

    @Test
    fun editorRows() = editor("editor-1-rows-phone")

    @Test
    fun editorRowsDark() = editor("editor-1-rows-phone-dark", isDark = true)

    @Test
    fun editorRowsLargeText() = editor("editor-1-rows-phone-large-text", fontScale = 2f, then = { scrollTo(3) })

    @Test
    @Config(qualifiers = TABLET)
    fun editorRowsTablet() = editor("editor-1-rows-tablet")

    @Test
    fun editorBookMenu() = editor("editor-2-book-menu-phone", then = { openMenu("Low Water") })

    @Test
    fun editorStoryMenu() = editor("editor-3-story-menu-phone", then = { openMenu("Salt and Ivory") })

    @Test
    fun editorOlderServer() = editor("editor-4-older-server-phone", then = { openMenu("Low Water") }) { copy(partsSupport = olderServer) }

    private val guest =
        AddableBookUi(
            book = lanterns.copy(authors = [BookContributor("ic", "Ines Calloway")]),
            sequence = null,
            numberInOrder = null,
            isSelected = true,
            hasParts = true,
        )

    private fun addBooks(
        name: String,
        state: AddBooksUiState,
        isDark: Boolean = false,
        fontScale: Float = 1f,
    ) = export(name, isDark, fontScale) { AddBooksSheet(state = state, actions = ActionLog().actions, onDismiss = {}) }

    private fun searching(
        rest: RestOfLibraryUi,
        selectedCount: Int,
        selectedParts: Int = 0,
    ) = AddBooksUiState.Ready(
        seriesName = "The Marsh Quartet",
        query = "lanterns",
        groups = [],
        selectedCount = selectedCount,
        selectedParts = selectedParts,
        restOfLibrary = rest,
    )

    private val chosenParts =
        searching(
            RestOfLibraryUi(FeatureAvailability.Available, [guest.copy(partNames = ["The Ferryman's Bell", "Salt and Ivory"])]),
            selectedCount = 2,
            selectedParts = 2,
        )

    @Test
    fun addGuest() = addBooks("add-1-guest-phone", searching(RestOfLibraryUi(FeatureAvailability.Available, [guest]), selectedCount = 1))

    @Test
    fun addParts() = addBooks("add-2-parts-phone", chosenParts)

    @Test
    fun addPartsDark() = addBooks("add-2-parts-phone-dark", chosenParts, isDark = true)

    @Test
    fun addPartsLargeText() = addBooks("add-2-parts-phone-large-text", chosenParts, fontScale = 2f)

    @Test
    @Config(qualifiers = TABLET)
    fun addPartsTablet() = addBooks("add-2-parts-tablet", chosenParts)

    @Test
    fun addOlderServer() {
        val group = EditorFixtures.addBooks.groups.first()
        val ticked = group.books.last().copy(hasParts = true)
        addBooks(
            "add-3-older-server-phone",
            EditorFixtures.addBooks.copy(
                seriesName = "The Marsh Quartet",
                groups = [group.copy(path = [], books = [ticked])],
                partsSupport = olderServer,
                restOfLibrary = RestOfLibraryUi(olderServer, []),
            ),
        )
    }

    // ── The series page and a story's sheet ─────────────────────────────────────

    private fun seriesPage(
        name: String,
        isDark: Boolean = false,
        fontScale: Float = 1f,
        then: () -> Unit = {},
    ) {
        val numbered = CosmereOrders.withList { copy(name = "Tide by tide", rows = this@StoriesSnapshotExportTest.rows, total = 8) }
        val finished = ["entry-1", "entry-2", "entry-3"].associateWith { EntryProgressUi.Finished }
        val page =
            numbered.copy(
                seriesName = "The Marsh Quartet",
                entryProgress = finished + ("entry-4" to EntryProgressUi.InProgress(39, 0.39f, 230.minutes.inWholeMilliseconds)),
                resumeTarget = lanterns.id,
                resumeBook =
                    numbered.resumeBook?.copy(
                        bookId = "lanterns",
                        title = "Salt and Ivory",
                        order = ResumeOrderUi("Tide by tide", 4, total = 8),
                        part = BookPart("entry-4", "Salt and Ivory"),
                    ),
            )
        export(name, isDark, fontScale, then) { SeriesDetailContent(page, {}, {}, {}, {}, {}, {}) }
    }

    @Test
    fun series() = seriesPage("series-1-phone")

    @Test
    fun seriesFurther() = seriesPage("series-2-further-phone", then = { scrollTo(8) })

    @Test
    fun seriesFurtherDark() = seriesPage("series-2-further-phone-dark", isDark = true, then = { scrollTo(8) })

    @Test
    fun seriesFurtherLargeText() = seriesPage("series-2-further-phone-large-text", fontScale = 2f, then = { scrollTo(8) })

    @Test
    @Config(qualifiers = TABLET)
    fun seriesTablet() = seriesPage("series-1-tablet")

    private fun sheet(
        name: String,
        state: PartSheetUiState,
        isDark: Boolean = false,
        fontScale: Float = 1f,
    ) = export(name, isDark, fontScale) {
        PartSheet(state = state, book = lanterns, actions = PartSheetActions({}, {}, {}, {}, {}))
    }

    @Test
    fun sheetUnstarted() = sheet("sheet-1-not-started-phone", PartSheetFixtures.notStarted)

    @Test
    fun sheetFinished() = sheet("sheet-2-finished-phone", PartSheetFixtures.finished)

    @Test
    fun sheetFinishedDark() = sheet("sheet-2-finished-phone-dark", PartSheetFixtures.finished, isDark = true)

    @Test
    fun sheetFinishedLargeText() = sheet("sheet-2-finished-phone-large-text", PartSheetFixtures.finished, fontScale = 2f)

    @Test
    @Config(qualifiers = TABLET)
    fun sheetTablet() = sheet("sheet-2-finished-tablet", PartSheetFixtures.finished)

    @Test
    fun sheetStartOver() = sheet("sheet-3-start-over-phone", PartSheetFixtures.finished.copy(play = PartPlayOffer.ContinueOrStartOver))

    @Test
    fun sheetOlderServer() = sheet("sheet-4-older-server-phone", PartSheetFixtures.notStarted.copy(marking = olderServer))
}

private const val PHONE = "w390dp-h844dp-xhdpi"
private const val TABLET = "w1000dp-h700dp-xhdpi"
