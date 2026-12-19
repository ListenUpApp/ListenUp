package com.calypsan.listenup.client.design.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonColors
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.icons.ListenUpIcons

/**
 * One choice in a [ConnectedSelectButtonGroup].
 *
 * @property value What choosing it selects.
 * @property label The short text the button shows.
 * @property accessibleLabel What a screen reader hears instead, when the short text alone is ambiguous.
 * @property menu The ▾ at the button's end, when this choice stands for more of them than the group shows.
 */
data class ButtonGroupChoice<T>(
    val value: T,
    val label: String,
    val accessibleLabel: String = label,
    val menu: ButtonGroupMenu? = null,
)

/**
 * A ▾ inside a [ButtonGroupChoice], a button of its own that opens the rest of the choices. Tapping the choice
 * itself opens them too once it is selected, when there is nothing else a tap could mean. A choice with a menu
 * gives up its label's width first: the label shortens to an ellipsis so the group keeps to one row.
 *
 * @property label What a screen reader calls the ▾ ("All reading orders").
 * @property actionLabel What tapping the selected choice does, after "double-tap to".
 */
data class ButtonGroupMenu(
    val label: String,
    val actionLabel: String,
    val onOpen: () -> Unit,
)

/**
 * A single-select Material 3 Expressive connected button group — the real M3 [ToggleButton]s with
 * [ButtonGroupDefaults]' connected leading / middle / trailing shapes, spaced by
 * [ButtonGroupDefaults.ConnectedSpaceBetween], laid out the way M3's single-select connected sample
 * lays them out. The selected button's morph to fully round, its colours and its motion are the
 * component's own ([androidx.compose.material3.ToggleButtonShapes]).
 *
 * Widths: every button gets its label's width first, then an even share of the space left over, so a
 * long label ("12 months") is never squeezed to make the short ones match. Once every label fits in an
 * equal share with room to spare ([EQUAL_WIDTH_SIDE_ROOM] per side), the buttons are equal instead.
 * The row never grows past [maxWidth]. When the labels can't share one row — at a large font scale —
 * the group wraps into connected pairs. A long ladder (nine speeds) can ask for rows of [rowLength] instead of one
 * row, which it gets while every such row fits; past that it wraps into pairs the same way. Widths never animate.
 *
 * Accessibility: the group is a [selectableGroup] named [groupLabel]; each button is a radio button
 * named by its [ButtonGroupChoice.accessibleLabel], and a [ButtonGroupChoice.menu] is a button after it.
 *
 * @param choices The options, in display order.
 * @param selected The value of the selected choice.
 * @param onSelect Called with a choice's value when it is chosen.
 * @param groupLabel What a screen reader calls the whole group.
 * @param modifier Modifier for the group.
 * @param maxWidth The widest the row may grow.
 * @param rowLength The most buttons on one row; unbounded by default, so every choice shares one row when it fits.
 * @param colors The buttons' colours. The default suits a group on the page's surface; on a container that
 *   is itself surfaceContainer (a card), pass a contrasting unselected container so every segment shows.
 * @param tooNarrow Drawn in place of the group when its labels can't share one row; by default the group wraps into
 *   pairs instead.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun <T> ConnectedSelectButtonGroup(
    choices: List<ButtonGroupChoice<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    groupLabel: String,
    modifier: Modifier = Modifier,
    maxWidth: Dp = DEFAULT_MAX_WIDTH,
    colors: ToggleButtonColors = ToggleButtonDefaults.colors(),
    rowLength: Int = Int.MAX_VALUE,
    tooNarrow: (@Composable () -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelLarge
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val rowWidth = minOf(this.maxWidth, maxWidth)
        val spacing = ButtonGroupDefaults.ConnectedSpaceBetween
        // Each button's content width: its label (as the ToggleButton will set it) plus its padding.
        val fullWidths =
            choices.map { choice ->
                val labelPx =
                    measurer
                        .measure(text = choice.label, style = labelStyle, maxLines = 1, softWrap = false)
                        .size
                        .width
                with(density) { labelPx.toDp() } + BUTTON_SIDE_PADDING * 2 +
                    if (choice.menu != null) MinTouchTarget else 0.dp
            }
        val contentWidths =
            fullWidths.shortenedToFit(
                shrinkable = choices.indexOfFirst { it.menu != null },
                room = rowWidth - spacing * (choices.size - 1),
                // Grows with the label's own size, so a large font gives up on the row before it gives up on the label.
                shortest = MinTouchTarget + with(density) { labelStyle.fontSize.toDp() } * SHORTEST_LABEL_EMS,
            )
        val rows = rowsFor(contentWidths = contentWidths, rowWidth = rowWidth, spacing = spacing, rowLength = rowLength)
        if (tooNarrow != null && rows.size > 1) {
            tooNarrow()
            return@BoxWithConstraints
        }

        // The ▾ is a full target tall; its neighbours match it.
        val minHeight = if (choices.any { it.menu != null }) MinTouchTarget else Dp.Unspecified
        Column(
            modifier =
                Modifier
                    .widthIn(max = maxWidth)
                    .fillMaxWidth()
                    .selectableGroup()
                    .semantics { contentDescription = groupLabel },
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            rows.forEach { indices ->
                val rowContent = indices.map { contentWidths[it] }
                val equal = equalWidthsFit(rowContent, rowWidth, spacing)
                val share =
                    (rowWidth - spacing * (indices.size - 1) - rowContent.fold(0.dp) { a, b -> a + b }) / indices.size
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    indices.forEachIndexed { position, index ->
                        val choice = choices[index]
                        // Weights proportional to each button's target width (its content plus an even
                        // share), so the row splits exactly as intended with no rounding overflow.
                        val weight = if (equal) 1f else (contentWidths[index] + share).value
                        ChoiceButton(
                            choice = choice,
                            isSelected = choice.value == selected,
                            onSelect = onSelect,
                            shapes =
                                when (position) {
                                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                    indices.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                },
                            colors = colors,
                            modifier = Modifier.weight(weight).heightIn(min = minHeight),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun <T> ChoiceButton(
    choice: ButtonGroupChoice<T>,
    isSelected: Boolean,
    onSelect: (T) -> Unit,
    shapes: ToggleButtonShapes,
    colors: ToggleButtonColors,
    modifier: Modifier = Modifier,
) {
    val openMenu = choice.menu?.takeIf { isSelected }
    ToggleButton(
        checked = isSelected,
        onCheckedChange = { if (openMenu != null) openMenu.onOpen() else onSelect(choice.value) },
        shapes = shapes,
        colors = colors,
        contentPadding = PaddingValues(horizontal = BUTTON_SIDE_PADDING),
        modifier =
            modifier.semantics {
                role = Role.RadioButton
                contentDescription = choice.accessibleLabel
                // Only the label: the action stays the button's own.
                openMenu?.let { onClick(label = it.actionLabel, action = null) }
            },
    ) {
        ChoiceContent(choice)
    }
}

@Composable
private fun <T> RowScope.ChoiceContent(choice: ButtonGroupChoice<T>) {
    val menu = choice.menu
    if (menu == null) {
        Text(text = choice.label, maxLines = 1, softWrap = false)
        return
    }
    Text(
        text = choice.label,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f, fill = false),
    )
    Box(
        modifier =
            Modifier
                .size(MinTouchTarget)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = menu.onOpen),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = ListenUpIcons.ExpandMoreFilled,
            contentDescription = menu.label,
            modifier = Modifier.size(MENU_ICON_SIZE),
        )
    }
}

/**
 * These content widths with the one at [shrinkable] cut down to what the others leave of [room], never below
 * [shortest] — past that the label would say nothing, and the row is too narrow. Unchanged when they fit
 * already, or when no choice may shrink (-1).
 */
