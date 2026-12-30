package com.calypsan.listenup.client.features.readingorder.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.DISABLED_CONTENT_ALPHA
import com.calypsan.listenup.client.design.components.UnavailableReasonMenuItem
import com.calypsan.listenup.client.design.components.segmentColor
import com.calypsan.listenup.client.design.components.segmentShape
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.HeroInk
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.domain.model.isAvailable
import com.calypsan.listenup.client.features.seriesdetail.components.entryLine
import com.calypsan.listenup.client.features.seriesdetail.components.spokenEntryLine
import com.calypsan.listenup.client.presentation.seriesdetail.OrderedBookRow
import kotlin.math.roundToInt
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.series_order_add_part_of
import listenup.composeapp.generated.resources.series_order_chapters_changed
import listenup.composeapp.generated.resources.series_order_choose_again
import listenup.composeapp.generated.resources.series_order_edit_part
import listenup.composeapp.generated.resources.series_order_move_down
import listenup.composeapp.generated.resources.series_order_move_to_bottom
import listenup.composeapp.generated.resources.series_order_move_to_top
import listenup.composeapp.generated.resources.series_order_move_up
import listenup.composeapp.generated.resources.series_order_options_a11y
import listenup.composeapp.generated.resources.series_order_remove_book
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** Something one row's menu, or a screen reader's actions, can do to it. */
internal enum class OrderEntryAction(
    val label: StringResource,
) {
    MoveUp(Res.string.series_order_move_up),
    MoveDown(Res.string.series_order_move_down),
    MoveToTop(Res.string.series_order_move_to_top),
    MoveToBottom(Res.string.series_order_move_to_bottom),
    AddPart(Res.string.series_order_add_part_of),
    EditPart(Res.string.series_order_edit_part),
    Remove(Res.string.series_order_remove_book),
    ;

    /** Whether it adds or changes a part of a book. */
    val isAboutParts: Boolean get() = this == AddPart || this == EditPart

    /** The moves stand together in the menu, and what changes the order's contents under them. */
    val changesContents: Boolean get() = this >= AddPart
}

/**
 * What the row at [index] of [count] can do: a move that would leave it where it is isn't offered. [partAction] is what
 * can be done about parts of its book, if anything.
 */
internal fun entryActions(
    index: Int,
    count: Int,
    partAction: OrderEntryAction?,
): List<OrderEntryAction> =
    OrderEntryAction.entries.filter { action ->
        when (action) {
            OrderEntryAction.MoveUp, OrderEntryAction.MoveToTop -> index > 0
            OrderEntryAction.MoveDown, OrderEntryAction.MoveToBottom -> index < count - 1
            OrderEntryAction.AddPart, OrderEntryAction.EditPart -> action == partAction
            OrderEntryAction.Remove -> true
        }
    }

/**
 * Whether the rows can be moved and removed on the connected server.
 *
 * @property onExplain says why not, once a row's menu has closed.
 * @property parts whether the server takes parts of books, which came later than the rest.
 * @property onExplainParts says why not, as [onExplain] does.
 */
internal data class RowEditing(
    val availability: FeatureAvailability,
    val onExplain: () -> Unit,
    val parts: FeatureAvailability,
    val onExplainParts: () -> Unit,
) {
    /** Whether [action] can be chosen. One that can't stays in the menu, faded. */
    fun allows(action: OrderEntryAction): Boolean =
        availability.isAvailable && (!action.isAboutParts || parts.isAvailable)
}

/**
 * One book of the order being edited: its handle, its place, what it is, and its menu. The handle drags it, as does
 * a long press on the book itself; the menu and the screen reader's actions do the same without dragging.
 *
 * @param index the row's place among [count], from 0.
 * @param partAction adds a part of this book, or changes the part it is; null when neither can be done.
 * @param focus moves focus to the row, a screen reader's with it.
 * @param editing where the server can't change the order's books, the handle fades and nothing drags the row. Its menu
 *   says why.
 */
