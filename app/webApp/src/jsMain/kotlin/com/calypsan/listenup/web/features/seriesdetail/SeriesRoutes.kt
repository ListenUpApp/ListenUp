package com.calypsan.listenup.web.features.seriesdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesedit.SeriesEditNavAction
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.web.WebGraph
import com.calypsan.listenup.web.design.ShowActionToast
import com.calypsan.listenup.web.features.nowplaying.PlaybackSession
import com.calypsan.listenup.web.features.readingorder.PartDialog
import com.calypsan.listenup.web.features.readingorder.PartDialogActions
import com.calypsan.listenup.web.features.readingorder.PartStarterSession
import com.calypsan.listenup.web.features.readingorder.ReadingOrderEditorRoute
import com.calypsan.listenup.web.features.seriesedit.OpenSeriesEdit
import com.calypsan.listenup.web.features.seriesedit.SeriesEditPage
import com.calypsan.listenup.web.nav.Route
import com.calypsan.listenup.web.nav.Router
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.web.nav.editTargetOf
import com.calypsan.listenup.web.nav.editedOrderId
import com.calypsan.listenup.web.nav.lookedAtOrderId
import com.calypsan.listenup.web.nav.rememberSession
import com.calypsan.listenup.web.shell.RouteContent
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first

/**
 * The `/series/{id}` branch of [RouteContent]: the page, the form over it, and the editor of one of its orders.
 *
 * ⛔ The form is tested first. `/series/{id}` is a prefix of `/series/{id}/edit`, so a branch order
 * that asks "is this a series?" before "is this the form over one?" makes the form unreachable by
 * link — which is how it has to be ordered wherever these two live.
 *
 * An order's editor keeps the series' own session open behind it. Making an order also follows it, and the way to undo
 * that has to last into the editor the new order opens in.
 */
@Composable
internal fun SeriesRouteContent(
    seriesId: String,
    route: Route,
    router: Router,
    graph: WebGraph,
    playback: PlaybackSession,
    partStarter: PartStarterSession,
    onToast: (String) -> Unit,
    onActionToast: ShowActionToast,
) {
    val editingSeriesId = route.editTargetOf(seriesId)
    if (editingSeriesId != null) {
        SeriesEditRoute(router = router, openSeriesEdit = graph.openSeriesEdit, seriesId = editingSeriesId)
        return
    }

    val look = rememberSeriesLook(seriesId, route)
    val session = seriesDetailSession(seriesId, route, look, graph.openSeriesDetail)
    val editedOrderId = route.editedOrderId()
    // Bumped by Undo, so focus lands on the order it puts back, or on the editor's title, rather than on the page, where
    // the toast's vanished button would otherwise leave it. Each page counts its own.
    var focusRequest by remember(session, editedOrderId) { mutableIntStateOf(0) }
    val endLook = { followed: SeriesOrderChoiceUi? ->
        // The pressed Follow goes with the note, so focus moves on to the order it followed. An end the reader didn't
        // bring about here leaves focus where it is.
        if (look.end(router, seriesId, followed)) focusRequest++
    }
    OrderFollowedToast(
        events = session.events,
        state = session.state,
        onActionToast = onActionToast,
        // Whatever the address asked for, it is out of date: the order may have been followed, or gone, all along.
        onFollowed = { choice -> if (router.current.lookedAtOrderId() != null) endLook(choice) },
        onUndo = { token ->
            session.onUndoChoice(token)
            focusRequest++
        },
    )
    EndLookOnceOver(look, session, router, onOver = endLook)
    OpenOrderOnceMade(session, router)
    if (editedOrderId != null) OrderUnderItsOwnSeries(session, seriesId, editedOrderId, router)
    if (editedOrderId != null) {
        ReadingOrderEditorRoute(
            seriesId = seriesId,
            orderId = editedOrderId,
            router = router,
            openReadingOrderEditor = graph.openReadingOrderEditor,
            onToast = onToast,
            onActionToast = onActionToast,
            titleFocusRequest = focusRequest,
        )
        return
    }
    var openedPart by remember(session) { mutableStateOf<OrderedBookRow?>(null) }
    SeriesDetailPage(
        state = session.state.collectAsState().value,
        onEdit = { router.navigate(Routes.seriesEdit(seriesId)) },
        onOpenLibrary = { router.navigate(Routes.library) },
        onOpenBook = { id -> router.navigate(Routes.Book.detail(id)) },
        onPlayBook = { id -> playback.onPlayBook(BookId(id), null) },
        onPlayPart = partStarter.onPlay,
        onOpenPart = { openedPart = it },
        // Pushed, not popped to: Back from the ancestor still returns to this series.
        onOpenSeries = { id -> router.navigate(Routes.series(id)) },
        onOpenContributor = { id -> router.navigate(Routes.Contributor.detail(id)) },
        onToggleSection = session.onToggleSection,
        onChooseOrder = { choice ->
            // The address names an order the page can't show, or already follows: the pick is what counts from here.
            if (look.onPick(choice) && route.lookedAtOrderId() != null) endLook(null)
            session.onChooseOrder(choice)
        },
        onToggleNotInOrder = session.onToggleNotInOrder,
        onOpenNewOrder = session.onOpenNewOrder,
        onCreateOrder = session.onCreateOrder,
        onClearNewOrderError = session.onClearNewOrderError,
        onDismissNewOrder = session.onDismissNewOrder,
        onEditOrder = { orderId, madeFor -> router.navigate(Routes.seriesOrder(madeFor, orderId)) },
        orderFocusRequest = focusRequest,
        addSubSeries = session.addSubSeries.collectAsState().value,
        onAddSubSeriesEvent = session.onAddSubSeriesEvent,
    )
    openedPart?.let { row ->
        val close = { openedPart = null }
        PartDialog(
            entryId = row.entryId,
            book = row.book,
            openPartDialog = graph.openPartDialog,
            actions =
                PartDialogActions(
                    onPlay = {
                        partStarter.onPlay(row.entryId)
                        close()
                    },
                    onStartOver = {
                        partStarter.onStartOver(row.entryId)
                        close()
                    },
                    onOpenBook = { id ->
                        close()
                        router.navigate(Routes.Book.detail(id))
                    },
                    onClose = close,
                ),
        )
    }
}

