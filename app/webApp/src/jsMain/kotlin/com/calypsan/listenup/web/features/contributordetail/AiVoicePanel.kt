package com.calypsan.listenup.web.features.contributordetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.contributordetail.AiVoiceOffer
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.ConfirmDialog
import com.calypsan.listenup.web.design.Panel
import com.calypsan.listenup.web.features.narration.AiNarrationWords
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Text

/**
 * On the page of an AI voice that was stored as a contributor: what it is, and a button that marks all of its books as
 * narrated by AI. It asks first, since there is no way to undo them together.
 */
@Composable
internal fun AiVoicePanel(
    offer: AiVoiceOffer,
    onMark: () -> Unit,
) {
    var isAsking by remember { mutableStateOf(false) }
    Div(attrs = { classes("cd-ai-voice") }) {
        Panel(title = AiNarrationWords.CARD_TITLE) {
            P(attrs = { classes("cd-bio") }) { Text(AiNarrationWords.cardBody(offer.books)) }
            Button(
                kind = ButtonKind.Secondary,
                onClick = { isAsking = true },
                enabled = !offer.isMarking,
            ) { Text(AiNarrationWords.mark(offer.books)) }
        }
    }
    ConfirmDialog(
        open = isAsking,
        title = AiNarrationWords.confirmTitle(offer.books),
        body = AiNarrationWords.confirmBody(offer.books),
        confirmLabel = AiNarrationWords.mark(offer.books),
        onConfirm = {
            isAsking = false
            onMark()
        },
        onDismiss = { isAsking = false },
    )
}