@Composable
internal fun OrderEntryRow(
    row: OrderedBookRow,
    index: Int,
    count: Int,
    partAction: OrderEntryAction?,
    drag: OrderRowDrag,
    focus: FocusRequester,
    editing: RowEditing,
    onAction: (OrderEntryAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val isLifted = drag.liftedId == row.entryId
    val shape = if (isLifted) MaterialTheme.shapes.medium else segmentShape(index, count)
    val offered = entryActions(index, count, partAction)
    val canEdit = editing.availability.isAvailable
    val spokenActions =
        offered.filter(editing::allows).map { action ->
            CustomAccessibilityAction(stringResource(action.label)) {
                onAction(action)
                true
            }
        }
    Row(
        modifier =
            modifier
                .zIndex(if (isLifted) 1f else 0f)
                // Placed, not drawn, below its slot: placing comes after the list has laid the slot out, so the row
                // can't be a frame late when its slot moves.
                .offset { IntOffset(0, drag.offsetFromSlot(row.entryId).roundToInt()) }
                .fillMaxWidth()
                .shadow(if (isLifted) LIFTED_ELEVATION else 0.dp, shape)
                .clip(shape)
                .background(if (isLifted) colors.primaryContainer else segmentColor)
                .focusRequester(focus)
                .focusable()
                .semantics(mergeDescendants = true) { customActions = spokenActions }
                .heightIn(min = ROW_HEIGHT),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DragHandle(entryId = row.entryId, drag = drag, isLifted = isLifted, canEdit = canEdit)
        // Beside the handle, not around it: held still, a handle inside this would be dragged by both.
        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .heightIn(min = ROW_HEIGHT)
                    .pointerInput(row.entryId, drag, canEdit) {
                        if (canEdit) dragOrderRowAfterLongPress(row.entryId, drag)
                    },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EntryText(
                row = row,
                isLifted = isLifted,
                onChooseAgain =
                    if (partAction == OrderEntryAction.EditPart && editing.allows(partAction)) {
                        { onAction(OrderEntryAction.EditPart) }
                    } else {
                        null
                    },
            )
        }
        EntryMenu(title = row.title, actions = offered, editing = editing, onAction = onAction)
    }
}

@Composable
private fun DragHandle(
    entryId: String,
    drag: OrderRowDrag,
    isLifted: Boolean,
    canEdit: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier =
            Modifier
                .size(MinTouchTarget)
                .alpha(if (canEdit) 1f else DISABLED_CONTENT_ALPHA)
                .pointerInput(entryId, drag, canEdit) { if (canEdit) dragOrderRow(entryId, drag) },
        contentAlignment = Alignment.Center,
    ) {
        // Nothing to say: a screen reader moves the row with its actions.
        Icon(
            ListenUpIcons.DragIndicatorFilled,
            contentDescription = null,
            tint = if (isLifted) colors.onPrimaryContainer else colors.onSurfaceVariant,
        )
    }
}

/**
 * The entry's place in the order, its title, and where it is from. A part whose chapters were lost says so, with
 * [onChooseAgain] where they can be chosen.
 */
@Composable
private fun RowScope.EntryText(
    row: OrderedBookRow,
    isLifted: Boolean,
    onChooseAgain: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    Text(
        text = row.number.toString(),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.ExtraBold,
        textAlign = TextAlign.Center,
        color = if (isLifted) colors.onPrimaryContainer else colors.primary,
        modifier = Modifier.widthIn(min = NUMBER_WIDTH),
    )
    Column(
        modifier = Modifier.weight(1f).padding(start = Spacing.md, top = Spacing.xs, bottom = Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = row.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (isLifted) colors.onPrimaryContainer else colors.onSurface,
        )
        val spoken = spokenEntryLine(row)
        Text(
            text = entryLine(row),
            modifier = Modifier.semantics { contentDescription = spoken },
            style = MaterialTheme.typography.bodySmall,
            color = if (isLifted) HeroInk.muted() else colors.onSurfaceVariant,
        )
        if (row.part?.hasLostChapters == true) LostChapters(onChooseAgain)
    }
}

/** "Chapters changed. Choose again": the book was scanned again, and an end of the part isn't there any more. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LostChapters(onChooseAgain: (() -> Unit)?) {
    val haptics = LocalHaptics.current
    val action =
        if (onChooseAgain == null) {
            Modifier
        } else {
            Modifier
                .clip(MaterialTheme.shapes.small)
                .clickable(role = Role.Button) {
                    haptics.press()
                    onChooseAgain()
                }.heightIn(min = MinTouchTarget)
        }
    FlowRow(
        modifier = action,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(Res.string.series_order_chapters_changed),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (onChooseAgain != null) {
            Text(
                text = stringResource(Res.string.series_order_choose_again),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun EntryMenu(
    title: String,
    actions: List<OrderEntryAction>,
    editing: RowEditing,
    onAction: (OrderEntryAction) -> Unit,
) {
    val haptics = LocalHaptics.current
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = {
                haptics.press()
                isOpen = true
            },
        ) {
            Icon(ListenUpIcons.MoreVert, stringResource(Res.string.series_order_options_a11y, title))
        }
        DropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            actions.forEachIndexed { index, action ->
                if (index > 0 && action.changesContents != actions[index - 1].changesContents) HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(action.label)) },
                    enabled = editing.allows(action),
                    onClick = {
                        haptics.press()
                        isOpen = false
                        onAction(action)
                    },
                )
                // Only what is wrong with this one: when nothing can be changed, the last line says so for all.
                if (action.isAboutParts && editing.availability.isAvailable) {
                    UnavailableReasonMenuItem(editing.parts) {
                        isOpen = false
                        editing.onExplainParts()
                    }
                }
            }
            UnavailableReasonMenuItem(editing.availability) {
                isOpen = false
                editing.onExplain()
            }
        }
    }
}

private val ROW_HEIGHT = 64.dp
private val NUMBER_WIDTH = 24.dp
private val LIFTED_ELEVATION = 6.dp