private fun List<Dp>.shortenedToFit(
    shrinkable: Int,
    room: Dp,
    shortest: Dp,
): List<Dp> {
    val overflow = fold(0.dp) { a, b -> a + b } - room
    if (overflow <= 0.dp) return this
    return mapIndexed { index, width ->
        if (index == shrinkable) (width - overflow).coerceAtLeast(minOf(width, shortest)) else width
    }
}

/** The rows the choices fall into: rows of up to [rowLength] when each fits, else connected pairs. */
private fun rowsFor(
    contentWidths: List<Dp>,
    rowWidth: Dp,
    spacing: Dp,
    rowLength: Int,
): List<List<Int>> {
    val rows = contentWidths.indices.chunked(rowLength.coerceAtLeast(PAIR))
    val everyRowFits =
        rows.all { row ->
            row.fold(0.dp) { width, index -> width + contentWidths[index] } + spacing * (row.size - 1) <=
                rowWidth + ROUNDING_SLACK
        }
    return if (everyRowFits) rows else contentWidths.indices.chunked(PAIR)
}

/** Whether every button in a row can take an equal share and still leave [EQUAL_WIDTH_SIDE_ROOM] per side. */
private fun equalWidthsFit(
    rowContent: List<Dp>,
    rowWidth: Dp,
    spacing: Dp,
): Boolean {
    val equalShare = (rowWidth - spacing * (rowContent.size - 1)) / rowContent.size
    val widestLabel = rowContent.maxOf { it } - BUTTON_SIDE_PADDING * 2
    return widestLabel + EQUAL_WIDTH_SIDE_ROOM * 2 <= equalShare
}

/** The least padding beside a label; the even share of spare width adds to it. */
private val BUTTON_SIDE_PADDING = 4.dp

/** The room per side every label needs before the buttons switch to equal widths. */
private val EQUAL_WIDTH_SIDE_ROOM = 16.dp

/** The widest the group grows on a wide window. */
private val DEFAULT_MAX_WIDTH = 480.dp

/** The least of a label worth showing beside its ▾, in ems: a word or so. */
private const val SHORTEST_LABEL_EMS = 5

/**
 * How far past the row its widths may add up and still fit. A label shortened to exactly the room left comes out a
 * hair over when the widths are added up again. Far less than a pixel on any screen.
 */
private val ROUNDING_SLACK = 0.01.dp

/** The ▾'s glyph, inside its full-size target. */
private val MENU_ICON_SIZE = 20.dp

/** Choices per row once the group wraps. */
private const val PAIR = 2
