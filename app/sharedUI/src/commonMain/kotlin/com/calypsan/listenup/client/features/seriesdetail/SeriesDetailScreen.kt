package com.calypsan.listenup.client.features.seriesdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.window.core.layout.WindowSizeClass
import com.calypsan.listenup.client.design.components.DetailUnavailable
import com.calypsan.listenup.client.design.components.FloatingBackButton
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.components.SegmentGap
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.model.BookListItem
import com.calypsan.listenup.client.features.contributors.FullCastSheet
import com.calypsan.listenup.client.features.readingorder.PartSheet
import com.calypsan.listenup.client.features.readingorder.PartStarterMessages
import com.calypsan.listenup.client.features.seriesdetail.components.NewReadingOrderDialog
import com.calypsan.listenup.client.features.seriesdetail.components.SeriesBookLayout
import com.calypsan.listenup.client.features.seriesdetail.components.SeriesBookListActions
import com.calypsan.listenup.client.features.seriesdetail.components.SeriesOrderSheet
import com.calypsan.listenup.client.features.seriesdetail.components.StickyHeadings
import com.calypsan.listenup.client.features.seriesdetail.components.SubSeriesSection
import com.calypsan.listenup.client.features.seriesdetail.components.seriesBookList
import com.calypsan.listenup.client.features.seriesedit.components.AddSubSeriesSheet
import com.calypsan.listenup.client.presentation.readingorder.PartStarterViewModel
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailViewModel
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderList
import com.calypsan.listenup.client.presentation.seriesedit.AddSubSeriesEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.job
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_authors
import listenup.composeapp.generated.resources.book_detail_cast_count_authors
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

/**
 * Series detail — a color-blocked hero with the expressive fanned cover deck, a "Continue"
 * action, and a numbered "Books in series" list with per-book progress.
 *
 * Adapts by width:
 * - Narrow: one scrolling column (hero → continue → numbered list).
 * - Wide: a fixed hero panel beside a two-column book grid.
 */
