package com.calypsan.listenup.client.features.bulkedit

import com.calypsan.listenup.api.dto.BookUpdate
import androidx.compose.foundation.text.input.InputTransformation
import com.calypsan.listenup.client.design.components.transformedBy
import com.calypsan.listenup.client.design.components.limitedTo
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.TextFieldState
import com.calypsan.listenup.client.design.components.rememberForwardingTextFieldState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.ListenUpTextField
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.bulkedit.BulkEdit
import com.calypsan.listenup.client.presentation.bulkedit.BulkEditPreviewRow
import com.calypsan.listenup.client.presentation.bulkedit.BulkEditUiState
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.bulk_edit_clear_field
import listenup.composeapp.generated.resources.bulk_edit_consequence_ai_left_alone
import listenup.composeapp.generated.resources.bulk_edit_consequence_ai_left_alone_one
import listenup.composeapp.generated.resources.bulk_edit_consequence_ai_no_narrator
import listenup.composeapp.generated.resources.bulk_edit_consequence_ai_no_narrator_one
import listenup.composeapp.generated.resources.bulk_edit_consequence_agreed_one
import listenup.composeapp.generated.resources.bulk_edit_consequence_agreed_plural
import listenup.composeapp.generated.resources.bulk_edit_consequence_differs_one
import listenup.composeapp.generated.resources.bulk_edit_consequence_differs_plural
import listenup.composeapp.generated.resources.bulk_edit_consequence_written_none
import listenup.composeapp.generated.resources.bulk_edit_consequence_written_one
import listenup.composeapp.generated.resources.bulk_edit_consequence_written_plural
import listenup.composeapp.generated.resources.bulk_edit_consequence_written_single_book
import listenup.composeapp.generated.resources.bulk_edit_language
import listenup.composeapp.generated.resources.bulk_edit_multiple_values
import listenup.composeapp.generated.resources.bulk_edit_publisher
import listenup.composeapp.generated.resources.bulk_edit_year
import org.jetbrains.compose.resources.stringResource

/** Gap between the three field blocks; each block is a field plus its consequence line. */
private val FieldGap = 20.dp

/** The consequence line's leading glyph is a marker, not an illustration — keep it small. */
private val ConsequenceIconSize = 14.dp

/**
 * The bulk editor's fields.
 *
 * Every field starts **empty**, and empty means "do not touch". Where the selection already agrees
 * on a value it appears as placeholder text; where books differ the placeholder reads "Multiple
 * values". Placeholder, never value — that is what makes "the user typed something" and "this field
 * produces an instruction" the same condition, so there is no separate dirty-tracking to drift out
 * of sync with the form, and saving cannot rewrite a field nobody touched.
 *
 * A placeholder is only safe to read if the reader knows it will not be written, so every field
 * carries a consequence line saying so in words. That sentence is the feature: the outline colour
 * tells you the field changed, the sentence tells you what changing it *does* — to how many books,
 * and how many it leaves alone.
 *
 * Nothing is trimmed here. `actionsFor` trims when it plans, and trimming per keystroke would
 * re-render `"Tor "` as `"Tor"`, leaving no way to ever type `"Tor Books"`.
 *
 * @param state the current editing state, for its instruction values, shared-value hints and the
 *   per-field counts the consequence lines are built from.
 * @param onPublisherChange the publisher field changed.
 * @param onYearChange the year field changed; null when it is empty or not a number, which removes
 *   the instruction rather than writing an empty year.
 * @param onLanguageChange the language field changed.
 * @param modifier Modifier for the form.
 * @param stacked true for one field per row (the phone), false to pair the year and the language
 *   beneath a full-width publisher — the shape Book Edit's Publishing card takes on a wide window.
 */
