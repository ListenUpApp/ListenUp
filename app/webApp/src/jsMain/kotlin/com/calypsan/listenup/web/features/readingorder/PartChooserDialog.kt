package com.calypsan.listenup.web.features.readingorder

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.LoadingState
import com.calypsan.listenup.web.design.ModalDialog
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.nav.rememberUnsavedWorkGuard

/**
 * Where the reader says which chapters of a book go in the order as a part of it. Over the editor, and over the whole
 * window on a phone. Closing it, by ✕, Cancel, Escape or a click outside, forgets the choice, and asks first when that
 * loses something. Back goes from the chapters to the stories, which loses nothing: both keep what was chosen.
 */
@Composable
internal fun PartChooserDialog(
    state: PartChooserUiState,
    onEvent: (PartChooserEvent) -> Unit,
) {
    if (state == PartChooserUiState.Closed) return
    val opened = remember { OpenedChoice() }
    val guard = rememberUnsavedWorkGuard(dirty = opened.isLostBy(state))
    val send: (PartChooserEvent) -> Unit = { event ->
        if (event == PartChooserEvent.Close) guard.leave { onEvent(event) } else onEvent(event)
    }
    // One Escape may close the question and this dialog under it together. It answers the question, and asks no other.
    val isAsked = guard.isAsking
    val canGoBack = state is PartChooserUiState.Chapters && state.hasStories
    ModalDialog(
        open = true,
        title = state.heading(),
        onDismiss = { if (!isAsked) send(PartChooserEvent.Close) },
        panelClass = "pc-dlg",
        extraClass = "is-stories".takeIf { state is PartChooserUiState.Stories },
        headerStart =
            if (canGoBack) {
                { HeaderButton("Back", WebIcon.ChevronLeft) { send(PartChooserEvent.ChooseStories) } }
            } else {
                null
            },
        headerAction = { HeaderButton("Close", WebIcon.X) { send(PartChooserEvent.Close) } },
        dismissOnOutsidePress = true,
    ) {
        when (state) {
            is PartChooserUiState.Closed -> {}

            is PartChooserUiState.Loading -> {
                LoadingState()
            }

            is PartChooserUiState.Stories -> {
                StoryChoices(state, send)
            }

            is PartChooserUiState.Chapters -> {
                ChapterChoices(state, send)
            }
        }
    }
    // After the chooser, so that it opens over it, also when the browser closed the chooser and it is shown again.
    guard.Dialog()
}

/**
 * What the chooser held when it opened, to tell whether closing it loses anything. It has two pages, and each keeps its
 * choice while the other one shows.
 */
private class OpenedChoice {
    private val stories = Kept<Set<Int>>()
    private val chapters = Kept<ChosenChapters>()

    /** Whether closing the chooser at [state] loses a choice. One that is being saved isn't lost. */
    fun isLostBy(state: PartChooserUiState): Boolean {
        val isSaving =
            when (state) {
                is PartChooserUiState.Closed, is PartChooserUiState.Loading -> {
                    false
                }

                is PartChooserUiState.Stories -> {
                    stories.show(state.stories.filter { it.isChosen }.mapTo(mutableSetOf()) { it.index })
                    state.isSaving
                }

                is PartChooserUiState.Chapters -> {
                    chapters.show(ChosenChapters(state))
                    state.isSaving
                }
            }
        return !isSaving && (stories.isChanged || chapters.isChanged)
    }

    private class Kept<T : Any> {
        private var first: T? = null
        var isChanged = false
            private set

        fun show(choice: T) {
            val opened = first ?: choice.also { first = it }
            isChanged = choice != opened
        }
    }
}

/** A part's two ends, and its name once one was typed: the name it gets by itself changes with them. */
private data class ChosenChapters(
    val first: Int?,
    val last: Int?,
    val typedName: String?,
) {
    constructor(state: PartChooserUiState.Chapters) :
        this(state.first?.index, state.last?.index, state.name.takeIf { it != state.suggestedName })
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