@Composable
fun SeriesDetailScreen(
    seriesId: String,
    onBackClick: () -> Unit,
    onBookClick: (String) -> Unit,
    /** Continue: plays the book from its saved place, as Home and Library do. */
    onPlayBook: (String) -> Unit,
    onEditClick: (String) -> Unit,
    onContributorClick: (String) -> Unit,
    /** Opens another series — a breadcrumb crumb, a sub-series card, a group heading. Pushed, so Back returns here. */
    onSeriesClick: (String) -> Unit,
    /** Opens a reading order's editor, over this page. */
    onEditOrder: (orderId: String) -> Unit,
    /** Outlives this page, so that following a new order can still be undone in its editor. */
    messageScope: CoroutineScope,
    /** A reading order to show without following it; null for the one the reader follows here. */
    lookAtOrderId: String?,
    viewModel: SeriesDetailViewModel = koinViewModel(),
    partStarter: PartStarterViewModel = koinViewModel(),
) {
    val look = rememberSeriesPageLook(seriesId, lookAtOrderId)
    SeriesOrderMessages(
        seriesId = seriesId,
        events = remember(viewModel, look) { viewModel.events.ending(look) },
        orderMade = viewModel.orderMade,
        onUndo = viewModel::undoChoice,
        onOrderMade = onEditOrder,
        messageScope = messageScope,
        undoLifetime = viewModel.viewModelScope.coroutineContext.job,
    )

    PartStarterMessages(partStarter.events)
    var openPart by rememberSaveable { mutableStateOf<String?>(null) }

    val state by viewModel.state.collectAsStateWithLifecycle()
    OpenSeriesPage(
        seriesId = seriesId,
        lookAtOrderId = lookAtOrderId,
        look = look,
        state = state,
        onLoad = viewModel::loadSeries,
        onLookAt = viewModel::lookAtOrder,
    )
    val addSubSeries by viewModel.addSubSeries.collectAsStateWithLifecycle()

    // The series-authors roster sheet, opened from the folded "{lead}, N other authors" hero line.
    var showAuthorsSheet by remember { mutableStateOf(false) }

    // Immersive: let the color hero bleed behind the status bar (HeroNavRow self-insets its controls).
    ListenUpScaffold(contentWindowInsets = WindowInsets(left = 0, top = 0, right = 0, bottom = 0)) { paddingValues ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
        ) {
            when (val current = state) {
                SeriesDetailUiState.Idle, SeriesDetailUiState.Loading -> {
                    ListenUpLoadingIndicator(modifier = Modifier.align(Alignment.Center))
                    FloatingBackButton(onBackClick = onBackClick, modifier = Modifier.align(Alignment.TopStart))
                }

                // Live state, not a failed fetch: the series is not in the library (yet). It arrives on its own.
                is SeriesDetailUiState.Error -> {
                    DetailUnavailable(message = current.message, onBack = onBackClick, onRetry = null)
                }

                is SeriesDetailUiState.Ready -> {
                    val hierarchy =
                        SeriesPageHierarchyActions(
                            onSeriesClick = onSeriesClick,
                            // It plays at once: Undo is the answer when that loses a place in the book.
                            onPlayPart = { partStarter.play(it, askFirst = false) },
                            onOpenPart = { openPart = it },
                            onToggleSection = viewModel::toggleSection,
                            onAddSubSeries = { viewModel.onAddSubSeriesEvent(AddSubSeriesEvent.Opened) },
                            onChooseOrder = viewModel::chooseOrder,
                            onToggleNotInOrder = viewModel::toggleNotInOrder,
                            onOpenNewOrder = viewModel::openNewOrder,
                            onCreateOrder = viewModel::createOrder,
                            onClearNewOrderError = viewModel::clearNewOrderError,
                            onDismissNewOrder = viewModel::dismissNewOrder,
                            onEditOrder = onEditOrder,
                        )
                    SeriesDetailContent(
                        state = current,
                        onBackClick = onBackClick,
                        onBookClick = onBookClick,
                        onPlayBook = onPlayBook,
                        onContributorClick = onContributorClick,
                        onShowAuthors = { showAuthorsSheet = true },
                        onEditClick = { onEditClick(seriesId) },
                        hierarchy = hierarchy,
                    )

                    openPart?.let { entryId ->
                        PartSheet(
                            entryId = entryId,
                            book = current.bookOfEntry(entryId),
                            onPlay = { partStarter.play(entryId, askFirst = false) },
                            onStartOver = { partStarter.startOver(entryId) },
                            onOpenBook = onBookClick,
                            onDismiss = { openPart = null },
                        )
                    }

                    AddSubSeriesSheet(state = addSubSeries, onEvent = viewModel::onAddSubSeriesEvent)

                    if (showAuthorsSheet && current.seriesAuthors.isNotEmpty()) {
                        FullCastSheet(
                            title = stringResource(Res.string.book_detail_authors),
                            countText =
                                stringResource(
                                    Res.string.book_detail_cast_count_authors,
                                    current.seriesAuthors.size,
                                ),
                            contributors = current.seriesAuthors,
                            onContributorClick = onContributorClick,
                            onDismiss = { showAuthorsSheet = false },
                        )
                    }
                }
            }
        }
    }
}

private fun SeriesDetailUiState.Ready.bookOfEntry(entryId: String): BookListItem? =
    (order.list as? SeriesOrderList.Numbered)?.rows?.firstOrNull { it.entryId == entryId }?.book

// region layouts

/** What a series page's hierarchy and order parts do: open another series, fold a group, pick or make an order. */
internal data class SeriesPageHierarchyActions(
    val onSeriesClick: (String) -> Unit = {},
    val onPlayPart: (entryId: String) -> Unit = {},
    val onOpenPart: (entryId: String) -> Unit = {},
    val onToggleSection: (String) -> Unit = {},
    val onAddSubSeries: () -> Unit = {},
    val onChooseOrder: (SeriesOrderChoiceUi) -> Unit = {},
    val onToggleNotInOrder: () -> Unit = {},
    val onOpenNewOrder: () -> Unit = {},
    val onCreateOrder: (name: String) -> Unit = {},
    val onClearNewOrderError: () -> Unit = {},
    val onDismissNewOrder: () -> Unit = {},
    val onEditOrder: (orderId: String) -> Unit = {},
    val onOpenOrders: () -> Unit = {},
) {
    fun bookListActions(onBookClick: (String) -> Unit) =
        SeriesBookListActions(
            onBookClick = onBookClick,
            onPartClick = onOpenPart,
            onSeriesClick = onSeriesClick,
            onToggleSection = onToggleSection,
            onChooseOrder = onChooseOrder,
            onToggleNotInOrder = onToggleNotInOrder,
            onOpenOrders = onOpenOrders,
            onNewOrder = onOpenNewOrder,
            onEditOrder = onEditOrder,
        )
}

