package com.calypsan.listenup.client.features.listeninghistory

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.calypsan.listenup.client.design.TwoPaneMinWidth
import com.calypsan.listenup.client.design.components.ContentSheet
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.components.ListenUpTopAppBar
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.history.HistoryBook
import com.calypsan.listenup.client.domain.history.HistoryDay
import com.calypsan.listenup.client.domain.history.HistoryDetail
import com.calypsan.listenup.client.domain.history.HistoryPlace
import com.calypsan.listenup.client.presentation.history.ListeningHistoryUiState
import com.calypsan.listenup.client.presentation.history.ListeningHistoryViewModel
import kotlinx.coroutines.CoroutineScope
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.history_detail_a11y
import listenup.composeapp.generated.resources.history_title
import listenup.composeapp.generated.resources.history_your_listening
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

private val DetailPaneWidth = 440.dp

/** What the history screen can be asked to do. */
@Immutable
internal data class ListeningHistoryActions(
    val onBack: () -> Unit,
    /** Opens the sitting with this key. */
    val onOpen: (key: String) -> Unit,
    /** Closes the opened sitting. */
    val onClose: () -> Unit,
    /** Plays a book from a place in it. */
    val onPlay: (HistoryPlace) -> Unit,
    /** Opens everything listened to of one book. */
    val onOpenBookHistory: (bookId: String) -> Unit,
    val onRetry: () -> Unit,
    val onGoToLibrary: () -> Unit,
)

/**
 * The listener's history by day, or one book's when [bookId] is set.
 *
 * @param openAt the day to open at, ISO-8601, or null for the newest.
 * @param messageScope a scope that outlives this screen, for the snackbar that takes a jump back.
 */
@Composable
fun ListeningHistoryScreen(
    bookId: String?,
    openAt: String?,
    onBack: () -> Unit,
    onOpenBookHistory: (bookId: String) -> Unit,
    onGoToLibrary: () -> Unit,
    messageScope: CoroutineScope,
    viewModel: ListeningHistoryViewModel = koinViewModel(parameters = { parametersOf(bookId, openAt) }),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    HistoryJumpSnackbar(events = viewModel.events, messageScope = messageScope)
    ListeningHistoryContent(
        state = state,
        isOneBook = bookId != null,
        actions =
            ListeningHistoryActions(
                onBack = onBack,
                onOpen = viewModel::open,
                onClose = viewModel::close,
                onPlay = { place -> viewModel.playFrom(place, askFirst = false) },
                onOpenBookHistory = onOpenBookHistory,
                onRetry = viewModel::retry,
                onGoToLibrary = onGoToLibrary,
            ),
    )
}

/**
 * The screen without its view model. An opened sitting is a sheet over the list, or a pane beside it from
 * [TwoPaneMinWidth], so turning the device keeps it open in the other form.
 */
@Composable
internal fun ListeningHistoryContent(
    state: ListeningHistoryUiState,
    isOneBook: Boolean,
    actions: ListeningHistoryActions,
    modifier: Modifier = Modifier,
) {
    ListenUpScaffold(
        modifier = modifier,
        topBar = {
            ListenUpTopAppBar(
                title = stringResource(if (isOneBook) Res.string.history_your_listening else Res.string.history_title),
                subtitle = if (isOneBook) (state as? ListeningHistoryUiState.Ready)?.bookLine() else null,
                // A long title gives way: the totals at the end say what no other line does.
                subtitleOverflow = TextOverflow.MiddleEllipsis,
                onBack = actions.onBack,
            )
        },
    ) { innerPadding ->
        val body = Modifier.fillMaxSize().padding(innerPadding)
        when (state) {
            ListeningHistoryUiState.Loading -> {
                HistorySkeleton(showsBook = !isOneBook, modifier = body.padding(horizontal = Spacing.lg))
            }

            ListeningHistoryUiState.Empty -> {
                HistoryEmpty(onGoToLibrary = actions.onGoToLibrary, modifier = body)
            }

            ListeningHistoryUiState.Error -> {
                HistoryError(onRetry = actions.onRetry, modifier = body)
            }

            is ListeningHistoryUiState.Ready -> {
                HistoryPanes(state = state, isOneBook = isOneBook, actions = actions, modifier = body)
            }
        }
    }
}

