package com.calypsan.listenup.client.features.tv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.util.PlatformBackHandler

private val PanelWidth = 410.dp
private val WiderPanel = 450.dp
private const val LARGE_TEXT = 1.2f
private const val SCRIM = 0.62f

/**
 * A few choices at the right of the screen, over what was there. Back closes it, and so does Left where nothing
 * stands further left. While it is open the focus can't leave it.
 *
 * What is under it must not take the focus or be read out meanwhile: see [behindPanel].
 */
@Composable
internal fun TvPanel(
    isOpen: Boolean,
    title: String,
    onClose: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    PlatformBackHandler(enabled = isOpen, onBack = onClose)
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
                        .width(if (LocalDensity.current.fontScale > LARGE_TEXT) WiderPanel else PanelWidth)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .semantics { paneTitle = title }
                        // Only a Left nothing inside has used comes out this far.
                        .onKeyEvent { event ->
                            val isLeft = event.key == Key.DirectionLeft && event.type == KeyEventType.KeyDown
                            if (isLeft) onClose()
                            isLeft
                        }.focusProperties { onExit = { if (isOpen) cancelFocusChange() } }
                        .focusGroup()
                        .padding(start = 32.dp, top = 36.dp, end = TvEdge, bottom = 30.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TvHeading(title, Modifier.padding(start = 10.dp, bottom = 12.dp))
                content()
            }
        }
    }
}

/** One choice in a panel, or in any list. [under] says what choosing it does, where the name doesn't. */
@Composable
internal fun TvListRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    under: String? = null,
    icon: ImageVector? = null,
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
                .background(focusContainer(isFocused, resting = MaterialTheme.colorScheme.surfaceContainer), RowShape)
                .clickable(interactions, indication = null, role = Role.Button, onClick = onClick)
                .heightIn(min = 48.dp)
                .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(22.dp))
        Column {
            Text(text, style = TvText.body, color = content)
            if (under != null) Text(under, style = TvText.small, color = content.copy(alpha = UNDER_ALPHA))
        }
    }
}

private val RowShape = RoundedCornerShape(16.dp)
private const val UNDER_ALPHA = 0.72f
