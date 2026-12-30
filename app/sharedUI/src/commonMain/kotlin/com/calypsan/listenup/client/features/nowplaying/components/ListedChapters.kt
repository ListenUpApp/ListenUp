package com.calypsan.listenup.client.features.nowplaying.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.features.nowplaying.placeOf
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow as ChapterRowState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.part_leaves
import listenup.composeapp.generated.resources.part_leaves_for_good
import listenup.composeapp.generated.resources.part_show_all_chapters
import listenup.composeapp.generated.resources.part_show_its_chapters
import org.jetbrains.compose.resources.stringResource

/**
 * The chapters that a list shows: those of the part that plays, until the listener asks for the rest of the book.
 *
 * @property holdsPartAlone whether the rest of the book is left out.
 * @property leaves the part that a chapter chosen outside it would leave, while all of the book's are listed.
 * @property onToggle shows the rest of the book, or the part alone again. Null where the two are the same.
 */
@Immutable
internal data class ListedChapters(
    val rows: List<ChapterRowState>,
    val holdsPartAlone: Boolean,
    val leaves: PlayingPartUiState.Playing?,
    val onToggle: (() -> Unit)?,
) {
    /** The place in the list of the book's chapter [index], or null when it isn't listed. */
    fun placeOf(index: Int): Int? = rows.indexOfFirst { it.index == index }.takeIf { it >= 0 }
}

@Composable
internal fun rememberListedChapters(
    chapters: List<ChapterRowState>,
    state: PlayingPartUiState,
): ListedChapters {
    val part = state.part
    var showsAll by rememberSaveable(part?.run { entryId.value }) { mutableStateOf(false) }
    return remember(chapters, state, showsAll) {
        val ofPart = chapters.placeOf(part)?.run { chapters.subList(first, last + 1) }.orEmpty()
        val canToggle = ofPart.isNotEmpty() && ofPart.size < chapters.size
        val holdsPartAlone = canToggle && !showsAll
        ListedChapters(
            rows = if (holdsPartAlone) ofPart else chapters,
            holdsPartAlone = holdsPartAlone,
            leaves = (state as? PlayingPartUiState.Playing)?.takeIf { canToggle && showsAll },
            onToggle =
                if (canToggle) {
                    { showsAll = !showsAll }
                } else {
                    null
                },
        )
    }
}

/** Said over all of a book's chapters while a part of it plays: choosing one outside the part leaves it. */
@Composable
internal fun LeavingNote(listed: ListedChapters) {
    val leaves = listed.leaves ?: return
    Text(
        text =
            stringResource(
                if (leaves.canComeBack) Res.string.part_leaves else Res.string.part_leaves_for_good,
                leaves.part.name,
            ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = Spacing.xs),
    )
}

/** "Show all chapters" under those of the part, and "Show only this part" under them all. */
internal fun LazyListScope.toggleOf(listed: ListedChapters) {
    val onToggle = listed.onToggle ?: return
    item(key = "toggle", contentType = "toggle") {
        val haptics = LocalHaptics.current
        TextButton(
            onClick = {
                haptics.press()
                onToggle()
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = MinTouchTarget),
        ) {
            Text(
                stringResource(
                    if (listed.holdsPartAlone) Res.string.part_show_all_chapters else Res.string.part_show_its_chapters,
                ),
            )
        }
    }
}