@Composable
private fun HistoryPanes(
    state: ListeningHistoryUiState.Ready,
    isOneBook: Boolean,
    actions: ListeningHistoryActions,
    modifier: Modifier = Modifier,
) {
    val formats = rememberHistoryFormats(today = state.today, timeZone = state.timeZone)
    val isTwoPane = LocalWindowInfo.current.containerDpSize.width >= TwoPaneMinWidth
    val opened = state.opened
    val selectedKey = if (isTwoPane) opened?.run { sitting.key } else null
    Row(modifier) {
        HistoryList(
            state = state,
            formats = formats,
            selectedKey = selectedKey,
            showsBook = !isOneBook,
            onOpen = actions.onOpen,
            sideMargin = if (isTwoPane) Spacing.xl else Spacing.lg,
            modifier = Modifier.weight(1f),
        )
        if (isTwoPane && opened != null) {
            DetailPane(sittingKey = opened.sitting.key) {
                OpenedSitting(
                    state = state,
                    opened = opened,
                    formats = formats,
                    isOneBook = isOneBook,
                    actions = actions,
                    onPlay = actions.onPlay,
                )
            }
        }
    }
    if (!isTwoPane && opened != null) {
        ContentSheet(label = stringResource(Res.string.history_detail_a11y), onDismiss = actions.onClose) {
            OpenedSitting(
                state = state,
                opened = opened,
                formats = formats,
                isOneBook = isOneBook,
                actions = actions,
                onPlay = { place ->
                    actions.onPlay(place)
                    // The snackbar that takes the jump back is drawn under a sheet.
                    actions.onClose()
                },
            )
        }
    }
}

@Composable
private fun OpenedSitting(
    state: ListeningHistoryUiState.Ready,
    opened: HistoryDetail,
    formats: HistoryFormats,
    isOneBook: Boolean,
    actions: ListeningHistoryActions,
    onPlay: (HistoryPlace) -> Unit,
) {
    val key = opened.sitting.key
    SittingDetail(
        detail = opened,
        date = remember(state.days, key) { state.days.dateOf(key) },
        formats = formats,
        actions =
            SittingDetailActions(
                onPlay = onPlay,
                onOpenBookHistory = actions.onOpenBookHistory.takeUnless { isOneBook },
            ),
    )
}

/** The opened sitting beside the list, as tall as it needs to be. It starts at its top for each [sittingKey]. */
@Composable
private fun DetailPane(
    sittingKey: String,
    content: @Composable () -> Unit,
) {
    val label = stringResource(Res.string.history_detail_a11y)
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier =
            Modifier
                .padding(top = Spacing.lg, end = Spacing.xl, bottom = Spacing.lg)
                .width(DetailPaneWidth)
                .semantics { paneTitle = label },
    ) {
        key(sittingKey) {
            Row(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(Spacing.xl)) { content() }
        }
    }
}

/** "The Long Orbit · 14 sittings · 7h 55m", for one book's history. */
@Composable
private fun ListeningHistoryUiState.Ready.bookLine(): String {
    val totals = totalsText(totals)
    val title = remember(days) { days.firstNotNullOfOrNull { it.anyBookTitle() } }
    return listOfNotNull(title, totals).joinToString(FACT_SEPARATOR)
}

private fun HistoryDay.anyBookTitle(): String? =
    (sittings + brief).firstNotNullOfOrNull { (it.book as? HistoryBook.InLibrary)?.title }

/** The day that lists the sitting [key]. */
private fun List<HistoryDay>.dateOf(key: String): String? =
    firstOrNull { day -> day.sittings.any { it.key == key } || day.brief.any { it.key == key } }?.date
