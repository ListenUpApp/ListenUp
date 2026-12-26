package com.calypsan.listenup.client.features.profiles

import androidx.compose.ui.text.TextStyle
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.unit.IntOffset
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.motion.LocalReduceMotion
import com.calypsan.listenup.client.design.theme.Spacing
import kotlinx.coroutines.delay
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.profiles_pin_delete
import listenup.composeapp.generated.resources.profiles_pin_entered_a11y
import org.jetbrains.compose.resources.stringResource

private const val PIN_LENGTH = 4

/** How long the wrong digits stay, in the error colour, before they empty. */
private const val WRONG_SHOWS_MS = 450L

/** The digits typed so far. In memory only: a PIN must never reach the saved state of a screen. */
@Stable
internal class PinEntry(
    private val onPin: (String) -> Unit,
) {
    private var digits by mutableStateOf("")

    val count: Int get() = digits.length

    /** The digits showing were wrong and are about to empty. */
    var isWrong by mutableStateOf(false)
        private set

    /** Nothing was typed since the last problem, so its words still stand. */
    var showsProblem by mutableStateOf(true)
        private set

    fun type(digit: Char) {
        if (isWrong) clear()
        if (digits.length == PIN_LENGTH) return
        showsProblem = false
        digits += digit
        if (digits.length == PIN_LENGTH) onPin(digits)
    }

    fun delete() {
        if (isWrong) clear() else digits = digits.dropLast(1)
    }

    fun clear() {
        isWrong = false
        digits = ""
    }

    suspend fun rejected(shake: suspend () -> Unit) {
        showsProblem = true
        if (digits.length < PIN_LENGTH) return
        isWrong = true
        shake()
        delay(WRONG_SHOWS_MS)
        if (isWrong) clear()
    }

    /** Digits and Backspace from a hardware keyboard, the number pad's included. */
    fun onKey(event: KeyEvent): Boolean {
        val digit = event.utf16CodePoint.toChar()
        val isOurs = digit in '0'..'9' || event.key == Key.Backspace
        if (isOurs && event.type == KeyEventType.KeyDown) {
            if (event.key == Key.Backspace) delete() else type(digit)
        }
        return isOurs
    }
}

/**
 * The digits for one PIN. They empty whenever [step] changes, and after a [problem], which is felt and seen first.
 *
 * @param step What is being asked for; a PIN's second time is another step than its first.
 * @param shake Moves the dots, for those who let things move.
 */
@Composable
internal fun rememberPinEntry(
    step: Any?,
    problem: Any?,
    isBusy: Boolean,
    shake: suspend () -> Unit,
    onPin: (String) -> Unit,
): PinEntry {
    val currentOnPin by rememberUpdatedState(onPin)
    val entry = remember(step) { PinEntry { currentOnPin(it) } }
    val haptics = LocalHaptics.current
    LaunchedEffect(entry, problem, isBusy) {
        if (problem != null && !isBusy) {
            if (entry.count == PIN_LENGTH) haptics.reject()
            entry.rejected(shake)
        }
    }
    return entry
}

/** How far to the side the dots are, for the shake. */
@Composable
internal fun rememberShake(): DotShake {
    val reduceMotion by rememberUpdatedState(LocalReduceMotion.current)
    return remember { DotShake { !reduceMotion } }
}

@Stable
internal class DotShake(
    private val mayMove: () -> Boolean,
) {
    private val position = Animatable(0f)
    val offset: Dp get() = position.value.dp

    suspend fun run() {
        if (!mayMove()) return
        position.snapTo(SHAKE_WIDTH)
        position.animateTo(0f, spring(dampingRatio = 0.25f, stiffness = 1_200f))
    }

    private companion object {
        const val SHAKE_WIDTH = 14f
    }
}

/** Four places, each with a shape of its own once filled. The shape says nothing about the digit. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PinDots(
    entry: PinEntry,
    shake: DotShake,
    modifier: Modifier = Modifier,
) {
    val said = stringResource(Res.string.profiles_pin_entered_a11y, entry.count)
    val shapes: List<Shape> =
        [
            CircleShape,
            MaterialShapes.Diamond.toShape(),
            MaterialShapes.Slanted.toShape(),
            MaterialShapes.Square.toShape(),
        ]
    val color = if (entry.isWrong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(
        modifier =
            modifier
                .offset { IntOffset(shake.offset.roundToPx(), 0) }
                .clearAndSetSemantics {
                    contentDescription = said
                    liveRegion = LiveRegionMode.Polite
                },
        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
        shapes.forEachIndexed { index, shape ->
            val isFilled = index < entry.count
            Box(modifier = Modifier.size(DotPlace), contentAlignment = Alignment.Center) {
                if (isFilled) {
                    Box(Modifier.size(DotPlace).background(color, shape))
                } else {
                    Box(Modifier.size(18.dp).border(2.dp, MaterialTheme.colorScheme.outline, CircleShape))
                }
            }
        }
    }
}

private val DotPlace = 26.dp

/** The keys. Ten digits and Delete; the fourth digit submits, so there is no key for that. */
@Composable
internal fun PinKeys(
    entry: PinEntry,
    enabled: Boolean,
    keyHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val gap = 10.dp
    Column(modifier = modifier.width(KeysWidth), verticalArrangement = Arrangement.spacedBy(gap)) {
        ["123", "456", "789"].forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { digit ->
                    PinKey(enabled, keyHeight, onClick = { entry.type(digit) }) { DigitLabel(digit) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            Spacer(Modifier.weight(1f))
            PinKey(enabled, keyHeight, onClick = { entry.type('0') }) { DigitLabel('0') }
            PinKey(
                enabled = enabled,
                height = keyHeight,
                container = MaterialTheme.colorScheme.primaryContainer,
                onClick = entry::delete,
            ) {
                Icon(ListenUpIcons.Backspace, contentDescription = stringResource(Res.string.profiles_pin_delete))
            }
        }
    }
}

private val KeysWidth = 324.dp

@Composable
private fun DigitLabel(digit: Char) {
    Text(
        text = digit.toString(),
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
    )
}

/** A key: a pill at rest that squares off, in the brand's colour, under the finger. */
@Composable
private fun RowScope.PinKey(
    enabled: Boolean,
    height: Dp,
    onClick: () -> Unit,
    container: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    content: @Composable () -> Unit,
) {
    val haptics = LocalHaptics.current
    val interactions = remember { MutableInteractionSource() }
    val isPressed by interactions.collectIsPressedAsState()
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (isPressed) 18.dp else height / 2)
    Box(
        modifier =
            Modifier
                .weight(1f)
                .height(height)
                .alpha(if (enabled) 1f else 0.45f)
                .clip(shape)
                .background(if (isPressed) colors.primary else container)
                .clickable(interactionSource = interactions, indication = null, enabled = enabled, role = Role.Button) {
                    haptics.press()
                    onClick()
                },
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides
                if (isPressed) colors.onPrimary else colors.onSurface,
            content = content,
        )
    }
}

/** A line of words under the dots, spoken as it appears. */
@Composable
internal fun PinProblemText(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = ListenUpIcons.ErrorOutline,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    Row(
        modifier = modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive },
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp),
        )
        Text(text, style = style, color = MaterialTheme.colorScheme.error)
    }
}