@Composable
fun BulkEditForm(
    state: BulkEditUiState.Editing,
    onPublisherChange: (String) -> Unit,
    onYearChange: (Int?) -> Unit,
    onLanguageChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    stacked: Boolean = true,
) {
    val mixed = stringResource(Res.string.bulk_edit_multiple_values)
    val enabled = !state.isApplying
    // The fields own what the person types; the ViewModel hears the parsed instruction. Over-long or
    // non-numeric input is refused inside the field, so the form never shows text the instruction
    // list does not hold.
    val publisherState = rememberForwardingTextFieldState(state.publisherInput, onEdited = onPublisherChange)
    val yearState = rememberForwardingTextFieldState(state.yearInput) { onYearChange(it.toIntOrNull()) }
    val languageState = rememberForwardingTextFieldState(state.languageInput, onEdited = onLanguageChange)

    val publisher: @Composable (Modifier) -> Unit = { fieldModifier ->
        PublishingField(
            state = publisherState,
            inputTransformation = publisherLimit,
            label = stringResource(Res.string.bulk_edit_publisher),
            placeholder = state.sharedPublisher ?: mixed,
            leadingIcon = ListenUpIcons.Business,
            consequence = state.consequenceOf<BulkEdit.SetPublisher>(state.sharedPublisher),
            enabled = enabled,
            modifier = fieldModifier,
        )
    }
    val year: @Composable (Modifier) -> Unit = { fieldModifier ->
        PublishingField(
            state = yearState,
            inputTransformation = yearDigits,
            label = stringResource(Res.string.bulk_edit_year),
            placeholder = state.sharedPublishYear?.toString() ?: mixed,
            leadingIcon = ListenUpIcons.CalendarMonth,
            consequence = state.consequenceOf<BulkEdit.SetPublishYear>(state.sharedPublishYear?.toString()),
            enabled = enabled,
            modifier = fieldModifier,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
    val language: @Composable (Modifier) -> Unit = { fieldModifier ->
        PublishingField(
            state = languageState,
            inputTransformation = languageLimit,
            label = stringResource(Res.string.bulk_edit_language),
            placeholder = state.sharedLanguage ?: mixed,
            leadingIcon = ListenUpIcons.Language,
            consequence = state.consequenceOf<BulkEdit.SetLanguage>(state.sharedLanguage),
            enabled = enabled,
            modifier = fieldModifier,
        )
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FieldGap)) {
        publisher(Modifier.fillMaxWidth())
        if (stacked) {
            year(Modifier.fillMaxWidth())
            language(Modifier.fillMaxWidth())
        } else {
            // The publisher keeps the full width even here: a leading icon plus a real publisher
            // name at half width ellipses, and a value that ellipses is exactly the small lie this
            // screen cannot afford. A year and a language both fit.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FieldGap)) {
                year(Modifier.weight(1f))
                language(Modifier.weight(1f))
            }
        }
    }
}

/**
 * One field, the sentence that says what leaving it — or not — will do, and the way back.
 *
 * An untouched field and a touched one have to be unmistakable, because the whole safety of the
 * screen rests on reading them apart: an untouched one shows what the books already say and writes
 * nothing, a touched one is an instruction that will be written to as many books as the sentence
 * beneath it names. So they differ on four signals at once — outline colour, label colour, leading
 * icon tint, and the presence of a clear button — not one. One signal can be missed.
 *
 * The clear button is the way back, and it is not a nicety: on this screen a stray keystroke arms a
 * forty-book write with no undo, and clearing the field is what disarms it. It reports the empty
 * value through the same handler as typing, so removing an instruction and never making one stay
 * the same code path.
 */
