package com.calypsan.listenup.client.features.bookdetail.components

import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.features.chaptereditor.ChapterMarkerEdit
import com.calypsan.listenup.client.features.chaptereditor.ChapterMarkerSheet
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterMarkerTier
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.domain.chapter.ChapterNumbers
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.features.chaptereditor.ChapterEditorContent
import com.calypsan.listenup.client.features.chaptereditor.ChapterRowEdits
import com.calypsan.listenup.client.features.chaptereditor.ChapterRowMenuActions
import com.calypsan.listenup.client.features.chaptereditor.numbered
import com.calypsan.listenup.client.features.discover.WithAvatarDependencies
import com.calypsan.listenup.client.features.nowplaying.ChapterPickerSheet
import com.calypsan.listenup.client.features.nowplaying.NO_COVER
import com.calypsan.listenup.client.features.nowplaying.NowPlayingScreen
import com.calypsan.listenup.client.features.nowplaying.loadedPlayerState
import com.calypsan.listenup.client.features.nowplaying.samplePlayerProgress
import com.calypsan.listenup.client.features.serversupport.savePicture
import com.calypsan.listenup.client.features.serversupport.showForPicture
import com.calypsan.listenup.client.presentation.bookdetail.ChapterReaderFace
import com.calypsan.listenup.client.presentation.bookdetail.ChapterUiModel
import com.calypsan.listenup.client.presentation.bookdetail.CurrentChapter
import com.calypsan.listenup.client.presentation.bookdetail.groupedChapters
import com.calypsan.listenup.client.presentation.chaptereditor.PartSuggestion
import com.calypsan.listenup.client.presentation.chaptereditor.timeline.TimelineGeometry
import com.calypsan.listenup.client.presentation.chaptereditor.timeline.TimelineLane
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow
import com.calypsan.listenup.client.presentation.player.PlayerContributor
import com.calypsan.listenup.client.core.DurationFormatter
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * Renders a book whose parts' opening tracks are shown as the parts' headers to PNGs: the book page, the player's
 * chapter list and the chapter editor, in light, in dark and at the largest text. Off unless LU_SNAPSHOT_DIR names a
 * directory, so it never runs in CI.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w390dp-h1100dp-xhdpi")
