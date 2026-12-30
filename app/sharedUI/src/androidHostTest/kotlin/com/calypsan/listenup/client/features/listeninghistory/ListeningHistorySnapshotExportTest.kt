package com.calypsan.listenup.client.features.listeninghistory

import com.calypsan.listenup.client.testing.noPicturesModule
import com.calypsan.listenup.client.features.nowplaying.samplePlayerProgress
import com.calypsan.listenup.client.features.nowplaying.loadedPlayerState
import com.calypsan.listenup.client.features.nowplaying.NowPlayingBar
import com.calypsan.listenup.client.features.bookedit.bookEditViewModel
import com.calypsan.listenup.client.features.bookedit.BookEditScreen
import com.calypsan.listenup.client.design.components.StandingOfferArea
import com.calypsan.listenup.client.design.components.LocalStandingOffer
import com.calypsan.listenup.client.design.components.LocalNowPlayingInsets
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.WindowInsets
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.readers.BookReaders
import com.calypsan.listenup.client.domain.repository.BookReadersRepository
import com.calypsan.listenup.client.features.bookdetail.BookDetailContent
import com.calypsan.listenup.client.features.bookdetail.bookPageModule
import com.calypsan.listenup.client.features.bookdetail.bookPageState
import com.calypsan.listenup.client.features.bookdetail.noActions
import com.calypsan.listenup.client.features.home.HomeStatsCard
import com.calypsan.listenup.client.features.home.weekWithStreak
import com.calypsan.listenup.client.features.profile.ProfileContent
import com.calypsan.listenup.client.features.profile.WideProfileContent
import com.calypsan.listenup.client.features.profile.noPhotosModule
import com.calypsan.listenup.client.features.profile.profileOf
import com.calypsan.listenup.client.domain.history.ListeningTotals
import com.calypsan.listenup.client.presentation.history.ListeningHistoryUiState
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.client.testing.UnderStatusBar
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import androidx.lifecycle.viewmodel.compose.viewModel
import com.calypsan.listenup.client.design.components.StandingOffer
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.core.module.Module
import org.koin.dsl.koinConfiguration
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

private const val WIDE = "en-rGB-w1280dp-h900dp-mdpi"
private const val TALL = "en-rGB-w390dp-h1240dp-xhdpi"

