package com.calypsan.listenup.client.features.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.MarkdownText
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.domain.chapter.ChapterOutlineRow
import com.calypsan.listenup.client.features.bookdetail.components.spoken
import com.calypsan.listenup.client.features.bookdetail.components.summary
import com.calypsan.listenup.client.features.nowplaying.components.currentChapterLabel
import com.calypsan.listenup.client.features.nowplaying.shortDuration
import com.calypsan.listenup.client.features.nowplaying.spokenDuration
import kotlin.time.Duration
import kotlinx.coroutines.launch
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_add_to_shelf
import listenup.composeapp.generated.resources.book_detail_chapters
import listenup.composeapp.generated.resources.book_role_author
import listenup.composeapp.generated.resources.book_role_narrator
import listenup.composeapp.generated.resources.book_time_left
import listenup.composeapp.generated.resources.library_you_dont_have_any_shelves
import listenup.composeapp.generated.resources.part_leaves_a11y
import listenup.composeapp.generated.resources.tv_published
import listenup.composeapp.generated.resources.tv_shelf_not_saved
import listenup.composeapp.generated.resources.tv_shelves_empty
import listenup.composeapp.generated.resources.tv_shelves_note
import org.jetbrains.compose.resources.stringResource

/** The book's chapters, open on the one they are in. Choosing one plays from it. */
@Composable
internal fun BookChaptersPanel(
    isOpen: Boolean,
    chapters: List<TvBookChapter>,
    onPlay: (startMs: Long) -> Unit,
    onClose: () -> Unit,
) {
    TvPanel(isOpen = isOpen, title = stringResource(Res.string.book_detail_chapters), onClose = onClose) {
        val start = remember { chapters.indexOfFirst { it.chapter.isCurrent }.coerceAtLeast(0) }
        val isOmnibus = remember(chapters) { chapters.any { stop -> stop.headings.hasBook() } }
        LongList(count = chapters.size, start = start) { index, modifier ->
            val stop = chapters[index]
            val chapter = stop.chapter
            val play = {
                onClose()
                onPlay(chapter.startMs)
            }
            ChapterHeadings(stop.headings, isOmnibus = isOmnibus, isFirst = index == 0)
            if (stop.part == null) {
                ChapterRow(
                    number = stop.number,
                    title = chapter.title,
                    durationMs = chapter.durationMs,
                    left = null,
                    isPlaying = false,
                    onClick = play,
                    modifier = modifier,
                )
            } else {
                PartRow(
                    part = stop.part,
                    isOmnibus = isOmnibus,
                    onClick = play,
                    modifier = modifier,
                    isFirst = index == 0,
                )
            }
        }
    }
}

internal fun List<ChapterOutlineRow>.hasBook(): Boolean = any { it is ChapterOutlineRow.BookHeader }

/** The books and parts that begin here, over their first chapter. The focus passes over them. */
@Composable
internal fun ChapterHeadings(
    headings: List<ChapterOutlineRow>,
    isOmnibus: Boolean,
    isFirst: Boolean,
) {
    headings.forEachIndexed { index, row ->
        when (row) {
            is ChapterOutlineRow.BookHeader -> {
                Text(
                    text = row.title,
                    style = TvText.section,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier
                            .semantics { heading() }
                            .padding(start = 10.dp, end = 10.dp, top = if (isFirst) 0.dp else 18.dp, bottom = 7.dp),
                )
            }

            is ChapterOutlineRow.PartHeader -> {
                val spoken = row.spoken()
                PartRule(isFirst = isFirst && index == 0, isOmnibus = isOmnibus)
                PartWords(
                    part = row,
                    isOmnibus = isOmnibus,
                    color = MaterialTheme.colorScheme.onSurface,
                    under = quietColor(),
                    modifier =
                        Modifier
                            .clearAndSetSemantics {
                                heading()
                                contentDescription = spoken
                            }.padding(start = 10.dp, end = 10.dp, top = 9.dp, bottom = 4.dp),
                )
            }

            is ChapterOutlineRow.ChapterRow -> {}
        }
    }
}

/** The line a part begins with, as on the phone's book page. */
@Composable
private fun PartRule(
    isFirst: Boolean,
    isOmnibus: Boolean,
) {
    val above =
        when {
            isFirst -> 0.dp
            isOmnibus -> 5.dp
            else -> 10.dp
        }
    HorizontalDivider(
        thickness = 2.dp,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(top = above),
    )
}

/**
 * A part whose own track plays from its heading.
 *
 * @param left What is left of that track while it is the one they are in, or null.
 * @param leaves The part of a reading order that playing it leaves, for a screen reader to say.
 */
