package com.calypsan.listenup.client.features.shell.components

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.calypsan.listenup.api.dto.auth.UserRole
import com.calypsan.listenup.api.dto.organize.OrganizeSettingsDto
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.design.components.LocalSnackbarHostState
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.model.AccessMode
import com.calypsan.listenup.client.domain.model.AdminUserInfo
import com.calypsan.listenup.client.domain.model.Library
import com.calypsan.listenup.client.domain.repository.AdminRepository
import com.calypsan.listenup.client.domain.repository.CollectionRepository
import com.calypsan.listenup.client.domain.repository.GenreRepository
import com.calypsan.listenup.client.domain.repository.InstanceRepository
import com.calypsan.listenup.client.domain.repository.LibraryRepository
import com.calypsan.listenup.client.domain.repository.OrganizeRepository
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.usecase.shelf.CreateShelfUseCase
import com.calypsan.listenup.client.domain.usecase.shelf.DeleteShelfUseCase
import com.calypsan.listenup.client.domain.usecase.shelf.UpdateShelfUseCase
import com.calypsan.listenup.client.features.admin.LibrarySettingsScreen
import com.calypsan.listenup.client.features.admin.UserPermissionsScreen
import com.calypsan.listenup.client.features.admin.categories.AdminCategoriesScreen
import com.calypsan.listenup.client.features.admin.collections.AdminCollectionsScreen
import com.calypsan.listenup.client.features.admin.organize.OrganizeSettingsScreen
import com.calypsan.listenup.client.features.shelf.CreateEditShelfScreen
import com.calypsan.listenup.client.presentation.admin.AdminCategoriesViewModel
import com.calypsan.listenup.client.presentation.admin.AdminCollectionsViewModel
import com.calypsan.listenup.client.presentation.admin.LibrarySettingsViewModel
import com.calypsan.listenup.client.presentation.admin.OrganizeSettingsViewModel
import com.calypsan.listenup.client.presentation.admin.UserPermissionsViewModel
import com.calypsan.listenup.client.presentation.shelf.CreateEditShelfUiState
import com.calypsan.listenup.client.presentation.shelf.CreateEditShelfViewModel
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A failure these screens hold in their state is on the error bus too, and the app's messages show that one. Each test
 * drives the real screen over its real view model, beside [AppMessages] as the app draws it, and counts every time the
 * reader is told.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ErrorsShownOnceTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val errors = ErrorBus()
    private val offline = AppResult.Failure(TransportError.NetworkUnavailable())

    /** The localized sentence, and the raw one the collections and shelf screens' states carry. */
    private val offlineTexts =
        ["Can't reach the server. Check your connection.", "No internet connection. Check your network."]

    private fun show(screen: @Composable () -> Unit) {
        val snackbars = SnackbarHostState()
        composeRule.setContent {
            ListenUpTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbars) {
                    Box {
                        screen()
                        AppMessages(
                            snackbarHostState = snackbars,
                            onReconnect = {},
                            modifier = Modifier.align(Alignment.BottomCenter),
                            errorBus = errors,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun showing(texts: List<String>) = texts.sumOf { composeRule.onAllNodesWithText(it).fetchSemanticsNodes().size }

    /** How many times one of [texts] comes up, watched until long after a snackbar shown behind another would have gone. */
    private fun timesShown(texts: List<String>): Int {
        composeRule.waitUntil(timeoutMillis = 5_000) { showing(texts) > 0 }
        var before = showing(texts)
        var times = before
        repeat(80) {
            composeRule.mainClock.advanceTimeBy(250)
            composeRule.waitForIdle()
            val now = showing(texts)
            times += (now - before).coerceAtLeast(0)
            before = now
        }
        before shouldBe 0
        return times
    }

    @Test
    fun `permissions that didn't save are said once`() {
        val admin: AdminRepository =
            mock {
                everySuspend { getUser("u1") } returns AppResult.Success(member)
                everySuspend { updateUser(any(), any(), any()) } returns offline
            }
        val instance: InstanceRepository = mock { everySuspend { getServerInfoOrNull(any()) } returns null }
        val viewModel = UserPermissionsViewModel("u1", admin, instance, errors)
        show { UserPermissionsScreen(viewModel, onBackClick = {}) }

        composeRule.runOnIdle {
            viewModel.requestRole(UserRole.ADMIN)
            viewModel.confirmAdminPromotion()
            viewModel.save()
        }

        timesShown(offlineTexts) shouldBe 1
    }

    @Test
    fun `a library scan that didn't start is said once`() {
        val admin: AdminRepository =
            mock {
                everySuspend { getLibrary() } returns AppResult.Success(library)
                everySuspend { triggerScan() } returns offline
            }
        val viewModel = LibrarySettingsViewModel(admin, errors)
        show { LibrarySettingsScreen(viewModel, onBackClick = {}) }

        composeRule.runOnIdle { viewModel.triggerScan() }

        timesShown(offlineTexts) shouldBe 1
    }

    @Test
    fun `a genre that wasn't deleted is said once`() {
        val genres: GenreRepository =
            mock {
                every { observeAll() } returns flowOf([])
                everySuspend { deleteGenre(any()) } returns offline
            }
        val permissions: PermissionsRepository = mock { every { observeCan(any()) } returns flowOf(true) }
        val viewModel = AdminCategoriesViewModel(genres, permissions, errors)
        show { AdminCategoriesScreen(viewModel, onBackClick = {}) }

        composeRule.runOnIdle { viewModel.deleteGenre("g1") }

        timesShown(offlineTexts) shouldBe 1
    }

    @Test
    fun `organizer rules that didn't save are said once`() {
        val organizer: OrganizeRepository =
            mock {
                everySuspend { getSettings() } returns AppResult.Success(OrganizeSettingsDto())
                everySuspend { resumeRun() } returns AppResult.Success(null)
                everySuspend { saveSettings(any()) } returns offline
            }
        val viewModel = OrganizeSettingsViewModel(organizer, errors)
        show { OrganizeSettingsScreen(viewModel, onBackClick = {}) }

        composeRule.runOnIdle { viewModel.saveRules() }

        timesShown(offlineTexts) shouldBe 1
    }

    @Test
    fun `a collection that wasn't deleted is said once`() {
        val collections: CollectionRepository =
            mock {
                every { observeCollections() } returns flowOf([])
                everySuspend { delete(any()) } returns offline
            }
        val viewModel = AdminCollectionsViewModel(collections, mock(), errors)
        show { AdminCollectionsScreen(viewModel, onBackClick = {}, onCollectionClick = {}) }

        composeRule.runOnIdle { viewModel.deleteCollection("c1") }

        timesShown(offlineTexts) shouldBe 1
    }

    @Test
    fun `a collection with no library to hold it is said once`() {
        val collections: CollectionRepository = mock { every { observeCollections() } returns flowOf([]) }
        val libraries: LibraryRepository = mock { every { observeAll() } returns flowOf([]) }
        val viewModel = AdminCollectionsViewModel(collections, libraries, errors)
        show { AdminCollectionsScreen(viewModel, onBackClick = {}, onCollectionClick = {}) }

        composeRule.runOnIdle { viewModel.createCollection("New") }

        timesShown(["Library not found.", "No library available"]) shouldBe 1
    }

    @Test
    fun `a shelf that wasn't created is said once, and the form stays`() {
        val shelves: ShelfRepository = mock { everySuspend { createShelf(any(), any(), any()) } returns offline }
        val viewModel = shelfViewModel(shelves)
        var backs = 0
        show { CreateEditShelfScreen(shelfId = null, onBack = { backs++ }, viewModel = viewModel) }

        composeRule.runOnIdle { viewModel.save("Cosy", "", isPrivate = false) }

        timesShown(offlineTexts) shouldBe 1
        backs shouldBe 0
        viewModel.state.value shouldBe CreateEditShelfUiState.Idle
    }

    @Test
    fun `a shelf that has gone is said once, and its form closes rather than opening empty`() {
        val shelves: ShelfRepository = mock { everySuspend { getById(any()) } returns null }
        val viewModel = shelfViewModel(shelves)
        var backs = 0
        show { CreateEditShelfScreen(shelfId = "s1", onBack = { backs++ }, viewModel = viewModel) }

        timesShown(["Shelf not found.", "Shelf not found"]) shouldBe 1
        backs shouldBe 1
    }

    private fun shelfViewModel(shelves: ShelfRepository) =
        CreateEditShelfViewModel(
            CreateShelfUseCase(shelves),
            UpdateShelfUseCase(shelves),
            DeleteShelfUseCase(shelves),
            shelves,
            errors,
        )

    private companion object {
        val member =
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
