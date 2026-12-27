package com.calypsan.listenup.client.features.bookdetail.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.ContentShapes
import com.calypsan.listenup.client.presentation.bookdetail.ChapterReaders
import com.calypsan.listenup.client.presentation.bookdetail.ChapterUiModel
import com.calypsan.listenup.client.presentation.bookdetail.CurrentChapter
import com.calypsan.listenup.client.presentation.bookdetail.GroupedChapters
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_all_chapters
import listenup.composeapp.generated.resources.book_detail_all_chapters_one
import listenup.composeapp.generated.resources.book_detail_fewer_chapters
import listenup.composeapp.generated.resources.book_detail_play_from_chapter_a11y
import org.jetbrains.compose.resources.stringResource
import com.calypsan.listenup.client.domain.chapter.chapterCount

/** A chapter row's minimum height: the board's 56 dp, above M3's 48 dp touch target. */
private val ChapterRowMinHeight = 56.dp

/** The card's side inset, which a part divider's rule reaches past to run edge to edge. */
internal val ChaptersCardInset = 12.dp

/**
 * Chapters that play from the chapter they name. Collapsed, [preview] (the 5-row window around the current
 * chapter, or the first five); "All N chapters" expands in place to [chapters], "Fewer chapters" collapses it. Every row is a button;
 * rows are disabled with the primary when the book can't play.
 *
 * In a book with parts, [grouped] says which rows and headers there are, and how many chapters are counted.
 *
 * Everyone reading the book sits on their chapter's row as an avatar ([readers]), you included: your face sits first
 * on [currentChapter]'s row, live while this book plays. While the list is collapsed, others past the rows shown ride
 * on "All N chapters". One glow clock runs for the whole list.
 *
 * Not lazy, on purpose: the section is one item of the page, so the social line's scroll target has
 * a fixed index, and a long book composes its rows once, on "All".
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BookChaptersSection(
    chapters: List<ChapterUiModel>,
    preview: List<ChapterUiModel>,
    currentChapter: CurrentChapter?,
    canPlay: Boolean,
    onPlayFromChapter: (startMs: Long) -> Unit,
    modifier: Modifier = Modifier,
    grouped: GroupedChapters? = null,
    readers: ChapterReadersOnPage = ChapterReadersOnPage.None,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val readership = readers.readership.withYou(currentChapter)
    val shown = if (expanded) chapters else preview
    // A chapter's number is its place in the whole book, not in the window: computed once per list.
    val numberById = remember(chapters) { chapters.withIndex().associate { [i, chapter] -> chapter.id to i + 1 } }
    val chapterCount = if (grouped == null) chapters.size else grouped.rows.chapterCount
    // The same card as About and Readers, so the sections read as one family.
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = ContentShapes.card,
        modifier = modifier.fillMaxWidth(),
    ) {
        ProvideLiveGlow(isAnyoneListening = readers.isAnyoneListening || currentChapter?.you?.isLive == true) {
            Column(
                modifier = Modifier.padding(horizontal = ChaptersCardInset).padding(top = 20.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ChaptersHeader(
                    chapterCount = chapterCount,
                    modifier = Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp),
                )
                if (grouped != null) {
                    BookChapterOutline(
                        grouped = grouped,
                        chapters = chapters,
                        expanded = expanded,
                        playback = ChapterPlayback(canPlay, onPlayFromChapter),
                        readership = readership,
                    )
                } else {
                    shown.forEach { chapter ->
                        ChapterRow(
                            chapter = chapter,
                            number = numberById[chapter.id] ?: 0,
                            canPlay = canPlay,
                            onPlayFromChapter = onPlayFromChapter,
                            readers = readership.onChapter(chapter.id),
                        )
                    }
                }
                // Expands in place, and collapses again.
                if (grouped?.hasMore ?: (chapters.size > preview.size)) {
                    AllChaptersButton(
                        expanded = expanded,
                        chapterCount = chapterCount,
                        // Expanded, every reader is on a row of their own.
                        readers =
                            if (expanded) {
                                null
                            } else {
                                readership
                                    .beyond(grouped?.previewChapterIds ?: preview.map { it.id })
                            },
                        onClick = { expanded = !expanded },
                    )
                }
            }
        }
    }
}

/**
 * "All N chapters", carrying the avatars of everyone on a chapter the collapsed list does not show; "Fewer chapters"
 * once it is open.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AllChaptersButton(
    expanded: Boolean,
    chapterCount: Int,
    readers: ChapterReaders?,
    onClick: () -> Unit,
) {
    val label =
        when {
            expanded -> stringResource(Res.string.book_detail_fewer_chapters)
            chapterCount == 1 -> stringResource(Res.string.book_detail_all_chapters_one)
            else -> stringResource(Res.string.book_detail_all_chapters, chapterCount)
        }
    val description = withReaders(label, readers)
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(),
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .heightIn(min = ChapterRowMinHeight)
                .semantics { contentDescription = description },
    ) {
        Text(label)
        readers?.let { beyond ->
            Spacer(Modifier.width(12.dp))
            ChapterReaderStack(beyond, ringColor = ButtonDefaults.filledTonalButtonColors().containerColor)
        }
    }
}

/**
 * One chapter: a button that plays from its start. [readers] are everyone on this chapter, you included, drawn between
 * the title and the length and named after the row's action in its description. Your own chapter is marked by your
 * avatar alone, exactly as anyone else's is.
 */
@Composable
internal fun ChapterRow(
    chapter: ChapterUiModel,
    number: Int,
    canPlay: Boolean,
    onPlayFromChapter: (Long) -> Unit,
    modifier: Modifier = Modifier,
    readers: ChapterReaders? = null,
) {
    val haptics = LocalHaptics.current
    val label = stringResource(Res.string.book_detail_play_from_chapter_a11y, number, chapter.title)
    // Who else is here is what the row says, not what it does: the click keeps the bare label.
    val description = withReaders(label, readers)
    val play = {
        haptics.press()
        onPlayFromChapter(chapter.startMs)
    }
    Surface(
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = MaterialTheme.shapes.medium,
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ChapterRowMinHeight)
                .clickable(enabled = canPlay, role = Role.Button, onClickLabel = label, onClick = play)
                // One button, named by what it does: "Play from chapter 6: Bridge Four".
                .clearAndSetSemantics {
                    contentDescription = description
                    role = Role.Button
                    if (canPlay) {
                        onClick(label) {
                            play()
                            true
                        }
                    } else {
                        disabled()
                    }
                },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = number.toString(),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                modifier = Modifier.widthIn(min = 22.dp),
            )
            Text(
                text = chapter.title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            )
            readers?.let { here ->
                // Cut out of the card they sit on.
                ChapterReaderStack(readers = here, ringColor = MaterialTheme.colorScheme.surfaceContainerLow)
            }
            Text(text = chapter.duration, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"))
            Icon(
                imageVector = ListenUpIcons.PlayArrowFilled,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
