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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.core.DurationFormatter
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.theme.ContentShapes
import com.calypsan.listenup.client.presentation.bookdetail.ChapterReaders
import com.calypsan.listenup.client.presentation.bookdetail.ChapterUiModel
import com.calypsan.listenup.client.presentation.bookdetail.CurrentChapter
import com.calypsan.listenup.client.presentation.bookdetail.GroupedChapters
import com.calypsan.listenup.client.presentation.bookdetail.WhereYouAreKind
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_all_chapters
import listenup.composeapp.generated.resources.book_detail_fewer_chapters
import listenup.composeapp.generated.resources.book_detail_now_playing
import listenup.composeapp.generated.resources.book_detail_now_playing_in
import listenup.composeapp.generated.resources.book_detail_play_from_chapter_a11y
import listenup.composeapp.generated.resources.book_detail_youre_here
import listenup.composeapp.generated.resources.book_detail_youre_here_in
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds

/** A chapter row's minimum height: the board's 56 dp, above M3's 48 dp touch target. */
private val ChapterRowMinHeight = 56.dp

/** The card's side inset, which a part divider's rule reaches past to run edge to edge. */
internal val ChaptersCardInset = 12.dp

/**
 * Chapters that play from the chapter they name. Collapsed, [preview] (the 5-row window around the current
 * chapter, or the first five); "All N chapters" expands in place to [chapters], "Fewer chapters" collapses it. Every row is a button; the current row
 * sits on the primary container and says how far in it is. Rows are disabled with the primary when the book can't play.
 *
 * Everyone else reading the book sits on their chapter's row as an avatar ([readers]); while the list is collapsed,
 * those past the rows shown ride on "All N chapters". One glow clock runs for the whole list.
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
    val readership = readers.readership
    val shown = if (expanded) chapters else preview
    // A chapter's number is its place in the whole book, not in the window: computed once per list.
    val numberById = remember(chapters) { chapters.withIndex().associate { (i, chapter) -> chapter.id to i + 1 } }
    // The same card as About and Readers, so the sections read as one family.
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = ContentShapes.card,
        modifier = modifier.fillMaxWidth(),
    ) {
        ProvideLiveGlow(isAnyoneListening = readers.isAnyoneListening) {
            Column(
                modifier = Modifier.padding(horizontal = ChaptersCardInset).padding(top = 20.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ChaptersHeader(
                    chapterCount = chapters.size,
                    modifier = Modifier.padding(horizontal = 8.dp).padding(bottom = 8.dp),
                )
                if (grouped != null) {
                    BookChapterOutline(
                        grouped = grouped,
                        chapters = chapters,
                        expanded = expanded,
                        playback = ChapterPlayback(currentChapter, canPlay, onPlayFromChapter),
                        readership = readership,
                    )
                } else {
                    shown.forEach { chapter ->
                        ChapterRow(
                            chapter = chapter,
                            number = numberById[chapter.id] ?: 0,
                            current = currentChapter.takeIf { chapter.isCurrent },
                            canPlay = canPlay,
                            onPlayFromChapter = onPlayFromChapter,
                            readers = readership.onChapter(chapter.id),
                        )
                    }
                }
                // Expands in place, and collapses again.
                if (chapters.size > preview.size) {
                    AllChaptersButton(
                        expanded = expanded,
                        chapterCount = chapters.size,
                        // Expanded, every reader is on a row of their own.
                        readers = if (expanded) null else readership.beyond(preview.map { it.id }),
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
        if (expanded) {
            stringResource(Res.string.book_detail_fewer_chapters)
        } else {
            stringResource(Res.string.book_detail_all_chapters, chapterCount)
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
 * One chapter: a button that plays from its start. [readers] are everyone else on this chapter, drawn between the title
 * and the length and named after the row's action in its description.
 */
@Composable
internal fun ChapterRow(
    chapter: ChapterUiModel,
    number: Int,
    current: CurrentChapter?,
    canPlay: Boolean,
    onPlayFromChapter: (Long) -> Unit,
    modifier: Modifier = Modifier,
    readers: ChapterReaders? = null,
) {
    val haptics = LocalHaptics.current
    val label = stringResource(Res.string.book_detail_play_from_chapter_a11y, number, chapter.title)
    // Who else is here is what the row says, not what it does: the click keeps the bare label.
    val description = withReaders(label, readers)
    val isCurrent = chapter.isCurrent
    val containerColor = if (isCurrent) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val contentColor =
        if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    val play = {
        haptics.press()
        onPlayFromChapter(chapter.startMs)
    }
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = if (isCurrent) RoundedCornerShape(26.dp) else MaterialTheme.shapes.medium,
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = ChapterRowMinHeight)
                .clickable(enabled = canPlay, role = Role.Button, onClickLabel = label, onClick = play)
                // One button, named by what it does: "Play from chapter 6: Bridge Four".
                .clearAndSetSemantics {
                    contentDescription = description
                    role = Role.Button
                    selected = isCurrent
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
            Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(
                    text = chapter.title,
                    style =
                        MaterialTheme.typography.bodyLarge.copy(
                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                        ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                current?.let { here ->
                    Text(text = currentChapterLabel(here), style = MaterialTheme.typography.labelMedium)
                }
            }
            readers?.let { here ->
                // Cut out of the row they sit on: the card, or the current row's container.
                ChapterReaderStack(
                    readers = here,
                    ringColor = if (isCurrent) containerColor else MaterialTheme.colorScheme.surfaceContainerLow,
                )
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

/**
 * "Now playing · 12m in" for the player's book; "You're here · 12m in" while another book is in the player, so the
 * row never claims a book is playing that isn't. Under a minute in there is nothing to count yet: just the words.
 * The shared [CurrentChapter.whereYouAre] decides which; this only words it.
 */
@Composable
internal fun currentChapterLabel(current: CurrentChapter): String {
    val here = current.whereYouAre
    val elapsed = here.elapsedMs?.let { DurationFormatter.hoursMinutes(it.milliseconds) }
    return when (here.kind) {
        WhereYouAreKind.NowPlaying -> {
            elapsed?.let { stringResource(Res.string.book_detail_now_playing_in, it) }
                ?: stringResource(Res.string.book_detail_now_playing)
        }

        WhereYouAreKind.YoureHere -> {
            elapsed?.let { stringResource(Res.string.book_detail_youre_here_in, it) }
                ?: stringResource(Res.string.book_detail_youre_here)
        }
    }
}
