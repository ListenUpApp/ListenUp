package com.calypsan.listenup.client.features.nowplaying.components

import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.features.nowplaying.PartInList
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
 * @property playing the part that plays among all of the book's chapters, which choosing one outside it would leave.
 * @property canComeBack whether the player keeps a way back to it then.
 * @property onToggle shows the rest of the book, or the part alone again. Null where the two are the same.
 */
@Immutable
internal data class ListedChapters(
    val rows: List<ChapterRowState>,
    val holdsPartAlone: Boolean,
    val playing: PartInList?,
    val canComeBack: Boolean,
    val onToggle: (() -> Unit)?,
) {
    /** The place in the list of the book's chapter [index], or null when it isn't listed. */
    fun placeOf(index: Int): Int? = rows.indexOfFirst { it.index == index }.takeIf { it >= 0 }

    /** The name of the part that choosing the chapter at [place] leaves, or null where it leaves none. */
    fun leavesFrom(place: Int): String? = playing?.takeIf { place !in it.first..it.last }?.run { part.name }
}

@Composable
internal fun rememberListedChapters(
    chapters: List<ChapterRowState>,
    state: PlayingPartUiState,
): ListedChapters {
    val part = state.part
    var showsAll by rememberSaveable(part?.run { entryId.value }) { mutableStateOf(false) }
    return remember(chapters, state, showsAll) {
        val place = chapters.placeOf(part)
        val ofPart = place?.run { chapters.subList(first, last + 1) }.orEmpty()
        val canToggle = ofPart.isNotEmpty() && ofPart.size < chapters.size
        val holdsPartAlone = canToggle && !showsAll
        ListedChapters(
            rows = if (holdsPartAlone) ofPart else chapters,
            holdsPartAlone = holdsPartAlone,
            playing = place.takeIf { canToggle && showsAll && state is PlayingPartUiState.Playing },
            canComeBack = state.canComeBack,
            onToggle =
                if (canToggle) {
                    { showsAll = !showsAll }
                } else {
                    null
                },
        )
    }
}

/**
 * What stands over the chapter at [place] of a book's whole list while a part of the book plays. Over those before the
 * part and those after it: that choosing one leaves the part. Over the part's own: its name, unless the book's own
 * heading there says it.
 */
@Composable
internal fun PartNote(
    listed: ListedChapters,
    place: Int,
) {
    val playing = listed.playing ?: return
    val name = playing.part.name
    when (place) {
        playing.first -> {
            val opens = listed.rows[place].run { listOfNotNull(book?.title, part?.title) }
            if (name !in opens) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() }.padding(NotePadding),
                )
            }
        }

        0, playing.last + 1 -> {
            Text(
                text =
                    stringResource(
                        if (listed.canComeBack) Res.string.part_leaves else Res.string.part_leaves_for_good,
                        name,
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(NotePadding),
            )
        }
    }
}

/** Level with the rows' words, and nearer to the chapters it stands over than to those before them. */
private val NotePadding = PaddingValues(start = Spacing.md, top = Spacing.lg, end = Spacing.md, bottom = Spacing.xs)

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