/** Opens the editor of an order the reader has just made, to choose its books. */
@Composable
private fun OpenOrderOnceMade(
    session: SeriesDetailSession,
    router: Router,
) {
    LaunchedEffect(session) {
        session.orderMade.collect { made ->
            // The dialog has to be gone, and have given focus back, for the editor's title to take it.
            session.state.first { (it as? SeriesDetailUiState.Ready)?.newOrder == null }
            repeat(2) { withFrameNanos { } }
            router.navigate(Routes.seriesOrder(made.seriesId, made.orderId))
        }
    }
}

/**
 * An order's editor lives under the series the order was made for, which an old or hand-typed address may not name. The
 * series page lists each order under the series it was made for, so once it is read, the address is put right.
 */
@Composable
private fun OrderUnderItsOwnSeries(
    session: SeriesDetailSession,
    seriesId: String,
    orderId: String,
    router: Router,
) {
    LaunchedEffect(session, orderId) {
        val page = session.state.filterIsInstance<SeriesDetailUiState.Ready>().first()
        val owner =
            page.order.groups
                .firstOrNull { group -> group.options.any { it.orderId == orderId } }
                ?.seriesId
        if (owner != null && owner != seriesId) router.replace(Routes.seriesOrder(owner, orderId))
    }
}

/**
 * Opens a Series Edit session for [seriesId], collects it, and answers the navigation it asks for.
 */
@Composable
private fun SeriesEditRoute(
    router: Router,
    openSeriesEdit: OpenSeriesEdit,
    seriesId: String,
) {
    val session = rememberSession(seriesId) { openSeriesEdit(seriesId) }

    LaunchedEffect(session) {
        session.navActions.collect { action ->
            when (action) {
                // A saved form and a cancelled one both leave the same way — this ViewModel has no
                // separate SaveSuccess, so the series' own page is where both land.
                // The page already asked about a draft, or it was saved: do not ask twice.
                SeriesEditNavAction.NavigateBack -> {
                    router.navigate(Routes.series(seriesId), force = true)
                }

                // ⛔ `replace`, not `navigate`. The merge deletes the series being edited, so a
                // pushed entry would send Back to the editor of a series that no longer exists.
                is SeriesEditNavAction.NavigateToMerged -> {
                    router.replace(Routes.series(action.seriesId.value))
                }
            }
        }
    }

    SeriesEditPage(
        state = session.state.collectAsState().value,
        mergeCandidates = session.mergeCandidates.collectAsState().value,
        mergeHistory = session.mergeHistory.collectAsState().value,
        onEvent = session.onEvent,
        onMergeQuery = session.onMergeQuery,
        parentPickerRows = session.parentPickerRows.collectAsState().value,
        addSubSeries = session.addSubSeries.collectAsState().value,
        onAddSubSeriesEvent = session.onAddSubSeriesEvent,
    )
}
