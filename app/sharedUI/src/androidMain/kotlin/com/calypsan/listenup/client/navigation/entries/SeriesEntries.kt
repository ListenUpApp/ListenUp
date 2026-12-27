package com.calypsan.listenup.client.navigation.entries

import com.calypsan.listenup.client.navigation.tvRoutes
import androidx.compose.material3.SnackbarHostState
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.calypsan.listenup.client.design.components.showInstead
import com.calypsan.listenup.client.design.transitions.HeroEntry
import com.calypsan.listenup.client.navigation.BookDetail
import com.calypsan.listenup.client.navigation.ContributorDetail
import com.calypsan.listenup.client.navigation.ListDetailScene
import com.calypsan.listenup.client.navigation.ReadingOrderEdit
import com.calypsan.listenup.client.navigation.SeriesDetail
import com.calypsan.listenup.client.navigation.SeriesEdit
import com.calypsan.listenup.client.navigation.navigateFrom
import com.calypsan.listenup.client.navigation.popFrom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.series_order_deleted
import org.jetbrains.compose.resources.getString

/**
 * Series navigation entries.
 *
 * @param scope outlives every screen here: for what is still being said when the screen that did it has gone.
 */
internal fun EntryProviderScope<NavKey>.seriesEntries(
    backStack: NavBackStack<NavKey>,
    scope: CoroutineScope,
    snackbarHostState: SnackbarHostState,
    onPlayBook: (String) -> Unit,
) {
    // A list pane: on a wide window the book it opens sits beside it, so it navigates from itself.
    entry<SeriesDetail>(metadata = ListDetailScene.listPane()) { args ->
        tvRoutes()?.let { routes ->
            TvSeriesEntry(routes, page = args)
            return@entry
        }
        HeroEntry {
            com.calypsan.listenup.client.features.seriesdetail.SeriesDetailScreen(
                seriesId = args.seriesId,
                lookAtOrderId = args.lookAtOrderId,
                onBackClick = {
                    backStack.popFrom(args)
                },
                onBookClick = { bookId ->
                    backStack.navigateFrom(args, BookDetail(bookId))
                },
                onPlayBook = onPlayBook,
                onEditClick = { seriesId ->
                    backStack.navigateFrom(args, SeriesEdit(seriesId))
                },
                onContributorClick = { contributorId ->
                    backStack.navigateFrom(args, ContributorDetail(contributorId))
                },
                onSeriesClick = { seriesId ->
                    backStack.navigateFrom(args, SeriesDetail(seriesId))
                },
                onEditOrder = { orderId ->
                    backStack.navigateFrom(args, ReadingOrderEdit(orderId))
                },
                messageScope = scope,
            )
        }
    }
    entry<ReadingOrderEdit> { args ->
        com.calypsan.listenup.client.features.readingorder.ReadingOrderEditorScreen(
            orderId = args.orderId,
            onBack = {
                backStack.popFrom(args)
            },
            onGone = { deletedOrder ->
                backStack.popFrom(args)
                if (deletedOrder != null) {
                    val _ =
                        scope.launch {
                            val _ =
                                snackbarHostState.showInstead(getString(Res.string.series_order_deleted, deletedOrder))
                        }
                }
            },
        )
    }
    entry<SeriesEdit> { args ->
        com.calypsan.listenup.client.features.seriesedit.SeriesEditScreen(
            seriesId = args.seriesId,
            onBackClick = {
                backStack.popFrom(args)
            },
            onSaveSuccess = {
                // Navigate back after successful save
                backStack.popFrom(args)
            },
            onMergedInto = { survivingSeriesId ->
                // Drop BOTH the editor and the detail page beneath it: the merge soft-deleted the
                // series they describe, so popping only the editor lands on an empty shell that
                // takes another Back to escape. Land on the survivor instead.
                backStack.popFrom(args)
                (backStack.lastOrNull() as? SeriesDetail)?.let { backStack.popFrom(it) }
                backStack.add(SeriesDetail(survivingSeriesId))
            },
        )
    }
}