@Composable
internal fun PartRow(
    part: ChapterOutlineRow.PartHeader,
    isOmnibus: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    isFirst: Boolean = false,
    left: Duration? = null,
    leaves: String? = null,
) {
    PartRule(isFirst = isFirst, isOmnibus = isOmnibus)
    val plays = if (left == null) part.spoken() else currentChapterLabel(null, part.title, spokenDuration(left))
    ListStop(
        spoken = if (leaves == null) plays else stringResource(Res.string.part_leaves_a11y, plays, leaves),
        onClick = onClick,
        modifier = modifier.padding(top = 5.dp).semantics { heading() },
    ) { isFocused ->
        val content = focusedContent(isFocused)
        PartWords(
            part = part,
            isOmnibus = isOmnibus,
            color = content,
            under = if (isFocused) content else quietColor(),
            plays = left == null,
            modifier = Modifier.weight(1f),
        )
        if (left != null) {
            PlayingBars(color = if (isFocused) content else MaterialTheme.colorScheme.primary)
            Text(
                text = stringResource(Res.string.book_time_left, shortDuration(left.inWholeMilliseconds)),
                style = TvText.label,
                color = content,
            )
        }
    }
}

/** A part's name, with a mark when choosing it [plays], and how much is in it. */
@Composable
private fun PartWords(
    part: ChapterOutlineRow.PartHeader,
    isOmnibus: Boolean,
    color: Color,
    under: Color,
    modifier: Modifier = Modifier,
    plays: Boolean = false,
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = part.title,
                style = (if (isOmnibus) TvText.body else TvText.head).copy(fontWeight = FontWeight.Bold),
                color = color,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (plays) {
                Icon(
                    imageVector = ListenUpIcons.PlayArrowFilled,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Text(text = part.summary(), style = TvText.small, color = under)
    }
}

/** One of their shelves, and whether the book is on it. */
internal data class TvShelfChoice(
    val id: String,
    val name: String,
    val bookCount: Int,
    val hasBook: Boolean,
)

/** What can be done about shelves from a book. */
internal data class TvShelfActions(
    val put: (shelfId: String) -> Unit,
    val takeOff: (shelfId: String) -> Unit,
    /** Whether the last change couldn't be saved. */
    val hasFailed: Boolean,
    /** Forgets that. */
    val seen: () -> Unit,
)

/** Puts the book on shelves and takes it off. OK does it at once, and the panel stays for the next. */
@Composable
internal fun ShelvesPanel(
    isOpen: Boolean,
    shelves: List<TvShelfChoice>,
    actions: TvShelfActions,
    onClose: () -> Unit,
) {
    val close = {
        actions.seen()
        onClose()
    }
    TvPanel(
        isOpen = isOpen,
        title = stringResource(Res.string.book_detail_add_to_shelf),
        onClose = close,
        note = if (shelves.isEmpty()) null else stringResource(Res.string.tv_shelves_note),
    ) {
        if (actions.hasFailed) {
            Text(
                text = stringResource(Res.string.tv_shelf_not_saved),
                style = TvText.body,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        val first = remember { FocusRequester() }
        LaunchedEffect(shelves.isEmpty()) { first.requestFocus() }
        if (shelves.isEmpty()) {
            NoShelves(onClose = close, modifier = Modifier.focusRequester(first))
        } else {
            ShelfRows(shelves = shelves, actions = actions, first = first)
        }
    }
}

@Composable
private fun ShelfRows(
    shelves: List<TvShelfChoice>,
    actions: TvShelfActions,
    first: FocusRequester,
) {
    // They stay where they were when the panel opened: a tick must not move its own row.
    val order = remember { shelves.map { it.id } }
    val sorted = shelves.sortedBy { shelf -> order.indexOf(shelf.id).takeIf { it >= 0 } ?: order.size }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        sorted.forEachIndexed { index, shelf ->
            ShelfRow(
                shelf = shelf,
                onChange = { isOn -> if (isOn) actions.put(shelf.id) else actions.takeOff(shelf.id) },
                modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
            )
        }
    }
}

/** What a shelf is and where to make one. OK closes it, as Back does. */
@Composable
private fun NoShelves(
    onClose: () -> Unit,
    modifier: Modifier,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(PadGap),
        modifier =
            modifier
                .onKeyEvent { event ->
                    val isOk = event.key == Key.DirectionCenter || event.key == Key.Enter
                    if (isOk && event.type == KeyEventType.KeyUp) onClose()
                    isOk
                }.focusable()
                .semantics(mergeDescendants = true) {}
                .padding(horizontal = 10.dp),
    ) {
        Text(stringResource(Res.string.library_you_dont_have_any_shelves), style = TvText.head)
        Text(stringResource(Res.string.tv_shelves_empty), style = TvText.body, color = quietColor())
    }
}

@Composable
private fun ShelfRow(
    shelf: TvShelfChoice,
    onChange: (isOn: Boolean) -> Unit,
    modifier: Modifier,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val content = focusedContent(isFocused)
    val count = bookCount(shelf.bookCount)
    val spoken = "${shelf.name}, $count"
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .fillMaxWidth()
                .background(
                    focusContainer(isFocused, resting = MaterialTheme.colorScheme.surfaceContainer),
                    RoundedCornerShape(16.dp),
                ).toggleable(
                    value = shelf.hasBook,
                    interactionSource = interactions,
                    indication = null,
                    role = Role.Checkbox,
                    onValueChange = onChange,
                ).semantics { contentDescription = spoken }
                .heightIn(min = 48.dp)
                .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Tick(isOn = shelf.hasBook, content = content, behind = focusedContent(!isFocused))
        Text(
            text = shelf.name,
            style = TvText.body,
            color = content,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(count, style = TvText.small, color = if (isFocused) content else quietColor())
    }
}

@Composable
private fun Tick(
    isOn: Boolean,
    content: Color,
    behind: Color,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .size(26.dp)
                .background(if (isOn) content else Color.Transparent, CircleShape)
                .border(2.dp, content, CircleShape),
    ) {
        if (isOn) {
            Icon(
                imageVector = ListenUpIcons.Check,
                contentDescription = null,
                tint = behind,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * The whole description, and who wrote and read it. A text longer than the screen goes by half a page for each Down,
 * until the names under it are reached.
 */
@Composable
internal fun MorePanel(
    isOpen: Boolean,
    content: TvBookContent,
    onPerson: (TvCredit) -> Unit,
    onClose: () -> Unit,
) {
    TvPanel(isOpen = isOpen, title = content.book.title, onClose = onClose, isForReading = true) {
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        val text = remember { FocusRequester() }
        val firstPerson = remember { FocusRequester() }
        var pageHeight by remember { mutableIntStateOf(0) }
        var textHeight by remember { mutableIntStateOf(0) }
        // The text is laid out a moment after the panel opens, and only then is it known to be long.
        val isTextFirst = textHeight > pageHeight || content.people.isEmpty()
        LaunchedEffect(isTextFirst) { if (isTextFirst) text.requestFocus() else firstPerson.requestFocus() }
        Column(Modifier.weight(1f).onSizeChanged { pageHeight = it.height }.verticalScroll(scroll)) {
            Column(
                verticalArrangement = Arrangement.spacedBy(PadGap),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .onSizeChanged { textHeight = it.height }
                        .focusRequester(text)
                        .onPreviewKeyEvent { event ->
                            val by =
                                when (event.key) {
                                    Key.DirectionDown -> pageHeight / 2
                                    Key.DirectionUp -> -pageHeight / 2
                                    else -> 0
                                }
                            val hasMore = by > 0 && scroll.value + pageHeight < textHeight
                            val hasLess = by < 0 && scroll.value > 0
                            if ((hasMore || hasLess) && event.type == KeyEventType.KeyDown) {
                                scope.launch { scroll.animateScrollTo(scroll.value + by) }
                            }
                            hasMore || hasLess || by < 0
                        }.focusable()
                        .semantics(mergeDescendants = true) {}
                        .padding(horizontal = 10.dp),
            ) {
                MarkdownText(
                    markdown = content.description.orEmpty(),
                    style = TvText.body,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                content.year?.let {
                    Text(stringResource(Res.string.tv_published, it), style = TvText.body, color = quietColor())
                }
            }
            People(
                people = content.people,
                first = firstPerson,
                onPerson = { credit ->
                    onClose()
                    onPerson(credit)
                },
            )
        }
    }
}

@Composable
private fun People(
    people: List<TvCredit>,
    first: FocusRequester,
    onPerson: (TvCredit) -> Unit,
) {
    people.forEachIndexed { index, credit ->
        val role = if (credit.isNarrator) Res.string.book_role_narrator else Res.string.book_role_author
        TvListRow(
            text = credit.name,
            end = stringResource(role),
            onClick = { onPerson(credit) },
            modifier = if (index == 0) Modifier.padding(top = 16.dp).focusRequester(first) else Modifier,
        )
    }
}
