package com.calypsan.listenup.client.features.admin

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.data.remote.BrowseFilesystemResponse
import com.calypsan.listenup.client.data.remote.DirectoryEntryResponse
import com.calypsan.listenup.client.domain.model.AccessMode
import com.calypsan.listenup.client.domain.model.Library
import com.calypsan.listenup.client.domain.repository.AdminRepository
import com.calypsan.listenup.client.domain.repository.CollectionRepository
import com.calypsan.listenup.client.domain.repository.LibraryRepository
import com.calypsan.listenup.client.features.admin.collections.AdminCollectionsScreen
import com.calypsan.listenup.client.presentation.admin.AdminCollectionsViewModel
import com.calypsan.listenup.client.presentation.admin.LibrarySettingsViewModel
import com.calypsan.listenup.client.testing.assertSaidOnlyInOpenSheet
import com.calypsan.listenup.client.testing.awaitText
import com.calypsan.listenup.client.testing.setContentWithAppMessages
import com.calypsan.listenup.client.testing.timesOnScreen
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.mock
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A request that fails while its dialog stays open is explained in the dialog, not kept back until it closes. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class OpenDialogErrorsTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val errors = ErrorBus()
    private val offline = AppResult.Failure(TransportError.NetworkUnavailable())

    @Test
    fun `a collection that wasn't created says why in its dialog, and only there`() {
        showCollections()

        composeRule.onNodeWithText("Create").performClick()

        composeRule.assertSaidOnlyInOpenSheet(NO_LIBRARY) { composeRule.onNodeWithText("Cancel").performClick() }
    }

    @Test
    fun `the reason goes while the collection is tried again, and comes back if it fails again`() {
        showCollections()
        composeRule.onNodeWithText("Create").performClick()
        composeRule.awaitText(NO_LIBRARY)

        composeRule.onNodeWithText("Create").performClick()

        composeRule.assertSaidOnlyInOpenSheet(NO_LIBRARY) { composeRule.onNodeWithText("Cancel").performClick() }
    }

    private fun showCollections() {
        val collections: CollectionRepository = mock { every { observeCollections() } returns flowOf([]) }
        val libraries: LibraryRepository = mock { every { observeAll() } returns flowOf([]) }
        val viewModel = AdminCollectionsViewModel(collections, libraries, errors)
        composeRule.setContentWithAppMessages(errors) {
            AdminCollectionsScreen(viewModel, onBackClick = {}, onCollectionClick = {})
        }
        composeRule.onNodeWithContentDescription("Create collection").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("Staff picks")
    }

    @Test
    fun `a folder that didn't open says why in the folder browser, and only there`() {
        showFolderBrowser {
            everySuspend { browseFilesystem("/") } returns AppResult.Success(root)
            everySuspend { browseFilesystem("/media") } returns offline
        }
        composeRule.awaitText("media")

        composeRule.onNodeWithText("media").performClick()

        composeRule.assertSaidOnlyInOpenSheet(OFFLINE) {
            composeRule.onNodeWithContentDescription("Close").performClick()
        }
    }

    @Test
    fun `a folder browser with nothing to show offers to try again`() {
        val answers = ArrayDeque<AppResult<BrowseFilesystemResponse>>([offline, AppResult.Success(root)])
        showFolderBrowser { everySuspend { browseFilesystem("/") } calls { answers.removeFirst() } }
        composeRule.awaitText(OFFLINE)

        composeRule.onNodeWithText("Try again").performClick()

        composeRule.awaitText("media")
        composeRule.timesOnScreen(OFFLINE) shouldBe 0
    }

    @Test
    fun `a folder refused as its browser closes is explained by the app`() {
        showFolderBrowser {
            everySuspend { browseFilesystem("/") } returns AppResult.Success(root)
            everySuspend { addScanPath("/") } returns offline
        }
        composeRule.awaitText("media")

        composeRule.onNodeWithText("Save & scan folder").performClick()

        composeRule.awaitText(OFFLINE)
        composeRule.timesOnScreen("media") shouldBe 0
    }

    private fun showFolderBrowser(browsing: AdminRepository.() -> Unit) {
        val admin: AdminRepository =
            mock {
                everySuspend { getLibrary() } returns AppResult.Success(library)
            }
        admin.browsing()
        val viewModel = LibrarySettingsViewModel(admin, errors)
        composeRule.setContentWithAppMessages(errors) { LibrarySettingsScreen(viewModel, onBackClick = {}) }
        composeRule.runOnIdle { viewModel.setShowFolderBrowser(true) }
    }

    private companion object {
        const val OFFLINE = "Can't reach the server. Check your connection."
        const val NO_LIBRARY = "Library not found."

        val root =
            BrowseFilesystemResponse(
                path = "/",
                entries = [DirectoryEntryResponse(name = "media", path = "/media")],
                isRoot = true,
            )

        val library =
            Library(
                id = "lib-1",
                name = "Main Library",
                metadataPrecedence = "embedded,abs",
                accessMode = AccessMode.OPEN,
                createdByUserId = null,
                createdAt = 0L,
                revision = 1L,
            )
    }
}
