package com.calypsan.listenup.client.features.nowplaying

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.AdaptiveSheet
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.features.nowplaying.components.PartNote
import com.calypsan.listenup.client.features.nowplaying.components.PlayerChapterItem
import com.calypsan.listenup.client.features.nowplaying.components.centreOn
import com.calypsan.listenup.client.features.nowplaying.components.rememberListedChapters
import com.calypsan.listenup.client.features.nowplaying.components.toggleOf
import com.calypsan.listenup.client.presentation.player.PlayerChapterRow as ChapterRowState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.first
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.player_chapters
import org.jetbrains.compose.resources.stringResource

/** The chapter list's test tag. */
internal const val CHAPTER_LIST_TAG = "player-chapter-list"

/** A chapter row's test tag, by its zero-based index. */
internal fun chapterRowTag(index: Int): String = "player-chapter-$index"

/**
 * The Chapters sheet: "Chapters" over "75 chapters · 45h 30m", then every
 * chapter as a [PlayerChapterItem], opening centred on the one playing once the sheet has laid
 * out. A tap plays from that chapter and closes the sheet (the view model closes it). Adaptive sheet/dialog
 * via [AdaptiveSheet]; the list scrolls itself, so the scaffold does not.
 *
 * @param chapters Every chapter of the loaded book; the current one carries [ChapterRowState.isCurrent].
 * @param playingLeft The current chapter's remainder, floored to the minute, read by the current row alone.
 * @param onChapterSelected The tapped chapter's zero-based index.
 * @param onDismiss The sheet was dismissed.
 * @param isOver Whether what plays has come to its end: the current chapter is then where it stopped, and doesn't play.
 * @param part What plays of the book. The list holds a part's own chapters, and offers the rest of the book.
 */
@Composable
fun ChapterPickerSheet(
    chapters: List<ChapterRowState>,
    playingLeft: () -> Duration,
    onChapterSelected: (Int) -> Unit,
    onDismiss: () -> Unit,
    part: PlayingPartUiState = PlayingPartUiState.WholeBook,
    isOver: Boolean = false,
) {
    val listState = rememberLazyListState()
    val listed = rememberListedChapters(chapters, part)
    val isOmnibus = remember(chapters) { chapters.any { it.book != null } }
    val currentPosition = listed.rows.indexOfFirst { it.isCurrent }
    LaunchedEffect(Unit) {
        if (currentPosition < 0) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
        listState.centreOn(currentPosition)
    }

    AdaptiveSheet(
        title = stringResource(Res.string.player_chapters),
        onDismiss = onDismiss,
        dialogWidth = 560.dp,
        scrollable = false,
    ) { _ ->
        Text(
            text = chaptersSummary(listed.rows, listed.rows.sumOf { it.durationMs }.milliseconds),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Spacing.sm))
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().heightIn(max = LIST_MAX_HEIGHT).testTag(CHAPTER_LIST_TAG),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            itemsIndexed(listed.rows, key = {
                _,
                chapter,
                ->
                chapter.index
            }, contentType = { _, _ -> "chapter" }) { place, chapter ->
                val isPlaying = chapter.isCurrent && !isOver
                Column {
                    PartNote(listed, place)
                    PlayerChapterItem(
                        chapter = chapter,
                        isOmnibus = isOmnibus,
                        isCurrent = isPlaying,
                        playingLeft = playingLeft.takeIf { isPlaying },
                        onClick = { onChapterSelected(chapter.index) },
                        modifier = Modifier.testTag(chapterRowTag(chapter.index)),
                        leaves = listed.leavesFrom(place),
                    )
                }
            }
            toggleOf(listed)
        }
    }
}

/** The tallest the list grows in the sheet before it scrolls. */
private val LIST_MAX_HEIGHT = 560.dp
