package com.calypsan.listenup.client.features.readingorder.partchooser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.ListenUpLoadingIndicator
import com.calypsan.listenup.client.design.components.ListenUpScaffold
import com.calypsan.listenup.client.design.components.ListenUpTopAppBar
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.design.util.PlatformBackHandler
import com.calypsan.listenup.client.presentation.readingorder.PartChooserEvent
import com.calypsan.listenup.client.presentation.readingorder.PartChooserPurpose
import com.calypsan.listenup.client.presentation.readingorder.PartChooserUiState
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.common_close
import listenup.composeapp.generated.resources.part_chooser_chapters_title
import org.jetbrains.compose.resources.stringResource

/**
 * The page that chooses what part of a book goes in the order: whole stories of a collection, or any run of chapters.
 * Leaving it, with its own button or the system's, forgets the choice.
 */
@Composable
internal fun PartChooserPage(
    state: PartChooserUiState,
    onEvent: (PartChooserEvent) -> Unit,
) {
    PlatformBackHandler(enabled = state !is PartChooserUiState.Closed) { onEvent(state.backEvent) }
    when (state) {
        is PartChooserUiState.Closed -> {}

        is PartChooserUiState.Loading -> {
            LoadingChooser(onClose = { onEvent(PartChooserEvent.Close) })
        }

        is PartChooserUiState.Stories -> {
            StoriesPage(state, onEvent)
        }

        is PartChooserUiState.Chapters -> {
            ChaptersPage(state, onEvent)
        }
    }
}

/** Whether leaving the page goes back to one that is still there, rather than closing the chooser on the editor. */
internal val PartChooserUiState.stepsBack: Boolean
    get() =
        when (this) {
            is PartChooserUiState.Closed, is PartChooserUiState.Loading -> false
            is PartChooserUiState.Stories -> purpose == PartChooserPurpose.Use
            is PartChooserUiState.Chapters -> hasStories || purpose == PartChooserPurpose.Use
        }

/** From the chapters back to the book's stories, when it has any; else out. */
internal val PartChooserUiState.backEvent: PartChooserEvent
    get() =
        if (this is PartChooserUiState.Chapters &&
            hasStories
        ) {
            PartChooserEvent.ChooseStories
        } else {
            PartChooserEvent.Close
        }

/** The chooser's bar: an arrow back to the page before, or a cross. */
@Composable
internal fun ChooserBar(
    title: String,
    stepsBack: Boolean,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) {
    ListenUpTopAppBar(
        title = title,
        onBack = onBack,
        navigationIcon = if (stepsBack) ListenUpIcons.ArrowBack else ListenUpIcons.Close,
        navigationContentDescription = if (stepsBack) null else stringResource(Res.string.common_close),
        actions = actions,
    )
}

/** One quiet line about the choice. */
@Composable
internal fun ChooserNote(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = ListenUpIcons.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(NOTE_ICON),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LoadingChooser(onClose: () -> Unit) {
    ListenUpScaffold(
        topBar = {
            ChooserBar(
                title = stringResource(Res.string.part_chooser_chapters_title),
                stepsBack = false,
                onBack = onClose,
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { ListenUpLoadingIndicator() }
    }
}

private val NOTE_ICON = 18.dp
