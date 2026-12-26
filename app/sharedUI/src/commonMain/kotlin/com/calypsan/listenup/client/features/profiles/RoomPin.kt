package com.calypsan.listenup.client.features.profiles

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.components.NamedAvatar
import com.calypsan.listenup.client.features.devicesignin.RoomEdges
import com.calypsan.listenup.client.features.devicesignin.RoomTheme
import com.calypsan.listenup.client.features.devicesignin.roomText
import com.calypsan.listenup.client.presentation.profiles.ProfileFace
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.profiles_pin_delete
import listenup.composeapp.generated.resources.profiles_pin_number_keys
import org.jetbrains.compose.resources.stringResource

private val KeyGap = 12.dp
private const val FOCUSED_KEY_SCALE = 1.1f

/**
 * [PinScreen] for a remote: the words and dots on the left, the keys on the right. The whole room can see the focus
 * move, so nothing says which key was pressed, and every digit starts from the 5 again.
 */
@Composable
internal fun RoomPin(
    entry: PinEntry,
    shake: DotShake,
    problemText: String?,
    isBusy: Boolean,
    footer: @Composable () -> Unit,
    header: @Composable () -> Unit,
) {
    val middle = remember { FocusRequester() }
    LaunchedEffect(Unit) { middle.requestFocus() }
    RoomTheme {
        Row(
            modifier =
                Modifier
                    .fillMaxSize()
                    .onKeyEvent { !isBusy && entry.onKey(it) }
                    .padding(RoomEdges),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                header()
                PinDots(entry, shake, Modifier.padding(top = 28.dp))
                // Room for the longest of these, so that nothing moves.
                Box(
                    modifier = Modifier.padding(top = 20.dp).heightIn(min = 72.dp).widthIn(max = 320.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    when {
                        isBusy -> {
                            LateLoader()
                        }

                        problemText != null -> {
                            PinProblemText(problemText, style = roomText(size = 17.sp, line = 23.sp))
                        }

                        else -> {
                            Text(
                                text = stringResource(Res.string.profiles_pin_number_keys),
                                style = roomText(size = 16.sp, line = 22.sp),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                RoomKeys(
                    onDigit = { digit ->
                        if (!isBusy) entry.type(digit)
                        middle.requestFocus()
                    },
                    onDelete = { if (!isBusy) entry.delete() },
                    middle = middle,
                )
                Box(Modifier.padding(top = 22.dp)) { footer() }
            }
        }
    }
}

/** They stay focusable while a PIN is checked: a key that can't have the focus would drop it. */
@Composable
private fun RoomKeys(
    onDigit: (Char) -> Unit,
    onDelete: () -> Unit,
    middle: FocusRequester,
) {
    Column(verticalArrangement = Arrangement.spacedBy(KeyGap)) {
        ["123", "456", "789"].forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(KeyGap)) {
                row.forEach { digit ->
                    RoomKey(
                        onClick = { onDigit(digit) },
                        modifier = if (digit == '5') Modifier.focusRequester(middle) else Modifier,
                    ) { color -> RoomDigit(digit, color) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(KeyGap)) {
            Spacer(Modifier.size(KeyWidth, KeyHeight))
            RoomKey(onClick = { onDigit('0') }) { color -> RoomDigit('0', color) }
            RoomKey(onClick = onDelete) { color ->
                Icon(
                    imageVector = ListenUpIcons.Backspace,
                    contentDescription = stringResource(Res.string.profiles_pin_delete),
                    tint = color,
                )
            }
        }
    }
}

private val KeyWidth = 88.dp
private val KeyHeight = 64.dp

@Composable
private fun RoomDigit(
    digit: Char,
    color: Color,
) {
    Text(digit.toString(), style = roomText(size = 28.sp, line = 34.sp, weight = FontWeight.SemiBold), color = color)
}

@Composable
private fun RoomKey(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (Color) -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isFocused) FOCUSED_KEY_SCALE else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
    )
    val colors = MaterialTheme.colorScheme
    Box(
        modifier =
            modifier
                .size(KeyWidth, KeyHeight)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.background(
                    color = if (isFocused) colors.onSurface else colors.surfaceContainerHigh,
                    shape = RoundedCornerShape(if (isFocused) 22.dp else KeyHeight / 2),
                ).clickable(
                    interactionSource = interactions,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                ),
        contentAlignment = Alignment.Center,
    ) { content(if (isFocused) colors.surface else colors.onSurface) }
}

/** A title and a line under it, in the middle of their column. */
@Composable
internal fun RoomWords(
    title: String,
    text: String,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = title,
            style = roomText(size = 36.sp, line = 44.sp, weight = FontWeight.Bold),
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = text,
            style = roomText(size = 19.sp, line = 26.sp),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/** [ProfileMessage] for a remote, whose own Back leads out of it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoomMessage(
    title: String,
    texts: List<String>,
    face: ProfileFace? = null,
    header: (@Composable () -> Unit)? = null,
    actions: @Composable () -> Unit,
) {
    RoomTheme {
        Box(Modifier.fillMaxSize().padding(RoomEdges), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier.widthIn(max = 600.dp).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (face != null) NamedAvatar(face.userId, face.name)
                header?.invoke()
                MessageWords(title, texts)
                FlowRow(
                    // The focused button grows past its place, which the scrolling would cut off.
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) { actions() }
            }
        }
    }
}

@Composable
private fun ColumnScope.MessageWords(
    title: String,
    texts: List<String>,
) {
    Text(
        text = title,
        style = roomText(size = 34.sp, line = 42.sp, weight = FontWeight.Bold),
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() },
    )
    texts.forEach { text ->
        Text(
            text = text,
            style = roomText(size = 18.sp, line = 25.sp),
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 540.dp).align(Alignment.CenterHorizontally),
        )
    }
}
