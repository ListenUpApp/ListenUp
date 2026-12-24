package com.calypsan.listenup.client.design.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.api.error.TransportError
import com.calypsan.listenup.api.result.AppResult
import com.calypsan.listenup.client.design.theme.ListenUpTheme
import com.calypsan.listenup.client.domain.model.Contributor
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.repository.CollectionRepository
import com.calypsan.listenup.client.domain.repository.ContributorEditRepository
import com.calypsan.listenup.client.domain.repository.ContributorRepository
import com.calypsan.listenup.client.domain.repository.PermissionsRepository
import com.calypsan.listenup.client.domain.repository.PlaybackPositionRepository
import com.calypsan.listenup.client.domain.repository.ShelfRepository
import com.calypsan.listenup.client.domain.usecase.contributor.DeleteContributorUseCase
import com.calypsan.listenup.client.domain.usecase.shelf.CreateShelfUseCase
import com.calypsan.listenup.client.domain.usecase.shelf.DeleteShelfUseCase
import com.calypsan.listenup.client.domain.usecase.shelf.UpdateShelfUseCase
import com.calypsan.listenup.client.features.admin.collections.AdminCollectionsScreen
import com.calypsan.listenup.client.features.bookedit.BookEditScreen
import com.calypsan.listenup.client.features.bookedit.bookEditViewModel
import com.calypsan.listenup.client.features.contributordetail.ContributorDetailScreen
import com.calypsan.listenup.client.features.shelf.CreateEditShelfScreen
import com.calypsan.listenup.client.features.shell.ShellBottomBar
import com.calypsan.listenup.client.presentation.admin.AdminCollectionsViewModel
import com.calypsan.listenup.client.presentation.contributordetail.ContributorDetailViewModel
import com.calypsan.listenup.client.presentation.shelf.CreateEditShelfViewModel
import com.calypsan.listenup.client.testing.AtFontScale
import com.calypsan.listenup.client.testing.Windows
import com.calypsan.listenup.client.testing.noPicturesModule
import com.calypsan.listenup.core.ContributorId
import com.calypsan.listenup.core.error.ErrorBus
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import io.kotest.assertions.withClue
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.dsl.koinConfiguration
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.absoluteValue

private const val OFFER = "Playing from Ch 14 · 0:31"
private const val MINI_PLAYER = "mini player"
private val MiniPlayerHeight = 88.dp

