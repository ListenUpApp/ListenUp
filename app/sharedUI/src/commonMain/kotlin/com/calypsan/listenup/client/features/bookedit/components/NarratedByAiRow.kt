package com.calypsan.listenup.client.features.bookedit.components

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.design.components.CheckboxRow
import com.calypsan.listenup.client.design.components.ExplainedName
import com.calypsan.listenup.client.design.components.ExplainedOption
import com.calypsan.listenup.client.design.components.reason
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.presentation.bookedit.AiNarrationNote
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_edit_ai_ticked_from_details
import listenup.composeapp.generated.resources.book_edit_ai_ticked_no_names
import listenup.composeapp.generated.resources.book_edit_ai_ticked_takes_names_off
import listenup.composeapp.generated.resources.book_narrated_by_ai
import org.jetbrains.compose.resources.stringResource

/**
 * "Narrated by AI", first under Narrators because it decides whether the names below count, with the one sentence that
 * matters now under it: why it can't be used, who ticked it, or what saving does.
 */
@Composable
internal fun NarratedByAiRow(
    checked: Boolean,
    note: AiNarrationNote?,
    support: FeatureAvailability,
    onCheckedChange: (Boolean) -> Unit,
) {
    ExplainedOption(name = ExplainedName.MarkingAiNarration, availability = support) { explain ->
        CheckboxRow(
            label = stringResource(Res.string.book_narrated_by_ai),
            checked = checked,
            onCheckedChange = onCheckedChange,
            supportingText = support.reason() ?: note?.let { stringResource(it.sentence) },
            onExplain = explain,
        )
    }
}

private val AiNarrationNote.sentence
    get() =
        when (this) {
            AiNarrationNote.TickedFromDetails -> Res.string.book_edit_ai_ticked_from_details
            AiNarrationNote.TakesNarratorsOff -> Res.string.book_edit_ai_ticked_takes_names_off
            AiNarrationNote.UntickToAddNarrators -> Res.string.book_edit_ai_ticked_no_names
        }
