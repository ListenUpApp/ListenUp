package com.calypsan.listenup.client.features.seriesedit.components

import com.calypsan.listenup.client.design.components.rememberForwardingTextFieldState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.AdaptiveSheet
import com.calypsan.listenup.client.design.components.ListenUpSearchField
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.features.seriesdetail.components.bookCountLabel
import com.calypsan.listenup.client.features.seriesdetail.components.seriesPathLabel
import com.calypsan.listenup.client.presentation.seriesedit.ParentPickerDisabledReason
import com.calypsan.listenup.client.presentation.seriesedit.ParentPickerRow
import com.calypsan.listenup.client.presentation.seriesedit.SeriesEditUiEvent
import com.calypsan.listenup.client.presentation.seriesedit.SeriesEditForm
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_collapse
import listenup.composeapp.generated.resources.common_expand
import listenup.composeapp.generated.resources.series_create_and_move
import listenup.composeapp.generated.resources.series_merge_no_matches
import listenup.composeapp.generated.resources.series_merge_search_placeholder
import listenup.composeapp.generated.resources.series_move_into_existing
import listenup.composeapp.generated.resources.series_move_into_named
import listenup.composeapp.generated.resources.series_new_parent
import listenup.composeapp.generated.resources.series_new_parent_body
import listenup.composeapp.generated.resources.series_new_parent_title
import listenup.composeapp.generated.resources.series_picker_current
import listenup.composeapp.generated.resources.series_picker_inside
import listenup.composeapp.generated.resources.series_picker_self
import listenup.composeapp.generated.resources.series_subseries_count
import listenup.composeapp.generated.resources.series_top_level_no_parent
import org.jetbrains.compose.resources.stringResource

private const val DISABLED_ALPHA = 0.5f
private val IndentPerLevel = 20.dp

/** The "Move into…" picker as a bottom sheet — the phone and small-tablet presentation. */
@Composable
internal fun MoveIntoPickerSheet(
    state: SeriesEditForm,
    rows: List<ParentPickerRow>,
    onEvent: (SeriesEditUiEvent) -> Unit,
) {
    AdaptiveSheet(
        title = stringResource(Res.string.series_move_into_named, state.name),
        onDismiss = { onEvent(SeriesEditUiEvent.ParentPickerDismissed) },
        scrollable = false,
    ) { _ ->
        MoveIntoPicker(
            state = state,
            rows = rows,
            onEvent = onEvent,
            showTitle = false,
            horizontalPadding = 0.dp,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/**
 * "Move “Mistborn” into…": search, the two pinned choices (Top level, New parent series…), then the
 * whole tree. What can't be chosen stays in the tree, greyed, with its reason — "Current", "This
 * series", "Inside Mistborn" — so the library's shape never jumps. While searching the rows are
 * flat, each saying where it sits.
 */
@Composable
internal fun MoveIntoPicker(
    state: SeriesEditForm,
    rows: List<ParentPickerRow>,
    onEvent: (SeriesEditUiEvent) -> Unit,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
    horizontalPadding: Dp = Spacing.screenMargin,
) {
    val haptics = LocalHaptics.current
    val searching = state.parentQuery.isNotBlank()
    // The picker opens blank (closing it resets the query) and owns the text while it is open.
    val query =
        rememberForwardingTextFieldState(state.parentQuery) { onEvent(SeriesEditUiEvent.ParentQueryChanged(it)) }
    val rowStartBase = if (horizontalPadding == 0.dp) 0.dp else Spacing.sm
    Column(modifier = modifier.fillMaxWidth()) {
        if (showTitle) {
            Text(
                text = stringResource(Res.string.series_move_into_named, state.name),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = horizontalPadding).semantics { heading() },
            )
        }
        ListenUpSearchField(
            state = query,
            onSubmit = {},
            placeholder = stringResource(Res.string.series_merge_search_placeholder),
            clearable = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 12.dp),
        )
        LazyColumn(modifier = Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "top-level", contentType = "top-level-action") {
                val isTopLevel = state.parentId == null
                PickerRowLayout(
                    title = stringResource(Res.string.series_top_level_no_parent),
                    meta = null,
                    depth = 0,
                    startBase = rowStartBase,
                    endPadding = horizontalPadding,
                    leading = { Icon(ListenUpIcons.Home, contentDescription = null) },
                    reason = if (isTopLevel) stringResource(Res.string.series_picker_current) else null,
                    onChoose = {
                        haptics.press()
                        onEvent(SeriesEditUiEvent.ParentCleared)
                    },
                )
            }
            item(key = "new-parent", contentType = "new-parent-action") {
                PickerRowLayout(
                    title = stringResource(Res.string.series_new_parent),
                    meta = null,
                    depth = 0,
                    startBase = rowStartBase,
                    endPadding = horizontalPadding,
                    leading = { Icon(ListenUpIcons.AddFilled, contentDescription = null) },
                    reason = null,
                    onChoose = {
                        haptics.press()
                        onEvent(SeriesEditUiEvent.NewParentStarted)
                    },
                )
            }
            if (searching && rows.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    Text(
                        text = stringResource(Res.string.series_merge_no_matches),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = horizontalPadding, vertical = Spacing.screenMargin),
                    )
                }
            }
            items(rows, key = { it.id }, contentType = { "tree-row" }) { row ->
                TreeRow(
                    row = row,
                    seriesName = state.name,
                    searching = searching,
                    startBase = rowStartBase,
                    endPadding = horizontalPadding,
                    onEvent = onEvent,
                )
            }
        }
    }
}

