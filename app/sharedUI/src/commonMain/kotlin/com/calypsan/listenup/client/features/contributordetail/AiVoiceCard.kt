package com.calypsan.listenup.client.features.contributordetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.ListenUpAlertDialog
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.presentation.contributordetail.AiVoiceOffer
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_cancel
import listenup.composeapp.generated.resources.contributor_ai_voice_body
import listenup.composeapp.generated.resources.contributor_ai_voice_body_one
import listenup.composeapp.generated.resources.contributor_ai_voice_confirm_body
import listenup.composeapp.generated.resources.contributor_ai_voice_confirm_body_one
import listenup.composeapp.generated.resources.contributor_ai_voice_confirm_title
import listenup.composeapp.generated.resources.contributor_ai_voice_confirm_title_one
import listenup.composeapp.generated.resources.contributor_ai_voice_mark
import listenup.composeapp.generated.resources.contributor_ai_voice_mark_one
import listenup.composeapp.generated.resources.contributor_ai_voice_title
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * On the page of an AI voice that was stored as a contributor: what it is, and a button that marks all of its books as
 * narrated by AI. It asks first, since there is no way to undo them together.
 */
@Composable
internal fun AiVoiceCard(
    offer: AiVoiceOffer,
    onMark: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    val haptics = LocalHaptics.current
    val mark = countText(offer.books, Res.string.contributor_ai_voice_mark_one, Res.string.contributor_ai_voice_mark)
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            modifier = Modifier.padding(Spacing.lg),
        ) {
            Text(
                text = stringResource(Res.string.contributor_ai_voice_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text =
                    countText(
                        offer.books,
                        Res.string.contributor_ai_voice_body_one,
                        Res.string.contributor_ai_voice_body,
                    ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(
                onClick = {
                    haptics.press()
                    isAsking = true
                },
                enabled = !offer.isMarking,
                colors =
                    ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(mark) }
        }
    }
    if (isAsking) {
        ListenUpAlertDialog(
            onDismissRequest = { isAsking = false },
            title =
                countText(
                    offer.books,
                    Res.string.contributor_ai_voice_confirm_title_one,
                    Res.string.contributor_ai_voice_confirm_title,
                ),
            text =
                countText(
                    offer.books,
                    Res.string.contributor_ai_voice_confirm_body_one,
                    Res.string.contributor_ai_voice_confirm_body,
                ),
            confirmText = mark,
            onConfirm = {
                isAsking = false
                onMark()
            },
            dismissText = stringResource(Res.string.common_cancel),
            onDismiss = { isAsking = false },
        )
    }
}

@Composable
private fun countText(
    count: Int,
    one: StringResource,
    many: StringResource,
): String = if (count == 1) stringResource(one) else stringResource(many, count)