@RunWith(ParameterizedRobolectricTestRunner::class)
class PartFoldingSnapshotExportTest(
    private val look: String,
) {
    @get:Rule
    val composeRule = createComposeRule()

    private val dir = System.getenv("LU_SNAPSHOT_DIR")

    @Before
    fun onlyWhenAsked() {
        assumeTrue("Set LU_SNAPSHOT_DIR to export part folding", !dir.isNullOrBlank())
        stopKoin()
        if (look == LARGEST) RuntimeEnvironment.setFontScale(2f)
    }

    @After
    fun stopGlobalKoin() {
        stopKoin()
    }

    @Test
    fun bookPageOpen() {
        showBook(longOrbit)
        composeRule.onNodeWithText("All 11 chapters").performScrollTo().performClick()
        composeRule.onNodeWithContentDescription("Play from chapter 1: Opening Credits").performScrollTo()
        save("01-book-open")
    }

    @Test
    fun bookPageInAMergedTrack() {
        showBook(longOrbit, currentIndex = 2)
        save("02-book-in-part-one")
    }

    @Test
    fun partsThatAreOnlyTheirTrack() {
        showBook(
            tracks(
                "Chapter 8: The Pilot’s Debt" to 4_860,
                "*Part Four: Afterword" to 1_320,
                "*Part Five: Sources" to 540,
            ),
        )
        save("03-only-its-track")
    }

    @Test
    fun aVeryLongName() {
        showBook(
            tracks(
                "Chapter 3: North of the Light" to 4_476,
                "*Part Two: Being a True and Particular Account of the Crossing, and of What Was Lost" to 38,
                "Chapter 4: Salt and Iron" to 3_731,
            ),
        )
        save("04-long-name")
    }

    @Test
    fun severalBooks() {
        val chapters =
            tracks(
                "*Part One: Winter" to 420,
                "Chapter 1" to 3_492,
                "Chapter 2" to 3_870,
                "*Part One: Spring" to 420,
                "Chapter 1" to 3_668,
                "Chapter 2" to 4_364,
            )
        val titles = mapOf(0 to "The Harbour Year", 3 to "The Far Shore")
        showBook(chapters.mapIndexed { i, chapter -> chapter.copy(bookTitle = titles[i]) })
        save("05-several-books")
    }

    @Test
    fun rightToLeft() {
        show {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Section(
                    tracks("مقدمة" to 668, "*الجزء الأول: الميناء" to 942, "الفصل الأول: قارب مستعار" to 3_850),
                    currentIndex = null,
                )
            }
        }
        save("06-right-to-left")
    }

    @Test
    fun playerChapterList() {
        val numbers = ChapterNumbers.of(longOrbit)
        show {
            ChapterPickerSheet(
                chapters =
                    longOrbit.mapIndexed { i, chapter ->
                        PlayerChapterRow(
                            index = i,
                            number = numbers.numberAt(i),
                            title = chapter.title,
                            startMs = chapter.startTime,
                            durationMs = chapter.duration,
                            isCurrent = i == 2,
                        )
                    },
                playingLeft = { 11.minutes },
                onChapterSelected = {},
                onDismiss = {},
            )
        }
        save("07-player-chapters")
    }

    @Test
    fun playerInAMergedTrack() {
        val playing =
            loadedPlayerState(
                coverPath = NO_COVER,
                title = "The Long Orbit",
                authors = [PlayerContributor("a1", "Ines Marlowe", 3)],
                narrators = [PlayerContributor("n1", "Tomas Verrin", 5)],
            )
        val track = longOrbit[2]
        show {
            NowPlayingScreen(
                state =
                    playing.copy(
                        chapter =
                            playing.chapter.copy(index = 2, number = null, total = 11, title = track.title, durationMs = track.duration),
                    ),
                progress = { samplePlayerProgress },
                onCollapse = {},
                onPrimary = {},
                onSeek = {},
                onSkipBack = {},
                onSkipForward = {},
                onPreviousChapter = {},
                onNextChapter = {},
                onSpeedClick = {},
                onChaptersClick = {},
                onSeekToChapter = {},
                onSleepTimerClick = {},
                onGoToContributor = {},
                onShowAuthorPicker = {},
                onShowNarratorPicker = {},
                onMenuItem = {},
                onCardAction = {},
                onRate = {},
            )
        }
        save("10-player")
    }

    @Test
    fun editor() {
        showEditor(longOrbit, suggestion = null)
        save("08-editor")
    }

    @Test
    fun editorOffer() {
        showEditor(longOrbit.map { it.copy(partTitle = null) }, PartSuggestion(["Part One", "Part Two"]))
        save("09-editor-offer")
    }

    @Test
    fun editorKeptApart() {
        showEditor(longOrbit.withFirstPart(PartOpening.SEPARATE), suggestion = null)
        save("11-editor-kept-apart")
        val more = "More actions for Part One: The Harbour"
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription(more))
        composeRule.onNodeWithContentDescription(more).performClick()
        save("12-track-menu")
    }

    @Test
    fun editPart() {
        showEditPart(PartOpening.AUTOMATIC)
        save("13-edit-part")
    }

    @Test
    fun editPartByHand() {
        showEditPart(PartOpening.SEPARATE)
        save("14-edit-part-by-hand")
    }

    @Test
    fun editPartOnAnOlderServer() {
        showEditPart(
            PartOpening.AUTOMATIC,
            FeatureAvailability.NeedsNewerServer(null, serverVersion = "0.9.21", isAdmin = true),
        )
        save("15-edit-part-older-server")
    }

    private fun List<Chapter>.withFirstPart(opening: PartOpening): List<Chapter> =
        map { if (it.id == "t2") it.copy(partOpening = opening) else it }

    private fun showEditPart(
        firstPart: PartOpening,
        partOpenings: FeatureAvailability = FeatureAvailability.Available,
    ) = show {
        ChapterMarkerSheet(
            edit = ChapterMarkerEdit("t2", ChapterMarkerTier.Part, isNew = false),
            initialName = "Part One: The Harbour",
            chapters = longOrbit.withFirstPart(firstPart),
            partOpenings = partOpenings,
            onSave = { _, _, _ -> },
            onRemove = {},
            onDismiss = {},
        )
    }

    private fun showBook(
        chapters: List<Chapter>,
        currentIndex: Int? = null,
    ) = show { Section(chapters, currentIndex) }

    @Composable
    private fun Section(
        chapters: List<Chapter>,
        currentIndex: Int?,
    ) {
        val rows =
            chapters.map { chapter ->
                ChapterUiModel(
                    id = chapter.id,
                    title = chapter.title,
                    duration = DurationFormatter.playbackClock(chapter.duration.milliseconds),
                    imageUrl = null,
                    isCurrent = false,
                    startMs = chapter.startTime,
                    durationMs = chapter.duration,
                )
            }
        BookChaptersSection(
            chapters = rows,
            preview = rows.take(5),
            currentChapter =
                currentIndex?.let { index ->
                    CurrentChapter(
                        index = index,
                        number = ChapterNumbers.of(chapters).numberAt(index),
                        title = chapters[index].title,
                        startMs = chapters[index].startTime,
                        elapsedInChapterMs = 0L,
                        chapterId = chapters[index].id,
                        you = ChapterReaderFace("mara", "Mara Quill", isLive = false, isYou = true),
                    )
                },
            canPlay = true,
            onPlayFromChapter = {},
            grouped = chapters.groupedChapters(currentIndex),
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        )
    }

    private fun showEditor(
        chapters: List<Chapter>,
        suggestion: PartSuggestion?,
    ) = show {
        val bookMs = chapters.sumOf { it.duration }
        ChapterEditorContent(
            chapters = chapters.numbered(),
            bookDurationMs = bookMs,
            lane = TimelineLane(TimelineGeometry(windowStartMs = 0L, windowEndMs = bookMs / 4, widthPx = 1_000f)),
            onLaneChange = {},
            isWide = false,
            selectedChapterId = null,
            playheadMs = { null },
            onSelect = {},
            rowEdits =
                ChapterRowEdits(onNudge = { _, _ -> }, onSnapToPlayhead = {}, onToggleLock = {}, onEditTime = {}),
            rowMenu = ChapterRowMenuActions({}, {}, null, {}),
            partSuggestion = suggestion,
        )
    }

    private fun show(content: @Composable () -> Unit) =
        composeRule.showForPicture(isDark = look == DARK) {
            WithAvatarDependencies { Surface(content = content) }
        }

    private fun save(name: String) = composeRule.savePicture(File(dir, "$name$look.png"))

    companion object {
        private const val DARK = "-dark"
        private const val LARGEST = "-largest-text"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "look={0}")
        fun looks(): List<Array<Any>> = [arrayOf(""), arrayOf(DARK), arrayOf(LARGEST)]
    }
}

