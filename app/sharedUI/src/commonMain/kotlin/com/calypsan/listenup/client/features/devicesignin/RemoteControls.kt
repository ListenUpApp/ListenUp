package com.calypsan.listenup.client.features.devicesignin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.design.theme.Spacing
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import com.calypsan.listenup.client.design.LocalDeviceContext
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.CompositionLocalProvider

private const val FOCUSED_SCALE = 1.06f

/**
 * A button for a remote, seen from across a room: with focus it turns light and grows.
 *
 * @param whyNot Why it can't be used now. It keeps its place and may have focus, and says so instead of acting.
 */
@Composable
internal fun RemoteButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    whyNot: String? = null,
    icon: ImageVector? = null,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(
        targetValue = if (isFocused) colors.onSurface else colors.surfaceContainerHigh,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
    )
    val scale by animateFloatAsState(
        targetValue = if (isFocused) FOCUSED_SCALE else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
    )
    val content =
        when {
            isFocused -> colors.surface
            whyNot != null -> colors.onSurfaceVariant
            else -> colors.onSurface
        }
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0.5f)
                }.background(container, CircleShape)
                .clickable(interactions, indication = null, role = Role.Button) { if (whyNot == null) onClick() }
                .semantics {
                    if (whyNot != null) {
                        disabled()
                        stateDescription = whyNot
                    }
                }.heightIn(min = 44.dp)
                .padding(horizontal = Spacing.xl, vertical = 10.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = content,
            )
        }
        Text(
            text = text,
            color = content,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
        )
    }
}

private val RingGap = 5.dp
private val RingWidth = 5.dp

/** The thick ring around whatever has a remote's focus, a little clear of its [corner]. */
@Composable
internal fun Modifier.focusRing(
    isFocused: Boolean,
    corner: Dp,
): Modifier {
    val color = MaterialTheme.colorScheme.onSurface
    return drawBehind {
        if (!isFocused) return@drawBehind
        val outset = (RingGap + RingWidth / 2).toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(-outset, -outset),
            size = Size(size.width + 2 * outset, size.height + 2 * outset),
            cornerRadius = CornerRadius(corner.toPx() + outset),
            style = Stroke(RingWidth.toPx()),
        )
    }
}

/**
 * Lets the small controls in [content] be only as large as they look where a remote moves the focus. The room kept for
 * a finger would hold [remoteFocusRing] off them.
 */
@Composable
internal fun TouchTargetsOnlyForTouch(content: @Composable () -> Unit) {
    val least = if (LocalDeviceContext.current.isLeanback) 0.dp else LocalMinimumInteractiveComponentSize.current
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides least, content = content)
}

/** [focusRing] for a control with a look of its own, shown only where a remote moves the focus. */
@Composable
internal fun Modifier.remoteFocusRing(corner: Dp): Modifier {
    if (!LocalDeviceContext.current.isLeanback) return this
    var isFocused by remember { mutableStateOf(false) }
    return onFocusChanged { isFocused = it.hasFocus }.focusRing(isFocused, corner)
}