@Composable
private fun PublishingField(
    state: TextFieldState,
    inputTransformation: InputTransformation,
    label: String,
    placeholder: String,
    leadingIcon: ImageVector,
    consequence: FieldConsequence,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val armed = state.text.isNotEmpty()
    Column(modifier) {
        ListenUpTextField(
            state = state,
            inputTransformation = inputTransformation,
            label = label,
            placeholder = placeholder,
            enabled = enabled,
            keyboardOptions = keyboardOptions,
            leadingIcon = leadingIcon,
            colors = if (armed) armedFieldColors() else null,
            trailingContent =
                if (!armed) {
                    null
                } else {
                    {
                        IconButton(onClick = state::clearText, enabled = enabled) {
                            Icon(
                                imageVector = ListenUpIcons.Close,
                                contentDescription = stringResource(Res.string.bulk_edit_clear_field, label),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
        )
        ConsequenceLine(consequence)
    }
}

/**
 * The accent an armed field wears while it is not focused.
 *
 * Material already shouts about the *focused* field; this screen has to shout about the field that
 * holds an instruction, which is a different and longer-lived fact — you type a publisher, move on,
 * and only look back at the form once, right before committing. Only the unfocused roles are
 * overridden, so focus still reads as focus on top of it.
 */
@Composable
internal fun armedFieldColors(): TextFieldColors =
    OutlinedTextFieldDefaults.colors(
        unfocusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedLabelColor = MaterialTheme.colorScheme.primary,
        unfocusedLeadingIconColor = MaterialTheme.colorScheme.primary,
    )

/**
 * What this field will do to the selection, in a whole sentence.
 *
 * Tinted and arrowed only when it promises movement. A typed value the whole selection already
 * holds gets the quiet treatment — an accent there would promise a change the preview underneath is
 * about to deny, and two parts of one screen disagreeing is worse than either being silent.
 */
@Composable
internal fun ConsequenceLine(consequence: FieldConsequence) {
    val colors = MaterialTheme.colorScheme
    val loud = consequence.writes
    val tint = if (loud) colors.primary else colors.onSurfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = consequence.icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(ConsequenceIconSize).padding(top = 2.dp),
        )
        Text(
            text = listOfNotNull(consequence.text, consequence.note).joinToString(" "),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (loud) FontWeight.Bold else FontWeight.Medium,
            color = tint,
        )
    }
}

/**
 * One field's consequence line, resolved.
 *
 * @property text the whole sentence, already localized and counted.
 * @property icon the marker: an arrow when something will be written, a dash when a typed value
 *   turns out to change nothing, an open padlock when the field is untouched and safe.
 * @property writes true only when at least one book would actually be written to — the single
 *   condition that earns the accent colour.
 * @property note a second sentence for the books this field passes over, or null.
 */
internal data class FieldConsequence(
    val text: String,
    val icon: ImageVector,
    val writes: Boolean,
    val note: String? = null,
)

/**
 * The consequence of the instruction of type [T], given the value the selection agrees on.
 *
 * Three states, and they are the whole point of the screen:
 *  - **typed** — the field has produced an instruction, so it counts the books that would actually
 *    change. The count is this field's own preview row, never the screen's total: a field whose
 *    value 28 books already hold says twelve, not forty.
 *  - **agreed** — untouched, and every loaded book already says the same thing. The value is named
 *    so the reader can see what they would be replacing without risking it.
 *  - **differs** — untouched, and there is no single value to name. With one book that means the
 *    field is simply empty; with more, that the books disagree. Either way nothing is written.
 */
@Composable
private inline fun <reified T : BulkEdit> BulkEditUiState.Editing.consequenceOf(
    sharedValue: String?,
): FieldConsequence = armedConsequenceOf<T>() ?: untouchedConsequence(sharedValue)

/**
 * What an **armed** field of type [T] promises, or null when nothing has been typed or picked into
 * it.
 *
 * Shared with the relation fields, which arm and disarm exactly as the text fields do but have no
 * "the books already agree" state to fall back to — a genre is not a value a selection can share,
 * it is a thing each book either carries or does not.
 */
@Composable
internal inline fun <reified T : BulkEdit> BulkEditUiState.Editing.armedConsequenceOf(): FieldConsequence? {
    val typed = edits.any { it is T }
    if (typed) {
        val row = preview.firstOrNull { it.edit is T }
        val affected = row?.affectedCount ?: 0
        val aiNote = row?.let { aiNarratedNote(it) }
        val arrow = ListenUpIcons.ArrowForward
        return when {
            affected == 0 && aiNote != null -> {
                FieldConsequence(text = aiNote, icon = ListenUpIcons.Remove, writes = false)
            }

            affected == 0 -> {
                FieldConsequence(
                    text = stringResource(Res.string.bulk_edit_consequence_written_none),
                    icon = ListenUpIcons.Remove,
                    writes = false,
                )
            }

            bookCount == 1 -> {
                FieldConsequence(
                    text = stringResource(Res.string.bulk_edit_consequence_written_single_book),
                    icon = arrow,
                    writes = true,
                    note = aiNote,
                )
            }

            affected == 1 -> {
                FieldConsequence(
                    text = stringResource(Res.string.bulk_edit_consequence_written_one, bookCount),
                    icon = arrow,
                    writes = true,
                    note = aiNote,
                )
            }

            else -> {
                FieldConsequence(
                    text = stringResource(Res.string.bulk_edit_consequence_written_plural, affected, bookCount),
                    icon = arrow,
                    writes = true,
                    note = aiNote,
                )
            }
        }
    }
    return null
}

/**
 * Why some books don't get the narrator [row] adds, or null when none is narrated by AI. "Left alone"
 * only when it is true: the same instruction may add an author, whom those books do get.
 */
@Composable
internal fun aiNarratedNote(row: BulkEditPreviewRow): String? {
    val count = row.aiNarratedCount
    return when {
        count == 0 -> null
        row.leavesAiNarratedAlone && count == 1 -> stringResource(Res.string.bulk_edit_consequence_ai_left_alone_one)
        row.leavesAiNarratedAlone -> stringResource(Res.string.bulk_edit_consequence_ai_left_alone, count)
        count == 1 -> stringResource(Res.string.bulk_edit_consequence_ai_no_narrator_one)
        else -> stringResource(Res.string.bulk_edit_consequence_ai_no_narrator, count)
    }
}

/** What an untouched publishing field says: the value the books agree on, or that they do not. */
@Composable
private fun BulkEditUiState.Editing.untouchedConsequence(sharedValue: String?): FieldConsequence {
    val text =
        when {
            sharedValue != null && bookCount == 1 -> {
                stringResource(Res.string.bulk_edit_consequence_agreed_one, sharedValue)
            }

            sharedValue != null -> {
                stringResource(Res.string.bulk_edit_consequence_agreed_plural, bookCount, sharedValue)
            }

            bookCount == 1 -> {
                stringResource(Res.string.bulk_edit_consequence_differs_one)
            }

            else -> {
                stringResource(Res.string.bulk_edit_consequence_differs_plural, bookCount)
            }
        }
    return FieldConsequence(text = text, icon = ListenUpIcons.LockOpen, writes = false)
}

private val publisherLimit = limitedTo(BookUpdate.MAX_PUBLISHER)
private val languageLimit = limitedTo(BookUpdate.MAX_LANGUAGE)
private val yearDigits = transformedBy { it.filter(Char::isDigit).take(YEAR_DIGITS) }
private const val YEAR_DIGITS = 4
