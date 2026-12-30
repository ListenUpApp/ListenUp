package com.calypsan.listenup.client.features.serversupport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.client.design.components.LocalNowPlayingInsets
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.image.decodePhotosWithBitmapFactory
import com.calypsan.listenup.client.design.image.pngFile
import com.calypsan.listenup.client.design.image.restoreCoil
import com.calypsan.listenup.client.design.image.startKoinForContributorPhotos
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.features.readingorder.ActionLog
import com.calypsan.listenup.client.features.readingorder.EditorFixtures
import com.calypsan.listenup.client.features.readingorder.ReadingOrderEditor
import com.calypsan.listenup.client.features.seriesdetail.Cosmere
import com.calypsan.listenup.client.features.seriesdetail.CosmereOrders
import com.calypsan.listenup.client.features.seriesdetail.SeriesDetailContent
import com.calypsan.listenup.client.features.shell.components.AppMessages
import com.calypsan.listenup.client.features.shell.components.SyncDetailsDropdown
import com.calypsan.listenup.client.presentation.readingorder.AddBooksUiState
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.client.presentation.readingorder.ReadingOrderEditorUiState
import com.calypsan.listenup.client.presentation.seriesdetail.BookPlaceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesBookSection
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderGroupUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesSectionKind
import com.calypsan.listenup.client.presentation.sync.PendingOperationUi
import com.calypsan.listenup.client.presentation.sync.SyncIndicatorUiState
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.core.error.ErrorBus
import java.io.File
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val REASON = "Needs ListenUp server 0.9.21 or newer"
private const val NEW_ORDER = "New reading order"