/**
 * The page as the window's width has it, one column or the hero beside a grid of books, with the sheet of orders and
 * the "New reading order" dialog over it. Both are here, above the layouts: the sheet's button scrolls, and turning the
 * device can swap the layout or put the button off screen, which must not close what it opened.
 */
@Composable
internal fun SeriesDetailContent(
    state: SeriesDetailUiState.Ready,
    onBackClick: () -> Unit,
    onBookClick: (String) -> Unit,
    onPlayBook: (String) -> Unit,
    onContributorClick: (String) -> Unit,
    onShowAuthors: () -> Unit,
    onEditClick: () -> Unit,
    hierarchy: SeriesPageHierarchyActions = SeriesPageHierarchyActions(),
) {
    val isWide =
        currentWindowAdaptiveInfoV2().windowSizeClass.isWidthAtLeastBreakpoint(
            WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND,
        )
    val haptics = LocalHaptics.current
    var isOrderSheetOpen by rememberSaveable { mutableStateOf(false) }
    val page = hierarchy.copy(onOpenOrders = { isOrderSheetOpen = true })
    if (isWide) {
        WideSeriesDetailContent(
            state = state,
            onBackClick = onBackClick,
            onBookClick = onBookClick,
            onPlayBook = onPlayBook,
            onContributorClick = onContributorClick,
            onShowAuthors = onShowAuthors,
            onEditClick = onEditClick,
            hierarchy = page,
        )
    } else {
        NarrowSeriesDetailContent(
            state = state,
            onBackClick = onBackClick,
            onBookClick = onBookClick,
            onPlayBook = onPlayBook,
            onContributorClick = onContributorClick,
            onShowAuthors = onShowAuthors,
            onEditClick = onEditClick,
            hierarchy = page,
        )
    }

    if (isOrderSheetOpen) {
        SeriesOrderSheet(
            state = state,
            onChoose = { choice ->
                isOrderSheetOpen = false
                haptics.press()
                hierarchy.onChooseOrder(choice)
            },
            onNewOrder = {
                isOrderSheetOpen = false
                hierarchy.onOpenNewOrder()
            },
            onEditOrder = { orderId ->
                isOrderSheetOpen = false
                hierarchy.onEditOrder(orderId)
            },
            onDismiss = { isOrderSheetOpen = false },
        )
    }
    state.newOrder?.let { newOrder ->
        NewReadingOrderDialog(
            state = newOrder,
            seriesName = state.seriesName,
            onCreate = hierarchy.onCreateOrder,
            onNameEdited = hierarchy.onClearNewOrderError,
            onDismiss = hierarchy.onDismissNewOrder,
        )
    }
}

@Composable
internal fun NarrowSeriesDetailContent(
    state: SeriesDetailUiState.Ready,
    onBackClick: () -> Unit,
    onBookClick: (String) -> Unit,
    onPlayBook: (String) -> Unit,
    onContributorClick: (String) -> Unit,
    onShowAuthors: () -> Unit,
    onEditClick: () -> Unit,
    hierarchy: SeriesPageHierarchyActions = SeriesPageHierarchyActions(),
    stickyTopInset: Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
) {
    val gridState = rememberLazyGridState()
    // The rows of a reading order are one joined group, and a grid has one spacing for everything: with those rows
    // close together, the items that aren't rows make up the difference themselves.
    val isJoined = state.order.list is SeriesOrderList.Numbered
    val spacing = if (isJoined) SegmentGap else NARROW_ITEM_GAP
    val madeUp = NARROW_ITEM_GAP - spacing
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(1),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(spacing),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(key = "hero", span = { GridItemSpan(maxLineSpan) }, contentType = "hero") {
            SeriesColorHero(
                state = state,
                onBackClick = onBackClick,
                onContributorClick = onContributorClick,
                onShowAuthors = onShowAuthors,
                onEditClick = onEditClick.takeIf { state.canEditMetadata },
                onSeriesClick = hierarchy.onSeriesClick,
            )
        }
        item(key = "continue", span = { GridItemSpan(maxLineSpan) }, contentType = "continue") {
            ContinueButton(
                state = state,
                onPlayBook = onPlayBook,
                onPlayPart = hierarchy.onPlayPart,
                modifier = Modifier.padding(top = madeUp).padding(horizontal = Spacing.lg, vertical = 6.dp),
            )
        }
        subSeriesItem(state, hierarchy, Modifier.padding(top = madeUp).padding(horizontal = 14.dp, vertical = 6.dp))
        seriesBookList(
            state = state,
            layout = SeriesBookLayout.Rows,
            actions = hierarchy.bookListActions(onBookClick),
            gutter = 14.dp,
            sticky = StickyHeadings(gridState, stickyTopInset),
            headingGap = madeUp,
        )
    }
}

