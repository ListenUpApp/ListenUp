package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.calypsan.listenup.client.features.devicesignin.roomText
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.library_jump_index_label
import listenup.composeapp.generated.resources.tv_letter_a11y
import org.jetbrains.compose.resources.stringResource

/** Left of the grid, for [TvPlaces]. */
internal const val LETTER = "letter"

private val ColumnWidth = 75.dp
private val bigLetter: TextStyle @Composable get() = roomText(56.sp, 64.sp, FontWeight.Bold)

/**
 * The letter the list stands at, between the ones before and after it. Up and Down go letter by letter, OK opens them
 * all.
 *
 * @param step Which of [letters] it stands at.
 * @param onStep Goes to another.
 * @param onRight Back among the things it is a list of.
 */
@Composable
internal fun TvLetterColumn(
    letters: TvLetters,
    step: Int,
    onStep: (step: Int) -> Unit,
    onOpen: () -> Unit,
    onRight: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val hold = remember { HeldRows() }
    val content = focusedContent(isFocused)
    val quiet = content.copy(alpha = QUIET_LETTER)
    val spoken = stringResource(Res.string.tv_letter_a11y, letters.steps[step].letter)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier =
            modifier
                .width(ColumnWidth)
                .background(focusContainer(isFocused, resting = Color.Transparent), CircleShape)
                .onPreviewKeyEvent { event ->
                    val isDown = event.type == KeyEventType.KeyDown
                    val by = if (event.key in Arrows) hold.rows(event.key, isDown).coerceAtMost(1) else 0
                    when (event.key) {
                        Key.DirectionUp -> {
                            if (isDown && by != 0 && step > 0) onStep(step - 1)
                            // From the first letter Up goes on to what stands above, unless it is being held.
                            isDown && (step > 0 || hold.isHeld)
                        }

                        Key.DirectionDown -> {
                            if (isDown && by != 0 && step < letters.steps.lastIndex) onStep(step + 1)
                            true
                        }

                        Key.DirectionRight -> {
                            if (isDown) onRight()
                            true
                        }

                        else -> {
                            false
                        }
                    }
                }.clickable(interactionSource = interactions, indication = null, role = Role.Button, onClick = onOpen)
                .semantics { contentDescription = spoken }
                .padding(vertical = 20.dp),
    ) {
        Beside(letters.steps.getOrNull(step - 1)?.letter, quiet)
        Text(
            text = letters.steps[step].letter,
            style = bigLetter,
            color = content,
            modifier = Modifier.clearAndSetSemantics {},
        )
        Beside(letters.steps.getOrNull(step + 1)?.letter, quiet)
    }
}

private const val QUIET_LETTER = 0.72f

@Composable
private fun Beside(
    letter: String?,
    color: Color,
) {
    Text(text = letter.orEmpty(), style = TvText.head, color = color, modifier = Modifier.clearAndSetSemantics {})
}

private const val LETTERS_ACROSS = 6
private val LetterGap = 9.dp

/** All the letters at once. One with nothing under it is dim and is passed over. */
@Composable
internal fun JumpPanel(
    isOpen: Boolean,
    letters: TvLetters,
    step: Int,
    onStep: (step: Int) -> Unit,
    onClose: () -> Unit,
) {
    TvPanel(isOpen = isOpen, title = stringResource(Res.string.library_jump_index_label), onClose = onClose) {
        val here = remember { FocusRequester() }
        val opened = remember { step }
        LaunchedEffect(Unit) { here.requestFocus() }
        Column(
            verticalArrangement = Arrangement.spacedBy(LetterGap),
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(6.dp),
        ) {
            letters.alphabet().chunked(LETTERS_ACROSS).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LetterGap)) {
                    row.forEach { [letter, leadsTo] ->
                        if (leadsTo == null) {
                            NoLetter(letter, Modifier.weight(1f))
                        } else {
                            PadKey(
                                text = letter,
                                onClick = { onStep(leadsTo) },
                                isChosen = leadsTo == opened,
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .then(if (leadsTo == opened) Modifier.focusRequester(here) else Modifier),
                            )
                        }
                    }
                    repeat(LETTERS_ACROSS - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun NoLetter(
    letter: String,
    modifier: Modifier,
) {
    Box(modifier.heightIn(min = 50.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text(letter, style = TvText.label, color = focusedContent(false).copy(alpha = NO_LETTER))
    }
}

private const val NO_LETTER = 0.3f