/**
 * [ServerSupportSnapshotExportTest] for reading orders and for what the app says once a server turned something down:
 * each on an older server and on a new one, light and dark.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w390dp-h844dp-xhdpi")
@RunWith(ParameterizedRobolectricTestRunner::class)
class ReadingOrderSupportExportTest(
    private val isDark: Boolean,
) {
    @get:Rule
    val composeRule = createComposeRule()

    private val dir = System.getenv("LU_SERVER_SUPPORT_DIR")
    private val tooOld = needs("0.9.21", runs = "0.9.10")

    @Before
    fun onlyWhenAsked() {
        assumeTrue("Set LU_SERVER_SUPPORT_DIR to export the options an older server can't do", !dir.isNullOrBlank())
        startKoinForContributorPhotos(pngFile().absolutePath)
        decodePhotosWithBitmapFactory()
    }

    @After
    fun stopKoinAfterPhotos() {
        stopKoin()
        restoreCoil()
    }

    @Test
    fun plusOld() = series("12-series-plus-old", oz, tooOld)

    @Test
    fun plusOldLargest() = series("12-series-plus-old-largest", oz, tooOld, fontScale = 2f)

    @Test
    fun plusNew() = series("12-series-plus-new", oz, FeatureAvailability.Available)

    @Test
    fun plusExplained() =
        series("12-series-plus-old-explained", oz, tooOld) {
            composeRule.onNodeWithContentDescription(NEW_ORDER).performClick()
        }

    @Test
    fun plusExplainedToAdmin() =
        series("12-series-plus-old-explained-admin", oz, tooOld.copy(isAdmin = true)) {
            composeRule.onNodeWithContentDescription(NEW_ORDER).performClick()
        }

    @Test
    fun sheetOld() = series("12-series-sheet-old", ozWithOrders, tooOld) { openSheet() }

    @Test
    fun sheetNew() = series("12-series-sheet-new", ozWithOrders, FeatureAvailability.Available) { openSheet() }

    @Test
    fun sheetExplained() =
        series("12-series-sheet-old-explained", ozWithOrders, tooOld) {
            openSheet()
            composeRule.onNodeWithText(NEW_ORDER).performClick()
        }

    @Test
    fun editorOld() = editor("13-reading-order-old", tooOld)

    @Test
    fun editorNew() = editor("13-reading-order-new", FeatureAvailability.Available)

    @Test
    fun editorExplained() = editor("13-reading-order-old-explained", tooOld) { composeRule.onNodeWithText("Add books").performClick() }

    @Test
    fun menuOld() = editor("13-reading-order-menu-old", tooOld) { openMenu() }

    @Test
    fun menuNew() = editor("13-reading-order-menu-new", FeatureAvailability.Available) { openMenu() }

    @Test
    fun menuExplained() =
        editor("13-reading-order-menu-old-explained", tooOld) {
            openMenu()
            composeRule.onAllNodesWithText(REASON).onLast().performClick()
        }

    @Test
    fun generalMessage() {
        val errors = ErrorBus()
        composeRule.showForPicture(isDark) {
            Box {
                SeriesPage(oz.copy(makingOrders = tooOld))
                AppMessages(SnackbarHostState(), onReconnect = {}, Modifier.align(Alignment.BottomCenter), errors)
            }
        }
        composeRule.waitForIdle()
        val message = TransportError.ServerTooOld()
        errors.emit(message)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText(message.message)).fetchSemanticsNodes().isNotEmpty()
        }
        save("14-server-too-old-message")
    }

    @Test
    fun syncRefused() {
        val refused =
            PendingOperationUi("op", "Syncing changes", isFailed = true, error = TransportError.ServerTooOld().message)
        syncDetails("15-sync-sheet-old", SyncIndicatorUiState(failedOperations = [refused]))
    }

    @Test
    fun syncNew() = syncDetails("15-sync-sheet-new", SyncIndicatorUiState())

    private fun openSheet() = composeRule.onNodeWithContentDescription("All reading orders").performClick()

    private fun openMenu() = composeRule.onNodeWithContentDescription("Options for Ozma of Oz").performClick()

    private fun series(
        name: String,
        page: SeriesDetailUiState.Ready,
        makingOrders: FeatureAvailability,
        fontScale: Float = 1f,
        then: () -> Unit = {},
    ) {
        composeRule.showForPicture(isDark) {
            AtFontScale(fontScale) { SeriesPage(page.copy(makingOrders = makingOrders)) }
        }
        if (fontScale > 1f) composeRule.onNodeWithText(REASON).performScrollTo()
        then()
        save(name)
    }

    private fun editor(
        name: String,
        editing: FeatureAvailability,
        then: () -> Unit = {},
    ) {
        composeRule.showForPicture(isDark) {
            CompositionLocalProvider(
                LocalSnackbarHostState provides SnackbarHostState(),
                LocalNowPlayingInsets provides WindowInsets(bottom = 0.dp),
            ) {
                ReadingOrderEditor(
                    state = ozOrder.copy(editing = editing),
                    addBooks = MutableStateFlow<AddBooksUiState>(EditorFixtures.addBooks),
                    chooser = PartChooserUiState.Closed,
                    events = emptyFlow(),
                    partsAdded = emptyFlow(),
                    actions = ActionLog().actions,
                    onBack = {},
                    onGone = {},
                )
            }
        }
        then()
        save(name)
    }

    private fun syncDetails(
        name: String,
        state: SyncIndicatorUiState,
    ) {
        composeRule.showForPicture(isDark) {
            Box(Modifier.fillMaxSize().padding(top = 56.dp, end = 16.dp), contentAlignment = Alignment.TopEnd) {
                Box {
                    SyncDetailsDropdown(
                        expanded = true,
                        state = state.copy(lastSyncedAtMs = System.currentTimeMillis()),
                        onRetryOperation = {},
                        onDismissOperation = {},
                        onRetryAll = {},
                        onDismissAll = {},
                        onDismiss = {},
                    )
                }
            }
        }
        save(name)
    }

    private fun save(name: String) = composeRule.savePicture(File(dir, "$name${if (isDark) "-dark" else ""}.png"))

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "dark={0}")
        fun looks(): List<Array<Any>> = [arrayOf(false), arrayOf(true)]
    }
}

@Composable
private fun SeriesPage(state: SeriesDetailUiState.Ready) = SeriesDetailContent(state, {}, {}, {}, {}, {}, {})

private val ozBooks =
    [
        Cosmere.book("oz1", "The Wonderful Wizard of Oz", "oz", 1.0),
        Cosmere.book("oz2", "The Marvelous Land of Oz", "oz", 2.0),
        Cosmere.book("oz3", "Ozma of Oz", "oz", 3.0),
        Cosmere.book("oz4", "The Road to Oz", "oz", 5.0),
    ]

/** A series whose reader may make reading orders, before anyone has. */
private val oz =
    SeriesDetailUiState.Ready(
        seriesId = "oz",
        seriesName = "Oz",
        seriesDescription = null,
        seriesAuthors = [],
        seriesNarrator = null,
        coverPath = null,
        featuredBookId = null,
        totalDuration = 19.hours,
        books = ozBooks,
        bookProgress = emptyMap(),
        finishedBookIds = emptySet(),
        resumeTarget = ozBooks.first().id,
        bookSections =
            [
                SeriesBookSection(
                    key = "own:oz",
                    seriesId = "oz",
                    title = "Oz",
                    kind = SeriesSectionKind.OWN_BOOKS,
                    path = ["Oz"],
                    depth = 1,
                    books = ozBooks,
                    bookCount = ozBooks.size,
                    finishedCount = 0,
                    isCollapsed = false,
                ),
            ],
        canMakeOrders = true,
    )

private val ozWithOrders =
    oz.copy(
        order =
            SeriesOrderUi(
                groups =
                    [
                        SeriesOrderGroupUi(
                            seriesId = "oz",
                            seriesName = "Oz",
                            isOwn = true,
                            options =
                                [
                                    CosmereOrders.option("tour", "The grand tour", maker = "Ines", booksHere = 4, total = 4),
                                    CosmereOrders.option("ozma", "Ozma first", maker = "Tobias", booksHere = 3, total = 4),
                                ],
                        ),
                    ],
            ),
    )

private val ozOrder: ReadingOrderEditorUiState.Ready =
    EditorFixtures
        .ready(
            ozBooks.mapIndexed { index, book ->
                val sequence =
                    book.series
                        .first()
                        .sequence
                        ?.run { toInt().toString() }
                CosmereOrders.row(index + 1, book, BookPlaceUi("Oz", isAlsoIn = false, sequence = sequence))
            },
        ).copy(name = "The grand tour", seriesName = "Oz", hasSubSeries = false)