/**
 * Renders the listening history and its three ways in to PNGs, so they can be looked at. Off unless LU_SNAPSHOT_DIR
 * names a directory, so it never runs in CI.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rGB-w390dp-h844dp-xhdpi")
@RunWith(RobolectricTestRunner::class)
class ListeningHistorySnapshotExportTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val dir = System.getenv("LU_SNAPSHOT_DIR")

    @Before
    fun onlyWhenAsked() {
        assumeTrue("Set LU_SNAPSHOT_DIR to export the listening history", !dir.isNullOrBlank())
        stopKoin()
        useTwelveHourClock()
    }

    @After
    fun stopGlobalKoin() {
        stopKoin()
    }

    @Test
    fun week() = export("Week", ready())

    @Test
    fun weekDark() = export("WeekDark", ready(), isDark = true)

    @Test
    fun detail() = export("Detail", ready(opened = tuesdayDetail))

    @Test
    fun detailDark() = export("DetailDark", ready(opened = tuesdayDetail), isDark = true)

    @Test
    fun busy() = export("Busy", ready(oddDays.take(1)))

    @Test
    fun busyOpen() =
        export("BusyOpen", ready(oddDays.take(1))) {
            composeRule.onNodeWithText("3 brief plays").performClick()
        }

    @Test
    fun odd() = export("RemovedDevicesImported", ready(oddDays.drop(1)))

    @Test
    fun held() = export("Held", ready(oddDays, opened = heldDetail))

    @Test
    fun long() =
        export("Long", ready(manyDays(120), openDay = "2026-11-28")) {
            composeRule.mainClock.autoAdvance = false
            composeRule.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp(endY = centerY) }
            composeRule.mainClock.advanceTimeBy(WHILE_THUMB_SHOWS_MS)
        }

    @Test
    fun bookList() =
        export(
            "BookList",
            ready(
                week
                    .map { day ->
                        day.copy(sittings = day.sittings.filter { it.book == longOrbit })
                    }.filter { it.sittings.isNotEmpty() },
            ),
            isOneBook = true,
        )

    @Test
    fun empty() = export("Empty", ListeningHistoryUiState.Empty)

    @Test
    fun loading() = export("Loading", ListeningHistoryUiState.Loading)

    @Test
    fun error() = export("Error", ListeningHistoryUiState.Error)

    @Test
    @Config(qualifiers = TALL)
    fun large() = export("Large", ready(), fontScale = 2f)

    @Test
    @Config(qualifiers = TALL)
    fun largeDetail() = export("LargeDetail", ready(opened = tuesdayDetail), fontScale = 2f)

    @Test
    @Config(qualifiers = WIDE)
    fun wide() = export("Wide", ready(opened = tuesdayDetail))

    @Test
    @Config(qualifiers = WIDE)
    fun wideDark() = export("WideDark", ready(opened = tuesdayDetail), isDark = true)

    @Test
    fun jump() = exportWithOffer("Jump") { History(ready(), isOneBook = false) }

    @Test
    fun jumpOverEditBook() = exportWithOffer("JumpEditBook") { EditBook() }

    @Test
    fun jumpOverEditBookLarge() = exportWithOffer("JumpEditBookLarge", fontScale = 2f) { EditBook() }

    @Test
    fun home() = exportHome("Home")

    @Test
    fun homeDark() = exportHome("HomeDark", isDark = true)

    @Test
    @Config(qualifiers = TALL)
    fun homeLarge() = exportHome("LargeHome", fontScale = 2f)

    @Test
    fun profile() =
        exportWithKoin("Profile", noPhotosModule()) {
            ProfileContent(profileOf(isOwn = true), {}, {}, {}, {}, {}, {})
        }

    @Test
    @Config(qualifiers = WIDE)
    fun profileWide() =
        exportWithKoin("ProfileWide", noPhotosModule()) {
            WideProfileContent(profileOf(isOwn = true), {}, {}, {}, {}, {}, {})
        }

    @Test
    fun book() = exportBook("Book")

    @Test
    fun bookDark() = exportBook("BookDark", isDark = true)

    @Test
    @Config(qualifiers = WIDE)
    fun bookWide() = exportBook("BookWide")

    private fun exportBook(
        name: String,
        isDark: Boolean = false,
    ) {
        val readers =
            mock<BookReadersRepository>(MockMode.autoUnit) {
                every { observeReadersFor(any()) } returns flowOf(BookReaders(readers = []))
            }
        exportWithKoin(name, bookPageModule(readers), isDark) {
            CompositionLocalProvider(LocalSnackbarHostState provides SnackbarHostState()) {
                BookDetailContent(
                    bookId = "b1",
                    state = bookPageState(),
                    actions = noActions(),
                    listeningRow = { modifier ->
                        YourListeningRow(ListeningTotals(14, (7 * 60 + 55) * 60_000L), onClick = {}, modifier = modifier)
                    },
                )
            }
        }
    }

    private fun exportWithKoin(
        name: String,
        module: Module,
        isDark: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        composeRule.setContent {
            KoinApplication(configuration = koinConfiguration { modules(module) }) { Page(isDark, content = content) }
        }
        save(name)
    }

    /** [page] over the mini player, with the offer of Undo that a jump leaves standing. */
    private fun exportWithOffer(
        name: String,
        fontScale: Float = 1f,
        page: @Composable () -> Unit,
    ) {
        composeRule.setContent {
            KoinApplication(configuration = koinConfiguration { modules(noPicturesModule()) }) {
                Page(isDark = false, fontScale = fontScale) {
                    val standing = viewModel { StandingOffer() }
                    LaunchedEffect(standing) {
                        standing.offerJumpUndo(
                            message = { "Playing from ${placeMessage(place(14, "0:31"))}" },
                            messages = SnackbarHostState(),
                            awaitPlaying = { true },
                            canUndo = { true },
                            awaitSpent = { awaitCancellation() },
                            letGo = {},
                            undo = {},
                        )
                    }
                    var barHeight by remember { mutableStateOf(0.dp) }
                    CompositionLocalProvider(
                        LocalStandingOffer provides standing,
                        LocalSnackbarHostState provides remember { SnackbarHostState() },
                        LocalNowPlayingInsets provides WindowInsets(bottom = barHeight),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            StandingOfferArea(isShellUp = false, isAllowed = true, screens = page)
                            val density = LocalDensity.current
                            MiniPlayer(
                                Modifier.align(Alignment.BottomCenter).onSizeChanged {
                                    barHeight = with(density) { it.height.toDp() }
                                },
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        save(name)
    }

    @Composable
    private fun EditBook() = BookEditScreen(bookId = "b1", onBackClick = {}, viewModel = viewModel { bookEditViewModel() })

    @Composable
    private fun MiniPlayer(modifier: Modifier) =
        NowPlayingBar(
            state = loadedPlayerState(coverPath = "/nonexistent/cover.jpg"),
            progress = { samplePlayerProgress },
            isExpanded = false,
            onTap = {},
            onPrimary = {},
            onSkipBack = {},
            onKeepListening = {},
            skipBackwardSec = 10,
            modifier = modifier,
        )

    private fun exportHome(
        name: String,
        isDark: Boolean = false,
        fontScale: Float = 1f,
    ) {
        composeRule.setContent {
            Page(isDark, fontScale) {
                HomeStatsCard(
                    stats = weekWithStreak(),
                    isWide = false,
                    onOpenLeaderboard = {},
                    onOpenHistory = {},
                    onRetry = {},
                    modifier = Modifier.padding(PaddingValues(Spacing.lg)),
                )
            }
        }
        save(name)
    }

    private fun export(
        name: String,
        state: ListeningHistoryUiState,
        isOneBook: Boolean = false,
        isDark: Boolean = false,
        fontScale: Float = 1f,
        act: () -> Unit = {},
    ) {
        // A sheet is a window of its own, which takes its text size from the device.
        RuntimeEnvironment.setFontScale(fontScale)
        composeRule.setContent { Page(isDark, fontScale) { History(state, isOneBook) } }
        act()
        save(name)
    }

    @Composable
    private fun History(
        state: ListeningHistoryUiState,
        isOneBook: Boolean,
    ) = ListeningHistoryContent(state = state, isOneBook = isOneBook, actions = HistoryCalls().actions)

    @Composable
    private fun Page(
        isDark: Boolean,
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ) = UnderStatusBar(height = 32.dp) {
        AtFontScale(fontScale) {
            ListenUpTheme(darkTheme = isDark, dynamicColor = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, content = content)
            }
        }
    }

    /** A sheet is a window of its own, so it is drawn over the page it covers. */
    private fun save(name: String) {
        val page = composeRule.onAllNodes(isRoot())[0].captureToImage().asAndroidBitmap()
        val picture = page.copy(Bitmap.Config.ARGB_8888, true)
        composeRule.runOnIdle {
            val sheet = ShadowDialog.getLatestDialog()?.window
            sheet?.run { decorView.draw(Canvas(picture)) }
        }
        File(dir, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        /** Past the end of the swipe, while the thumb is still up. */
        const val WHILE_THUMB_SHOWS_MS = 700L
    }
}
