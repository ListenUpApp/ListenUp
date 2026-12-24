package com.calypsan.listenup.client.features.serversupport

import com.calypsan.listenup.client.testing.setOptionContent
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import java.time.Duration
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import com.calypsan.listenup.client.features.chaptereditor.chapterMarkerHeaders
import com.calypsan.listenup.client.features.chaptereditor.ChapterMarkerActions
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.calypsan.listenup.client.design.image.decodePhotosWithBitmapFactory
import com.calypsan.listenup.client.design.image.pngFile
import com.calypsan.listenup.client.design.image.restoreCoil
import com.calypsan.listenup.client.design.image.startKoinForContributorPhotos
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.features.bookdetail.components.MarkCompleteDialog
import com.calypsan.listenup.client.features.chaptereditor.ChapterEditRow
import com.calypsan.listenup.client.features.chaptereditor.ChapterRowMenuActions
import com.calypsan.listenup.client.features.contributordetail.NavigationBar
import com.calypsan.listenup.client.features.contributoredit.ArtistStudioContent
import com.calypsan.listenup.client.features.contributoredit.components.rememberContributorColorScheme
import com.calypsan.listenup.client.features.settings.search.AdminPage
import com.calypsan.listenup.client.features.settings.search.EverythingOn
import com.calypsan.listenup.client.features.settings.search.SettingsCalls
import com.calypsan.listenup.client.features.settings.search.SettingsPage
import com.calypsan.listenup.client.features.settings.search.searchViewModel
import com.calypsan.listenup.client.playback.BedtimeSettings
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditForm
import com.calypsan.listenup.client.presentation.contributoredit.ContributorEditUiState
import com.calypsan.listenup.client.testing.UnderStatusBar
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** How dark Android makes what is behind a dialog, out of 255 (`backgroundDimAmount` 0.32). */
private const val DIM = 82

/** A dialog with text fields never settles in Robolectric's wider windows. */
private const val NARROW = "en-rUS-w320dp-h844dp-xhdpi"

