package com.calypsan.listenup.client.features.seriesdetail.components

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesDetailUiState
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderChoiceUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderGroupUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesOrderOptionUi
import com.calypsan.listenup.client.presentation.seriesdetail.SeriesSectionKind
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.series_order_books_here
import listenup.composeapp.generated.resources.series_order_books_here_one
import listenup.composeapp.generated.resources.series_order_built_in
import listenup.composeapp.generated.resources.series_order_by
import listenup.composeapp.generated.resources.series_order_following
import listenup.composeapp.generated.resources.series_order_following_on
import listenup.composeapp.generated.resources.series_order_from
import listenup.composeapp.generated.resources.series_order_made_for
import listenup.composeapp.generated.resources.series_order_publication
import listenup.composeapp.generated.resources.series_order_publication_detail
import listenup.composeapp.generated.resources.series_order_series
import listenup.composeapp.generated.resources.series_order_series_detail
import listenup.composeapp.generated.resources.series_order_series_detail_flat
import listenup.composeapp.generated.resources.series_order_series_detail_no_own
import org.jetbrains.compose.resources.stringResource

/** One heading of the order sheet, and the orders under it. */
internal data class OrderGroup(
    val key: String,
    val label: String,
    val rows: List<OrderRowUi>,
)

/** One order as the sheet words it. [editableOrderId] is there when this reader may change it. */
internal data class OrderRowUi(
    val key: String,
    val choice: SeriesOrderChoiceUi,
    val name: String,
    val detail: String,
    val editableOrderId: String? = null,
)

/** The groups with only the orders whose name holds [query], dropping a group left with none. */
internal fun List<OrderGroup>.matching(query: CharSequence): List<OrderGroup> =
    map { group -> group.copy(rows = group.rows.filter { it.name.contains(query, ignoreCase = true) }) }
        .filter { it.rows.isNotEmpty() }

/** Everything the sheet lists, in order: the built-in two, the page's own orders, then each series' above it. */
@Composable
internal fun orderGroups(state: SeriesDetailUiState.Ready): List<OrderGroup> {
    val followed = state.order.followed()
    val following = followingLabel(state)
    val builtIn =
        OrderGroup(
            key = "built-in",
            label = stringResource(Res.string.series_order_built_in),
            rows =
                [
                    OrderRowUi(
                        key = "series",
                        choice = SeriesOrderChoiceUi.Series,
                        name = stringResource(Res.string.series_order_series),
                        detail = seriesOrderDetail(state),
                    ),
                    OrderRowUi(
                        key = "publication",
                        choice = SeriesOrderChoiceUi.Publication,
                        name = stringResource(Res.string.series_order_publication),
                        detail = stringResource(Res.string.series_order_publication_detail),
                    ),
                ].map { row ->
                    // A built-in order says whose choice it is only when that is a series above: "Following" alone
                    // would be news to a reader who never picked one.
                    val isInherited = row.choice == followed && state.order.followedInheritedFrom() != null
                    if (isInherited) row.copy(detail = row.detail + META_SEPARATOR + following) else row
                },
        )
    return [builtIn] + state.order.groups.map { it.toOrderGroup(followed, following) }
}

@Composable
private fun followingLabel(state: SeriesDetailUiState.Ready): String =
    state.order.followedInheritedFrom()?.let { stringResource(Res.string.series_order_following_on, it.name) }
        ?: stringResource(Res.string.series_order_following)

@Composable
private fun seriesOrderDetail(state: SeriesDetailUiState.Ready): String =
    when {
        !state.isGrouped -> {
            stringResource(Res.string.series_order_series_detail_flat)
        }

        state.bookSections.any { it.kind == SeriesSectionKind.OWN_BOOKS && it.seriesId == state.seriesId } -> {
            stringResource(Res.string.series_order_series_detail, state.seriesName)
        }

        else -> {
            stringResource(Res.string.series_order_series_detail_no_own)
        }
    }

@Composable
private fun SeriesOrderGroupUi.toOrderGroup(
    followed: SeriesOrderChoiceUi,
    following: String,
): OrderGroup =
    OrderGroup(
        key = seriesId,
        label =
            stringResource(
                if (isOwn) Res.string.series_order_made_for else Res.string.series_order_from,
                seriesName,
            ),
        rows =
            options.map { option ->
                val choice = SeriesOrderChoiceUi.UserMade(option.orderId)
                OrderRowUi(
                    key = "order:${option.orderId}",
                    choice = choice,
                    name = option.name,
                    detail = option.detail(following.takeIf { choice == followed }),
                    editableOrderId = option.orderId.takeIf { option.canEdit },
                )
            },
    )

/** "By Simon · 6 of 12 books are here · Following on Cosmere". */
@Composable
private fun SeriesOrderOptionUi.detail(following: String?): String =
    listOfNotNull(
        makerName?.let { stringResource(Res.string.series_order_by, it) },
        when (booksHere) {
            total -> bookCountLabel(total)
            1 -> stringResource(Res.string.series_order_books_here_one, total)
            else -> stringResource(Res.string.series_order_books_here, booksHere, total)
        },
        following,
    ).joinToString(META_SEPARATOR)
