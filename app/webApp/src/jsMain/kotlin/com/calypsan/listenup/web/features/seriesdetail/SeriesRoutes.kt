package com.calypsan.listenup.web.features.seriesdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.seriesedit.SeriesEditNavAction
import com.calypsan.listenup.core.BookId
import com.calypsan.listenup.web.design.ShowActionToast
import com.calypsan.listenup.web.features.nowplaying.PlaybackSession
import com.calypsan.listenup.web.features.seriesedit.OpenSeriesEdit
import com.calypsan.listenup.web.features.seriesedit.SeriesEditPage
import com.calypsan.listenup.web.nav.Router
import com.calypsan.listenup.web.nav.Routes
import com.calypsan.listenup.web.nav.rememberSession
import com.calypsan.listenup.web.shell.RouteContent

/**
 * The `/series/{id}` branch of [RouteContent], detail and form together.
 *
 * ⛔ The form is tested first. `/series/{id}` is a prefix of `/series/{id}/edit`, so a branch order
 * that asks "is this a series?" before "is this the form over one?" makes the form unreachable by
 * link — which is how it has to be ordered wherever these two live.
 */
@Composable
internal fun SeriesRouteContent(
    seriesId: String,
    editingSeriesId: String?,
    router: Router,
    openSeriesDetail: OpenSeriesDetail,
    openSeriesEdit: OpenSeriesEdit,
    playback: PlaybackSession,
    onActionToast: ShowActionToast,
) {
    if (editingSeriesId != null) {
        SeriesEditRoute(router = router, openSeriesEdit = openSeriesEdit, seriesId = editingSeriesId)
        return
    }

    val session = seriesDetailSession(seriesId, openSeriesDetail)
    // Bumped by Undo, so focus lands on the order it puts back rather than on the page, where the toast's
    // vanished button would otherwise leave it.
    var orderFocusRequest by remember(session) { mutableIntStateOf(0) }
    OrderFollowedToast(
        events = session.events,
        onActionToast = onActionToast,
        onUndo = { token ->
            session.onUndoChoice(token)
            orderFocusRequest++
        },
    )
    SeriesDetailPage(
        state = session.state.collectAsState().value,
        onEdit = { router.navigate(Routes.seriesEdit(seriesId)) },
        onOpenLibrary = { router.navigate(Routes.library) },
        onOpenBook = { id -> router.navigate(Routes.Book.detail(id)) },
        onPlayBook = { id -> playback.onPlayBook(BookId(id), null) },
        // Pushed, not popped to: Back from the ancestor still returns to this series.
        onOpenSeries = { id -> router.navigate(Routes.series(id)) },
        onOpenContributor = { id -> router.navigate(Routes.Contributor.detail(id)) },
        onToggleSection = session.onToggleSection,
        onChooseOrder = session.onChooseOrder,
        onToggleNotInOrder = session.onToggleNotInOrder,
        orderFocusRequest = orderFocusRequest,
        addSubSeries = session.addSubSeries.collectAsState().value,
        onAddSubSeriesEvent = session.onAddSubSeriesEvent,
    )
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

/**
 * Opens a Series Detail session for [seriesId] and collects it.
 */
@Composable
private fun seriesDetailSession(
    seriesId: String,
    openSeriesDetail: OpenSeriesDetail,
): SeriesDetailSession {
    val session = rememberSession(seriesId) { openSeriesDetail(seriesId) }
    return session
}