/**
 * Renders every option an older server can't do, on that server and on a new one, to PNGs, so they can be looked at.
 * Off unless LU_SERVER_SUPPORT_DIR names a directory, so it never runs in CI.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w390dp-h844dp-xhdpi")
@RunWith(RobolectricTestRunner::class)
class ServerSupportSnapshotExportTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val dir = System.getenv("LU_SERVER_SUPPORT_DIR")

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
    fun settingsOld() = settings("1-settings-old", needs("0.9.21"))

    @Test
    fun settingsOldDark() = settings("1-settings-old-dark", needs("0.9.21"), isDark = true)

    @Test
    fun settingsNew() = settings("1-settings-new", FeatureAvailability.Available)

    @Test
    fun settingsNewDark() = settings("1-settings-new-dark", FeatureAvailability.Available, isDark = true)

    @Test
    fun explainAdmin() = settings("2-explain-admin", needs("0.9.21", isAdmin = true), tap = "Bedtime")

    @Test
    fun explainAdminDark() = settings("2-explain-admin-dark", needs("0.9.21", isAdmin = true), isDark = true, tap = "Bedtime")

    @Test
    fun explainMember() = settings("2-explain-member", needs("0.9.21"), tap = "Bedtime")

    @Test
    fun explainNoVersion() = settings("2-explain-no-version", needs(null, runs = "0.9.25"), tap = "Bedtime")

    @Test
    fun eachRow() = settings("3-each-row", needs("0.9.21"), scrollTo = "Time zone")

    @Test
    fun timerOff() = settings("3-timer-off", needs("0.9.21"), tap = "30 min")

    @Test
    fun timerOffNew() = settings("3-timer-off-new", FeatureAvailability.Available, tap = "30 min")

    @Test
    fun timerOffExplained() =
        settings("3-timer-off-explained", needs("0.9.21", isAdmin = true), tap = "30 min") {
            composeRule
                .onNode(hasText("Needs ListenUp server", substring = true) and hasAnyAncestor(isPopup()))
                .performClick()
        }

    @Test
    fun notConnected() = settings("3-not-connected", FeatureAvailability.ServerUnknown)

    @Test
    fun notConnectedExplained() = settings("3-not-connected-explained", FeatureAvailability.ServerUnknown, tap = "Bedtime")

    @Test
    @Config(fontScale = 2f)
    fun largeRow() = settings("8-large-row", needs("0.9.21"), scrollTo = "Bedtime")

    @Test
    @Config(fontScale = 2f)
    fun largeRowNew() = settings("8-large-row-new", FeatureAvailability.Available, scrollTo = "Bedtime")

    @Test
    @Config(fontScale = 2f)
    fun largeExplain() = settings("8-large-explain", needs("0.9.21", isAdmin = true), scrollTo = "Bedtime", tap = "Bedtime")

    @Test
    fun adminOld() = admin("4-admin-old", needs("0.9.2", isAdmin = true), needs("0.9.7", isAdmin = true))

    @Test
    fun adminNew() = admin("4-admin-new", FeatureAvailability.Available, FeatureAvailability.Available)

    @Test
    fun photoOld() = photo("5-photo-old", needs("0.9.9"))

    @Test
    fun photoNew() = photo("5-photo-new", FeatureAvailability.Available)

    @Test
    fun photoMenuOld() = photoMenu("5-photo-menu-old", needs("0.9.9"))

    @Test
    fun photoMenuNew() = photoMenu("5-photo-menu-new", FeatureAvailability.Available)

    @Test
    fun chaptersOld() = chapters("6-chapters-old", needs("0.9.2"))

    @Test
    fun chaptersNew() = chapters("6-chapters-new", FeatureAvailability.Available)

    @Test
    @Config(qualifiers = NARROW)
    fun finishedOld() = finished("9-mark-finished-old", start = needs("0.9.7"), finish = needs("0.9.4"))

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h568dp-xhdpi", fontScale = 2f)
    fun finishedLargest() = finished("9-mark-finished-old-largest", start = needs("0.9.7"), finish = needs("0.9.4"))

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h568dp-xhdpi", fontScale = 2f)
    fun finishedLargestEnd() =
        finished("9-mark-finished-old-largest-end", start = needs("0.9.7"), finish = needs("0.9.4"), scrollTo = "0.9.4")

    @Test
    fun titlesExplained() = chapters("6-chapters-explained", needs("0.9.2"), tap = "Needs ListenUp server 0.9.2 or newer")

    @Test
    fun titlesExplainedToAdmin() =
        chapters("6-chapters-explained-admin", needs("0.9.2", isAdmin = true), tap = "Needs ListenUp server 0.9.2 or newer")

    @Test
    fun titleRowsOld() = titleRows("6-title-rows-old", needs("0.9.2"))

    @Test
    fun titleRowsNew() = titleRows("6-title-rows-new", FeatureAvailability.Available)

    @Test
    @Config(qualifiers = NARROW)
    fun finishedBetween() =
        finished("9-mark-finished-between", start = needs("0.9.7", runs = "0.9.5"), finish = FeatureAvailability.Available)

    @Test
    @Config(qualifiers = NARROW)
    fun finishedNew() = finished("9-mark-finished-new", start = FeatureAvailability.Available, finish = FeatureAvailability.Available)

    private fun needs(
        version: String?,
        isAdmin: Boolean = false,
        runs: String = "0.9.1",
    ) = FeatureAvailability.NeedsNewerServer(version, serverVersion = runs, isAdmin = isAdmin)

    private fun settings(
        name: String,
        availability: FeatureAvailability,
        isDark: Boolean = false,
        scrollTo: String = "Categories",
        tap: String? = null,
        then: () -> Unit = {},
    ) {
        val shown =
            EverythingOn.copy(
                state =
                    EverythingOn.state.copy(
                        bedtime = BedtimeSettings.DEFAULT,
                        bedtimeAvailability = availability,
                        statsTimeZoneAvailability = availability,
                        sleepTimerOffAvailability = availability,
                    ),
            )
        val search = searchViewModel(statsTimeZone = availability)
        show(isDark) { SettingsPage(search = search, calls = SettingsCalls(), shown = shown) }
        composeRule.onNodeWithText(scrollTo).performScrollTo()
        tap?.let { composeRule.onNodeWithText(it).performClick() }
        then()
        save(name)
    }

    private fun admin(
        name: String,
        holdNewBooks: FeatureAvailability,
        metadataRegion: FeatureAvailability,
    ) {
        show {
            AdminPage(holdNewBooksAvailability = holdNewBooks, metadataRegionAvailability = metadataRegion)
        }
        val page = composeRule.onAllNodes(hasScrollToNodeAction()).onFirst()
        page.performScrollToNode(hasText("Store region"))
        page.performTouchInput { swipeUp(startY = centerY, endY = centerY - 160.dp.toPx(), durationMillis = 1_000) }
        save(name)
    }

    private fun photo(
        name: String,
        framing: FeatureAvailability,
    ) {
        val form =
            ContributorEditForm(
                contributorId = "c1",
                imagePath = "contributors/a.jpg",
                name = "Ines Halloran",
                description = "Writes sea stories and the odd ghost.",
                website = "https://halloran.example",
                birthDate = "1961-03-14",
            )
        show {
            ArtistStudioContent(
                studio = ContributorEditUiState.Editing(form = form, original = form, photoFraming = framing),
                colorScheme = rememberContributorColorScheme("c1"),
                onEvent = {},
                onSave = {},
                onMergeClick = {},
                onBackClick = {},
            )
        }
        save(name)
    }

    private fun photoMenu(
        name: String,
        framing: FeatureAvailability,
    ) {
        show {
            NavigationBar(
                onBackClick = {},
                onEditClick = {},
                onMatchDetails = {},
                onAdjustPhoto = {},
                photoFraming = framing,
                onDeleteClick = {},
                canEditMetadata = true,
                canCurateLibrary = true,
            )
        }
        composeRule.onNodeWithContentDescription("More options").performClick()
        save(name)
    }

    private fun chapters(
        name: String,
        headings: FeatureAvailability,
        tap: String? = null,
    ) {
        show {
            ChapterEditRow(
                chapter = Chapter(id = "c0", title = "Opening credits", duration = 60_000, startTime = 0),
                number = 1,
                isSelected = false,
                isPlaying = false,
                onSelect = {},
                onNudge = {},
                onSnapToPlayhead = {},
                onToggleLock = {},
                menu =
                    ChapterRowMenuActions(
                        onRename = {},
                        onInsertBelow = {},
                        onPlayFromHere = {},
                        onDelete = {},
                        headings = headings,
                    ),
                onEditTime = {},
            )
        }
        composeRule.onAllNodesWithContentDescription("More", substring = true).onFirst().performClick()
        tap?.let { composeRule.onNodeWithText(it).performClick() }
        save(name)
    }

    /** Both title rows as they stand above a chapter in the editor. */
    private fun titleRows(
        name: String,
        headings: FeatureAvailability,
    ) {
        show {
            LazyColumn(Modifier.padding(16.dp)) {
                chapterMarkerHeaders(
                    chapter =
                        Chapter(
                            id = "c0",
                            title = "Opening credits",
                            duration = 60_000,
                            startTime = 0,
                            partTitle = "Part One",
                            bookTitle = "The Long Orbit",
                        ),
                    actions = ChapterMarkerActions(headings = headings),
                )
            }
        }
        save(name)
    }

    private fun finished(
        name: String,
        start: FeatureAvailability,
        finish: FeatureAvailability,
        scrollTo: String? = null,
    ) {
        show {
            MarkCompleteDialog(
                startedAtMs = null,
                onConfirm = { _, _ -> },
                onDismiss = {},
                startDay = start,
                finishDay = finish,
            )
        }
        scrollTo?.let { composeRule.onNodeWithText(it, substring = true).performScrollTo() }
        save(name)
    }

    private fun show(
        isDark: Boolean = false,
        content: @Composable () -> Unit,
    ) = composeRule.setOptionContent {
        UnderStatusBar(height = 32.dp) {
            ListenUpTheme(darkTheme = isDark, dynamicColor = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface, content = content)
            }
        }
    }

    /**
     * The whole screen, with the menus that live in windows of their own. Robolectric puts a dialog's window in the
     * corner and doesn't dim what is behind it, so a dialog is drawn where a phone shows it.
     */
    private fun save(name: String) {
        composeRule.waitForIdle()
        val dialogs = composeRule.onAllNodes(isDialog())
        val screen =
            if (dialogs.fetchSemanticsNodes().isEmpty()) {
                InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            } else {
                val page =
                    composeRule
                        .onAllNodes(isRoot())
                        .onFirst()
                        .captureToImage()
                        .asAndroidBitmap()
                val dialog = dialogs.onFirst().captureToImage().asAndroidBitmap()
                page.copy(Bitmap.Config.ARGB_8888, true).also { screen ->
                    val canvas = Canvas(screen)
                    canvas.drawColor(Color.argb(DIM, 0, 0, 0))
                    canvas.drawBitmap(dialog, (page.width - dialog.width) / 2f, (page.height - dialog.height) / 2f, null)
                }
            }
        File(dir, "$name.png").outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