/** Tracks in order, with their lengths in seconds. A title led by a star opens a part of the same name. */
private fun tracks(vararg titles: Pair<String, Int>): List<Chapter> {
    var startMs = 0L
    return titles.mapIndexed { i, [marked, seconds] ->
        val title = marked.removePrefix("*")
        Chapter(
            id = "t$i",
            title = title,
            duration = seconds * 1_000L,
            startTime = startMs,
            partTitle = title.takeIf { marked != title },
        ).also { startMs += it.duration }
    }
}

private val longOrbit =
    tracks(
        "Opening Credits" to 42,
        "Prologue" to 668,
        "*Part One: The Harbour" to 942,
        "Chapter 1: A Borrowed Boat" to 3_850,
        "Chapter 2: Lamplight" to 3_500,
        "Chapter 3: North of the Light" to 4_476,
        "*Part Two: The Crossing" to 38,
        "Chapter 4: Salt and Iron" to 3_731,
        "Chapter 5: What the Tide Kept" to 3_400,
        "Chapter 6: The Long Way Round" to 2_945,
        "Chapter 7: Landfall" to 4_100,
        "Chapter 8: The Pilot’s Debt" to 4_860,
        "Epilogue" to 1_335,
    ).map { if (it.title == "Chapter 7: Landfall") it.copy(partTitle = "Part Three: The Far Shore") else it }