@Composable
private fun TreeRow(
    row: ParentPickerRow,
    seriesName: String,
    searching: Boolean,
    startBase: Dp,
    endPadding: Dp,
    onEvent: (SeriesEditUiEvent) -> Unit,
) {
    val haptics = LocalHaptics.current
    val reason =
        when (row.disabledReason) {
            ParentPickerDisabledReason.CURRENT_PARENT -> stringResource(Res.string.series_picker_current)
            ParentPickerDisabledReason.THIS_SERIES -> stringResource(Res.string.series_picker_self)
            ParentPickerDisabledReason.INSIDE_THIS_SERIES -> stringResource(Res.string.series_picker_inside, seriesName)
            null -> null
        }
    val counts =
        listOfNotNull(
            bookCountLabel(row.bookCount),
            if (row.subSeriesCount > 0) stringResource(Res.string.series_subseries_count, row.subSeriesCount) else null,
        ).joinToString(" · ")
    val meta = if (searching) seriesPathLabel(row.pathNames)?.let { "$it · $counts" } ?: counts else counts
    PickerRowLayout(
        title = row.name,
        meta = meta,
        depth = row.depth,
        startBase = startBase,
        endPadding = endPadding,
        leading = {
            if (row.hasChildren && !searching) {
                IconButton(
                    onClick = {
                        haptics.selectionTick()
                        onEvent(SeriesEditUiEvent.ParentPickerNodeToggled(row.id))
                    },
                ) {
                    Icon(
                        imageVector =
                            if (row.isExpanded) ListenUpIcons.KeyboardArrowDownFilled else ListenUpIcons.KeyboardArrowRightFilled,
                        contentDescription =
                            "${stringResource(
                                if (row.isExpanded) Res.string.common_collapse else Res.string.common_expand,
                            )} ${row.name}",
                    )
                }
            } else {
                Spacer(Modifier.size(48.dp))
            }
        },
        reason = reason,
        onChoose = {
            haptics.press()
            onEvent(SeriesEditUiEvent.ParentSelected(row.id))
        },
    )
}

/**
 * One picker row. A row with a [reason] can't be chosen: it is greyed, marked disabled, and reads
 * "Mistborn Era 1, Inside Mistborn" so the reason travels with the name.
 */
@Composable
private fun PickerRowLayout(
    title: String,
    meta: String?,
    depth: Int,
    startBase: Dp,
    endPadding: Dp,
    leading: @Composable () -> Unit,
    reason: String?,
    onChoose: () -> Unit,
) {
    val enabled = reason == null
    val description = listOfNotNull(title, reason, meta).joinToString(", ")
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(start = startBase + IndentPerLevel * depth, end = endPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(MaterialTheme.shapes.small)
                    .then(if (enabled) Modifier.clickable(onClick = onChoose) else Modifier.alpha(DISABLED_ALPHA))
                    .clearAndSetSemantics {
                        contentDescription = description
                        if (!enabled) disabled()
                        if (enabled) {
                            onClick {
                                onChoose()
                                true
                            }
                        }
                    }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (meta != null) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (reason != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(reason, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** "New parent series": creates the parent where the series sits now and moves it in. */
@Composable
internal fun NewParentDialog(
    state: SeriesEditForm,
    onEvent: (SeriesEditUiEvent) -> Unit,
) {
    val draft = state.newParent ?: return
    SeriesNameDialog(
        title = stringResource(Res.string.series_new_parent_title),
        draft = draft,
        body = stringResource(Res.string.series_new_parent_body, draft.name.trim(), state.name),
        confirmLabel = stringResource(Res.string.series_create_and_move),
        useExistingLabel = stringResource(Res.string.series_move_into_existing),
        onNameChange = { onEvent(SeriesEditUiEvent.NewParentNameChanged(it)) },
        onConfirm = { onEvent(SeriesEditUiEvent.NewParentConfirmed) },
        onUseExisting = { id ->
            onEvent(SeriesEditUiEvent.ParentSelected(id))
            onEvent(SeriesEditUiEvent.NewParentDismissed)
        },
        onDismiss = { onEvent(SeriesEditUiEvent.NewParentDismissed) },
        busy = state.hierarchyBusy,
    )
}
