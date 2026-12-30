package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.LoadingState
import com.calypsan.listenup.web.design.ModalDialog
import com.calypsan.listenup.web.design.WebIcon

/**
 * Where the reader says which chapters of a book go in the order as a part of it. Over the editor, and over the whole
 * window on a phone. Closing it, by ✕, Cancel or Escape, forgets the choice.
 */
@Composable
internal fun PartChooserDialog(
    state: PartChooserUiState,
    onEvent: (PartChooserEvent) -> Unit,
) {
    if (state == PartChooserUiState.Closed) return
    val canGoBack = state is PartChooserUiState.Chapters && state.hasStories
    ModalDialog(
        open = true,
        title = state.heading(),
        onDismiss = { onEvent(PartChooserEvent.Close) },
        panelClass = "pc-dlg",
        extraClass = "is-stories".takeIf { state is PartChooserUiState.Stories },
        headerStart =
            if (canGoBack) {
                { HeaderButton("Back", WebIcon.ChevronLeft) { onEvent(PartChooserEvent.ChooseStories) } }
            } else {
                null
            },
        headerAction = { HeaderButton("Close", WebIcon.X) { onEvent(PartChooserEvent.Close) } },
    ) {
        when (state) {
            is PartChooserUiState.Closed -> {}

            is PartChooserUiState.Loading -> {
                LoadingState()
            }

            is PartChooserUiState.Stories -> {
                StoryChoices(state, onEvent)
            }

            is PartChooserUiState.Chapters -> {
                ChapterChoices(state, onEvent)
            }
        }
    }
}

@Composable
private fun HeaderButton(
    label: String,
    icon: WebIcon,
    onClick: () -> Unit,
) {
    Button(kind = ButtonKind.Icon, onClick = onClick, label = label) { Icon(icon, size = HEADER_ICON_SIZE) }
}

private const val HEADER_ICON_SIZE = 20