/**
 * An offer that stays up must never keep anything from the listener: a screen's docked actions are above it, and a
 * screen's own messages take its place while they show.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = Windows.PHONE)
class StandingOfferTest {
    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun stop() {
        stopKoin()
    }

    private val standing = StandingOffer()
    private val messages = SnackbarHostState()
    private var isOverShell by mutableStateOf(false)

    /** [screen] as the app draws it: under the offer, with a mini player at the bottom unless the shell is up. */
    private fun show(
        fontScale: Float = 1f,
        screen: @Composable () -> Unit,
    ) {
        composeRule.setContent {
            AtFontScale(fontScale) {
                ListenUpTheme(dynamicColor = false) {
                    KoinApplication(koinConfiguration { modules(noPicturesModule()) }) {
                        CompositionLocalProvider(
                            LocalSnackbarHostState provides messages,
                            LocalStandingOffer provides standing,
                            LocalNowPlayingInsets provides WindowInsets(bottom = MiniPlayerHeight),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                StandingOfferArea(isShellUp = isOverShell, isAllowed = true, screens = screen)
                                if (!isOverShell) MiniPlayer(Modifier.align(Alignment.BottomCenter))
                            }
                        }
                    }
                }
            }
        }
        composeRule.runOnIdle {
            standing.replaceWith {
                showSnackbar(OFFER, actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Indefinite)
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun MiniPlayer(modifier: Modifier = Modifier) {
        Box(modifier.fillMaxWidth().height(MiniPlayerHeight).testTag(MINI_PLAYER))
    }

    private val SemanticsNodeInteraction.top: Dp get() = getUnclippedBoundsInRoot().top
    private val SemanticsNodeInteraction.bottom: Dp get() = getUnclippedBoundsInRoot().bottom
    private val offer get() = composeRule.onNodeWithText(OFFER)

    /** The offer is up, under [action] and over the mini player. */
    private fun offerStandsBelow(action: SemanticsNodeInteraction) {
        offer.assertIsDisplayed()
        action.assertIsDisplayed()
        action.bottom shouldBeLessThanOrEqualTo offer.top
        composeRule.onNodeWithText("Undo").bottom shouldBeLessThanOrEqualTo composeRule.onNodeWithTag(MINI_PLAYER).top
    }

    private fun showsInPlaceOfTheOffer(message: String) {
        composeRule.onNodeWithText(message).assertIsDisplayed()
        composeRule.onNodeWithText(message).bottom shouldBeLessThanOrEqualTo composeRule.onNodeWithTag(MINI_PLAYER).top
        offer.assertDoesNotExist()

        repeat(12) {
            composeRule.mainClock.advanceTimeBy(1_000)
            composeRule.waitForIdle()
        }
        composeRule.onNodeWithText(message).assertDoesNotExist()
        offer.assertIsDisplayed()
    }

    @Test
    fun `Save on Edit Book stays above the offer`() = saveStaysAboveTheOffer(fontScale = 1f)

    @Test
    fun `Save on Edit Book stays above the offer at the largest text`() = saveStaysAboveTheOffer(fontScale = 2f)

    private fun saveStaysAboveTheOffer(fontScale: Float) {
        val viewModel = bookEditViewModel()
        show(fontScale) { BookEditScreen(bookId = "b1", onBackClick = {}, viewModel = viewModel) }
        offerStandsBelow(composeRule.onNodeWithText("Save changes", ignoreCase = true))
    }

    @Test
    fun `a contributor that wasn't deleted is said in place of the offer`() = failedDeleteIsSaid(fontScale = 1f)

    @Test
    fun `a contributor that wasn't deleted is said in place of the offer at the largest text`() = failedDeleteIsSaid(fontScale = 2f)

    private fun failedDeleteIsSaid(fontScale: Float) {
        val viewModel = contributorViewModel(deleting = AppResult.Failure(TransportError.NetworkUnavailable()))
        show(fontScale) {
            ContributorDetailScreen(
                contributorId = "c1",
                onBackClick = {},
                onBookClick = {},
                onEditClick = {},
                onViewAllClick = { _, _ -> },
                onMatchDetailsClick = {},
                matchReceipt = { _, _ -> },
                viewModel = viewModel,
            )
        }
        composeRule.runOnIdle { viewModel.confirmDelete() }
        showsInPlaceOfTheOffer("Network error. Please check your connection and try again.")
    }

    @Test
    fun `the Collections page keeps its button above the offer`() = floatingButtonStaysAboveTheOffer(fontScale = 1f)

    @Test
    fun `the Collections page keeps its button above the offer at the largest text`() = floatingButtonStaysAboveTheOffer(fontScale = 2f)

    private fun floatingButtonStaysAboveTheOffer(fontScale: Float) {
        val viewModel = collectionsViewModel()
        show(fontScale) { AdminCollectionsScreen(viewModel, onBackClick = {}, onCollectionClick = {}) }
        offerStandsBelow(composeRule.onNodeWithContentDescription("Create collection"))
    }

    @Test
    fun `a page with a docked button shows its own message in place of the offer`() = ownMessageIsSeen(fontScale = 1f)

    @Test
    fun `a page with a docked button shows its own message in place of the offer at the largest text`() = ownMessageIsSeen(fontScale = 2f)

    private fun ownMessageIsSeen(fontScale: Float) {
        val own = SnackbarHostState()
        lateinit var scope: CoroutineScope
        show(fontScale) {
            scope = rememberCoroutineScope()
            ListenUpScaffold(snackbarHost = { SnackbarHost(own) }, bottomBar = { Text("Save") }) {
                Text("Page", Modifier.fillMaxSize().padding(it))
            }
        }
        offerStandsBelow(composeRule.onNodeWithText("Save"))

        composeRule.runOnIdle { val _ = scope.launch { own.showSnackbar("Saved") } }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Saved").bottom shouldBeLessThanOrEqualTo composeRule.onNodeWithText("Save").top
        showsInPlaceOfTheOffer("Saved")
        offerStandsBelow(composeRule.onNodeWithText("Save"))
    }

    @Test
    fun `a page without the app's scaffold scrolls its Save clear of the offer at the largest text`() {
        val shelves: ShelfRepository = mock()
        val viewModel =
            CreateEditShelfViewModel(
                CreateShelfUseCase(shelves),
                UpdateShelfUseCase(shelves),
                DeleteShelfUseCase(shelves),
                shelves,
                ErrorBus(),
            )
        show(fontScale = 2f) { CreateEditShelfScreen(shelfId = null, onBack = {}, viewModel = viewModel) }
        repeat(3) { composeRule.onRoot().performTouchInput { swipeUp() } }
        offerStandsBelow(composeRule.onAllNodesWithText("Create shelf", ignoreCase = true).onLast())
    }

    @Test
    fun `leaving the shell moves the one offer from above its bars to above the mini player, never showing two`() {
        isOverShell = true
        show {
            AnimatedContent(isOverShell) { isShell ->
                if (isShell) {
                    Scaffold(
                        bottomBar = {
                            ShellBottomBar(nowPlayingContent = { MiniPlayer() }) { Box(Modifier.height(80.dp)) }
                        },
                    ) { Text("Home", Modifier.fillMaxSize().padding(it)) }
                } else {
                    ListenUpScaffold(bottomBar = { Text("Save") }) { Text("Book", Modifier.fillMaxSize().padding(it)) }
                }
            }
        }
        offerStandsBelow(composeRule.onNodeWithText("Home"))
        var last = offer.top

        composeRule.mainClock.autoAdvance = false
        isOverShell = false
        repeat(90) { frame ->
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.onAllNodesWithText(OFFER).fetchSemanticsNodes().size shouldBe 1
            val now = offer.top
            withClue("frame $frame: from $last to $now") { (now - last).value.absoluteValue shouldBeLessThanOrEqualTo 24f }
            last = now
        }
        composeRule.mainClock.autoAdvance = true

        offerStandsBelow(composeRule.onNodeWithText("Save"))
    }

    private fun contributorViewModel(deleting: AppResult<Unit>): ContributorDetailViewModel {
        val contributors: ContributorRepository =
            mock {
                every { observeById(any()) } returns flowOf(Contributor(ContributorId("c1"), "Ray Porter"))
                every { observeRolesWithCountForContributor(any()) } returns flowOf([])
            }
        val edits: ContributorEditRepository = mock { everySuspend { deleteContributor(any()) } returns deleting }
        val permissions: PermissionsRepository = mock { every { observeCan(any()) } returns flowOf(true) }
        val positions: PlaybackPositionRepository =
            mock { every { observeAll() } returns flowOf(emptyMap()) }
        return ContributorDetailViewModel(
            contributorRepository = contributors,
            playbackPositionRepository = positions,
            seriesRepository = mock(),
            deleteContributorUseCase = DeleteContributorUseCase(edits),
            permissionsRepository = permissions,
            contributorEditRepository = edits,
            errorBus = ErrorBus(),
            availabilities = { flowOf(FeatureAvailability.Available) },
        )
    }

    private fun collectionsViewModel(): AdminCollectionsViewModel {
        val collections: CollectionRepository = mock { every { observeCollections() } returns flowOf([]) }
        return AdminCollectionsViewModel(collections, mock(), ErrorBus())
    }
}
