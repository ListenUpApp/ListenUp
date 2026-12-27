package com.calypsan.listenup.client.features.bookedit

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.viewmodel.compose.viewModel
import com.calypsan.listenup.api.dto.ContributorRole
import com.calypsan.listenup.client.appfunctions.book
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.domain.model.BookContributor
import com.calypsan.listenup.client.domain.model.BookEditData
import com.calypsan.listenup.client.domain.model.Contributor
import com.calypsan.listenup.client.domain.model.EditableContributor
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.readers.BookReaders
import com.calypsan.listenup.client.domain.repository.BookReadersRepository
import com.calypsan.listenup.client.features.bookdetail.BookDetailContent
import com.calypsan.listenup.client.features.bookdetail.bookPageModule
import com.calypsan.listenup.client.features.bookdetail.bookPageState
import com.calypsan.listenup.client.features.bookdetail.noActions
import com.calypsan.listenup.client.features.contributordetail.NarrowContributorPortfolio
import com.calypsan.listenup.client.features.serversupport.needs
import com.calypsan.listenup.client.features.serversupport.savePicture
import com.calypsan.listenup.client.features.serversupport.showForPicture
import com.calypsan.listenup.client.presentation.contributordetail.AiVoiceOffer
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailUiState
import com.calypsan.listenup.client.presentation.contributordetail.RoleSection
import com.calypsan.listenup.client.testing.noPicturesModule
import com.calypsan.listenup.core.ContributorId
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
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
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.time.Duration.Companion.hours

/**
 * Renders "Narrated by AI" in the editor, on the book page and on the AI voice's own page to PNGs, so they can be looked
 * at in light, in dark and at the largest text. Off unless LU_SNAPSHOT_DIR names a directory, so it never runs in CI.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "en-rUS-w390dp-h844dp-xhdpi")
@RunWith(ParameterizedRobolectricTestRunner::class)
class NarratedByAiSnapshotExportTest(
    private val look: String,
) {
    @get:Rule
    val composeRule = createComposeRule()

    private val dir = System.getenv("LU_SNAPSHOT_DIR")

    @Before
    fun onlyWhenAsked() {
        assumeTrue("Set LU_SNAPSHOT_DIR to export Narrated by AI", !dir.isNullOrBlank())
        stopKoin()
        if (look == LARGEST) RuntimeEnvironment.setFontScale(2f)
    }

    @After
    fun stopGlobalKoin() {
        stopKoin()
    }

    @Test
    fun editorOff() {
        edit(orbit(narrators))
        save("01-editor-off")
    }

    @Test
    fun editorOn() {
        edit(orbit(narrators))
        composeRule.onNodeWithText(LABEL).performClick()
        scrollToNarrators()
        save("02-editor-on")
    }

    @Test
    fun editorOnFromDetails() {
        edit(orbit(narrators = []).copy(narratedByAi = true))
        save("03-editor-on-from-details")
    }

    @Test
    fun editorOnAnOlderServer() {
        edit(orbit(narrators), aiNarration = needs(version = null, isAdmin = true, runs = "0.9.21"))
        save("04-editor-older-server")
        composeRule.onNodeWithText(LABEL).performClick()
        save("05-older-server-explained")
    }

    @Test
    fun bookPage() {
        val readers =
            mock<BookReadersRepository>(MockMode.autoUnit) {
                every { observeReadersFor(any()) } returns flowOf(BookReaders(readers = []))
            }
        val page = bookPageState()
        val orbit =
            page.book.copy(
                title = "The Long Orbit",
                authors = [BookContributor(id = "marlowe", name = "Ines Marlowe")],
                narratedByAi = true,
                publisher = "Harbour Audio",
            )
        show(bookPageModule(readers)) {
            BookDetailContent(
                bookId = "b1",
                state = page.copy(book = orbit, descriptionText = "Two engineers keep a failing station alive."),
                actions = noActions(),
            )
        }
        save("06-book-page")
    }

    @Test
    fun markAllItsBooks() {
        show(noPicturesModule()) {
            NarrowContributorPortfolio(
                contributorId = "voice",
                state = virtualVoice,
                onBackClick = {},
                onEditClick = {},
                onMatchDetails = {},
                onAdjustPhoto = null,
                onDeleteClick = {},
                onBookClick = {},
                onViewAllClick = {},
                onMarkAiVoice = {},
            )
        }
        save("07-mark-books")
        composeRule.onNodeWithText("Mark all as narrated by AI").performClick()
        save("08-mark-books-confirm")
    }

    private fun edit(
        book: BookEditData,
        aiNarration: FeatureAvailability = FeatureAvailability.Available,
    ) {
        show(noPicturesModule()) {
            BookEditScreen(
                bookId = "b1",
                onBackClick = {},
                viewModel = viewModel { bookEditViewModel(book, aiNarration) },
            )
        }
        scrollToNarrators()
    }

    private fun scrollToNarrators() {
        composeRule.onNode(hasText("Add narrator…")).performScrollTo()
    }

    private fun show(
        module: Module,
        content: @Composable () -> Unit,
    ) = composeRule.showForPicture(isDark = look == DARK) {
        KoinApplication(configuration = koinConfiguration { modules(module) }) {
            CompositionLocalProvider(LocalSnackbarHostState provides SnackbarHostState(), content = content)
        }
    }

    private fun save(name: String) = composeRule.savePicture(File(dir, "$name$look.png"))

    companion object {
        private const val LABEL = "Narrated by AI"
        private const val DARK = "-dark"
        private const val LARGEST = "-largest-text"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "look={0}")
        fun looks(): List<Array<Any>> = [arrayOf(""), arrayOf(DARK), arrayOf(LARGEST)]
    }
}

private val narrators =
    ["Tomas Verrin", "Petra Lindqvist"].map {
        EditableContributor(id = it, name = it, roles = [ContributorRole.NARRATOR])
    }

private fun orbit(narrators: List<EditableContributor>) =
    longOrbit.copy(
        contributors =
            [EditableContributor(id = "marlowe", name = "Ines Marlowe", roles = [ContributorRole.AUTHOR])] + narrators,
    )

private val virtualVoice =
    ContributorDetailUiState.Ready(
        contributor = Contributor(id = ContributorId("voice"), name = "Virtual Voice"),
        roleSections =
            [
                RoleSection(
                    role = "narrator",
                    displayName = "Narrator",
                    bookCount = 6,
                    previewBooks =
                        ["The Long Orbit", "The Salt Road", "Winter Signal"].map {
                            book(id = it, title = it, authors = ["Ines Marlowe"])
                        },
                ),
            ],
        bookProgress = emptyMap(),
        bookCreditedAs = emptyMap(),
        series = [],
        bookCount = 6,
        totalDuration = 54.hours,
        isDeleting = false,
        deleteError = null,
        canEditMetadata = true,
        canCurateLibrary = true,
        aiVoice = AiVoiceOffer(isMarking = false),
    )