/** The "Sub-series" cards, on a page that has any (or an editor, who can add the first). */
private fun LazyGridScope.subSeriesItem(
    state: SeriesDetailUiState.Ready,
    hierarchy: SeriesPageHierarchyActions,
    modifier: Modifier,
) {
    if (state.childSeries.isEmpty() && !state.canEditMetadata) return
    item(key = "sub-series", span = { GridItemSpan(maxLineSpan) }, contentType = "sub-series") {
        SubSeriesSection(
            childSeries = state.childSeries,
            canAddSubSeries = state.canEditMetadata,
            isOnline = state.isOnline,
            onSeriesClick = hierarchy.onSeriesClick,
            onAddSubSeries = hierarchy.onAddSubSeries,
            modifier = modifier,
        )
    }
}

@Composable
internal fun WideSeriesDetailContent(
    state: SeriesDetailUiState.Ready,
    onBackClick: () -> Unit,
    onBookClick: (String) -> Unit,
    onPlayBook: (String) -> Unit,
    onContributorClick: (String) -> Unit,
    onShowAuthors: () -> Unit,
    onEditClick: () -> Unit,
    hierarchy: SeriesPageHierarchyActions = SeriesPageHierarchyActions(),
) {
    val gridState = rememberLazyGridState()
    // The grid starts below the page's 20 dp margin; a heading pins below whatever of the status bar
    // still reaches past it.
    val stickyTopInset =
        (WindowInsets.statusBars.asPaddingValues().calculateTopPadding() - WIDE_PAGE_MARGIN).coerceAtLeast(0.dp)
    Row(
        modifier = Modifier.fillMaxSize().padding(WIDE_PAGE_MARGIN),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Left: color-blocked hero panel with the Continue action pinned at the bottom. A proportional
        // width (not a fixed 420 dp) leaves the book grid real room on foldable inner displays.
        Box(
            modifier =
                Modifier
                    .weight(0.4f)
                    .fillMaxHeight()
                    .clip(MaterialTheme.shapes.large)
                    .background(MaterialTheme.colorScheme.primaryContainer),
        ) {
            HeroBlob(modifier = Modifier.align(Alignment.TopEnd).offset(x = 60.dp, y = (-60).dp).size(240.dp))
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HeroActionRow(onBackClick = onBackClick, onEditClick = onEditClick.takeIf { state.canEditMetadata })
                Spacer(Modifier.height(8.dp))
                HeroBody(
                    state = state,
                    onContributorClick = onContributorClick,
                    onShowAuthors = onShowAuthors,
                    onSeriesClick = hierarchy.onSeriesClick,
                )
                Spacer(Modifier.height(Spacing.xl))
                ContinueButton(
                    state = state,
                    onPlayBook = onPlayBook,
                    onPlayPart = hierarchy.onPlayPart,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // Right: "Books in series" as a cover-card grid that flows with width (2 columns on a
        // foldable, more on desktop) — reads as a shelf rather than crushing the horizontal rows.
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 156.dp),
            contentPadding = PaddingValues(4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(0.6f).fillMaxHeight(),
            state = gridState,
        ) {
            subSeriesItem(state, hierarchy, Modifier.padding(bottom = 8.dp))
            seriesBookList(
                state = state,
                layout = SeriesBookLayout.Cards,
                actions = hierarchy.bookListActions(onBookClick),
                gutter = 0.dp,
                sticky = StickyHeadings(gridState, stickyTopInset),
            )
        }
    }
}

private val NARROW_ITEM_GAP = 10.dp
private val WIDE_PAGE_MARGIN = 20.dp

// endregion
