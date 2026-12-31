package com.calypsan.listenup.client.features.auth.components

import com.calypsan.listenup.client.design.LocalDeviceContext
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.transformedBy
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.input.then
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.calypsan.listenup.client.design.components.DISABLED_CONTENT_ALPHA
import com.calypsan.listenup.client.design.util.isLargeFontScale
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.device_sign_in_code_field
import org.jetbrains.compose.resources.stringResource

/**
 * How many characters the out-of-band reset code carries. Must match the server's
 * `ReadableCodeGenerator` (4 + 4, spoken as `YGFD-NBRW`) — a shorter row of cells silently
 * truncates real codes and makes completion impossible.
 */
const val CODE_LENGTH: Int = 8

/** Test tag on each rendered character cell. */
const val CODE_BOX_TAG: String = "code-box"

/** Test tag on the single real text field behind the cells. */
const val CODE_FIELD_TAG: String = "code-field"

/**
 * The reset code as eight separate cells, grouped four-and-four.
 *
 * Someone is reading this code to the requester over the phone or across a room, so the characters
 * are grouped rather than run together in one field — easier to key, and far easier to re-check
 * against what you were just told.
 *
 * There is exactly one real text field; the cells are its decoration. That keeps a single cursor,
 * one IME session and working paste, rather than six fields fighting over focus.
 *
 * Input is folded to the same alphabet the server's `normalize()` accepts — upper-cased, anything
 * outside `[0-9A-Z]` dropped — so a pasted `K4M9-TQ` and a typed `k4m9tq` both arrive as the code
 * the admin actually read out. This mirrors the server rather than adding a second rule: the
 * separator a person naturally speaks or types is the most likely mistranscription, and rejecting
 * it would fail the exact user this flow exists to rescue.
 *
 * The caller owns the [state]; normalisation runs inside the field as an input transformation, so
 * the text the screen forwards is already the code the server would read and nothing echoes back.
 *
 * The cell the next letter goes to is outlined while the field has the focus. The cells share the width there is, up
 * to their full size; at a large font they stand in two rows of four, so the letters have room to grow.
 *
 * @param isResting Whether the code can't be changed now, because it is being checked: the cells fade, and what is
 *   typed is dropped. The keyboard stays, for a code that turns out wrong.
 */
@Composable
internal fun CodeBoxes(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    isResting: Boolean = false,
    imeAction: ImeAction = ImeAction.Next,
    onDone: () -> Unit = {},
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val isLocked by rememberUpdatedState(isResting)
    val name = stringResource(Res.string.device_sign_in_code_field)
    BasicTextField(
        state = state,
        // Normalise before storing. The caret follows the normalised text; the code is only ever
        // appended to, and the alphabet is uppercase ASCII with a hidden caret, so there is no
        // composition UI to preserve.
        inputTransformation = remember { codeInputTransformation.then { if (isLocked) revertAllChanges() } },
        modifier = modifier.testTag(CODE_FIELD_TAG).semantics { contentDescription = name },
        textStyle = MaterialTheme.typography.headlineSmall,
        // The cells carry their own focus affordance; a caret floating over them would be a second,
        // conflicting one.
        cursorBrush = SolidColor(Color.Transparent),
        keyboardOptions =
            KeyboardOptions(
                keyboardType = KeyboardType.Text,
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                imeAction = imeAction,
                // A television's keyboard hides the page, so it waits for OK on the boxes.
                showKeyboardOnFocus = if (LocalDeviceContext.current.isLeanback) false else null,
            ),
        onKeyboardAction = KeyboardActionHandler { onDone() },
        lineLimits = TextFieldLineLimits.SingleLine,
        interactionSource = interactions,
        decorator = {
            CodeCells(
                value = state.text.toString(),
                isError = isError,
                next = if (isFocused && !isResting) state.text.length else null,
                modifier = Modifier.alpha(if (isResting) DISABLED_CONTENT_ALPHA else 1f),
            )
        },
    )
}

/** @param next the cell the next letter goes to, or null when none is to be shown. */
@Composable
private fun CodeCells(
    value: String,
    isError: Boolean,
    next: Int?,
    modifier: Modifier = Modifier,
) {
    val cell: @Composable (Int, Modifier) -> Unit = { index, cellModifier ->
        CodeCell(
            character = value.getOrNull(index),
            isError = isError,
            isNext = index == next,
            modifier = cellModifier,
        )
    }
    if (isLargeFontScale()) {
        Column(modifier.widthIn(max = LARGE_CODE_WIDTH), verticalArrangement = Arrangement.spacedBy(LARGE_CELL_GAP)) {
            for (row in (0 until CODE_LENGTH).chunked(CODE_LENGTH / 2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(LARGE_CELL_GAP)) {
                    row.forEach { index -> cell(index, Modifier.weight(1f).heightIn(min = LARGE_CELL_HEIGHT)) }
                }
            }
        }
    } else {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(CELL_GAP),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(CODE_LENGTH) { index ->
                // The gap after the fourth cell is the same break the code is spoken with.
                if (index == CODE_LENGTH / 2) {
                    Box(
                        Modifier
                            .width(GROUP_DASH_WIDTH)
                            .height(GROUP_DASH_HEIGHT)
                            .clip(MaterialTheme.shapes.extraSmall)
                            .background(MaterialTheme.colorScheme.outlineVariant),
                    )
                }
                cell(index, Modifier.weight(1f, fill = false).width(CELL_WIDTH).height(CELL_HEIGHT))
            }
        }
    }
}

@Composable
private fun CodeCell(
    character: Char?,
    isError: Boolean,
    isNext: Boolean,
    modifier: Modifier = Modifier,
) {
    val container =
        if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    val ink = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
    val shape = MaterialTheme.shapes.medium
    val outline = if (isNext) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier
    Box(
        modifier =
            modifier
                .testTag(CODE_BOX_TAG)
                .clip(shape)
                .background(container)
                .then(outline),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = character?.toString().orEmpty(),
            style = MaterialTheme.typography.headlineSmall,
            color = ink,
            textAlign = TextAlign.Center,
        )
    }
}

/** Upper-case, `[0-9A-Z]` only, never longer than the code — the server's own normalise. */
private fun String.normalizedCode(): String = uppercase().filter { it in '0'..'9' || it in 'A'..'Z' }.take(CODE_LENGTH)

private val codeInputTransformation = transformedBy { it.normalizedCode() }

// A cell's most; on a narrow phone the cells share what there is.
private val CELL_WIDTH = 36.dp

private val CELL_HEIGHT = 52.dp

private val CELL_GAP = 6.dp

private val GROUP_DASH_WIDTH = 12.dp

private val GROUP_DASH_HEIGHT = 3.dp

private val LARGE_CELL_HEIGHT = 72.dp

private val LARGE_CELL_GAP = 12.dp

private val LARGE_CODE_WIDTH = 360.dp
