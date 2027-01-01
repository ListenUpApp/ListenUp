package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.util.PlatformBackHandler

private val PanelWidth = 410.dp
private val WiderPanel = 450.dp
private val ReadingPanel = 480.dp

/** What scrolls in a panel shows this much of what comes next. */
private val ScrollMargin = 24.dp
internal const val LARGE_TEXT = 1.2f
private const val SCRIM = 0.62f

/**
 * A few choices at the right of the screen, over what was there. Back closes it, and so does Left where nothing
 * stands further left. While it is open the focus can't leave it.
 *
 * What is under it must not be read out meanwhile: that is for whoever opens it to see to.
 *
 * @param place Lines under the title, one each: where in the book they are.
 * @param under A line under the title, read here so that only it changes when its words do.
 * @param note Something worth knowing, at the bottom.
 * @param isForReading Whether it holds a text rather than choices, which takes more room.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvPanel(
    isOpen: Boolean,
    title: String,
    onClose: () -> Unit,
    place: List<String> = [],
    under: (@Composable () -> String)? = null,
    note: String? = null,
    isForReading: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    PlatformBackHandler(enabled = isOpen, onBack = onClose)
    val focusManager = LocalFocusManager.current
    AnimatedVisibility(visible = isOpen, enter = fadeIn(), exit = fadeOut()) {
        Box(
            contentAlignment = Alignment.CenterEnd,
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM)),
        ) {
            Column(
                modifier =
                    Modifier
                        .animateEnterExit(slideInHorizontally { it }, slideOutHorizontally { it })
                        .fillMaxHeight()
                        // Larger words need a wider place.
                        .width(
                            if (isForReading) {
                                ReadingPanel
                            } else if (isLargeText()) {
                                WiderPanel
                            } else {
                                PanelWidth
                            },
                        ).background(MaterialTheme.colorScheme.surfaceContainer)
                        .semantics { paneTitle = title }
                        .onKeyEvent { event ->
                            val isLeft = event.key == Key.DirectionLeft && event.type == KeyEventType.KeyDown
                            // Left from the first column: there is nothing further left in here.
                            if (isLeft && !focusManager.moveFocus(FocusDirection.Left)) onClose()
                            isLeft
                        }.focusProperties { onExit = { if (isOpen) cancelFocusChange() } }
                        .focusGroup()
                        .padding(start = 32.dp, top = 36.dp, end = TvEdge, bottom = 30.dp),
            ) {
                Text(title, style = TvText.title, modifier = Modifier.padding(start = 10.dp).semantics { heading() })
                place.forEach { line ->
                    Text(
                        text = line,
                        style = TvText.label,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }
                if (under != null) {
                    Text(
                        text = under(),
                        style = TvText.lead,
                        color = quietColor(),
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }
                val margin = with(LocalDensity.current) { ScrollMargin.toPx() }
                CompositionLocalProvider(LocalBringIntoViewSpec provides remember(margin) { ClearOfEdges(margin) }) {
                    Column(
                        modifier = Modifier.weight(1f).padding(top = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(PadGap),
                        content = content,
                    )
                }
                if (note != null) {
                    Text(
                        text = note,
                        style = TvText.small,
                        color = quietColor(),
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }
            }
        }
    }
}

/**
 * One choice in a panel, or in any list.
 *
 * @param under What choosing it does, where the name doesn't say.
 * @param end A few words at its far end.
 * @param resting What it stands on without the focus: the colour of whatever is around it.
 * @param isChosen Whether it is the one in use, which has a tick. Null where there is nothing to choose.
 */
@Composable
internal fun TvListRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    under: String? = null,
    icon: ImageVector? = null,
    end: String? = null,
    resting: Color = MaterialTheme.colorScheme.surfaceContainer,
    maxLines: Int = Int.MAX_VALUE,
    isChosen: Boolean? = null,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val content = focusedContent(isFocused)
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .fillMaxWidth()
                .background(focusContainer(isFocused, resting = resting), RowShape)
                .clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onClick)
                .semantics { if (isChosen != null) selected = isChosen }
                .heightIn(min = 48.dp)
                .padding(horizontal = RowInset, vertical = 8.dp),
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, tint = content, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = text,
                style = TvText.body,
                color = content,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (under != null) Text(under, style = TvText.small, color = content.copy(alpha = UNDER_ALPHA))
        }
        if (end != null) Text(end, style = TvText.small, color = content)
        if (isChosen == true) {
            Icon(
                imageVector = ListenUpIcons.Check,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private val RowInset = 14.dp

/** Lets the words of the rows in here stand under the heading above them, rather than their edges. */
internal fun Modifier.outdent(): Modifier = offset(x = -RowInset)

private val RowShape = RoundedCornerShape(16.dp)
private const val UNDER_ALPHA = 0.72f

/**
 * One key of a pad of choices, like the one a PIN is typed on. [isChosen] keeps a line around the one in use. One that
 * isn't [enabled] keeps its place and may have the focus, but does nothing.
 */
@Composable
internal fun PadKey(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isChosen: Boolean = false,
    enabled: Boolean = true,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val edge = if (isChosen && !isFocused) MaterialTheme.colorScheme.onSurface else Color.Transparent
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .focusLift(isFocused, lifted = 1.06f)
                .background(focusContainer(isFocused, MaterialTheme.colorScheme.surfaceContainerHighest), PadShape)
                .border(2.dp, edge, PadShape)
                .selectable(
                    selected = isChosen,
                    interactionSource = interactions,
                    indication = null,
                    role = Role.Button,
                    onClick = { if (enabled) onClick() },
                ).semantics { if (!enabled) disabled() }
                .heightIn(min = 50.dp)
                .padding(horizontal = 6.dp, vertical = 8.dp),
    ) {
        Text(text = text, style = TvText.label, color = focusedContent(isFocused), textAlign = TextAlign.Center)
    }
}

/** Between the choices of a panel. */
internal val PadGap = 10.dp

private val PadShape = RoundedCornerShape(25.dp)
