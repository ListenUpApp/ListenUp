package com.calypsan.listenup.client.features.nowplaying.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.MinTouchTarget
import com.calypsan.listenup.client.design.components.BookCoverImage
import com.calypsan.listenup.client.design.components.fromBook
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.icons.ListenUpIcons
import com.calypsan.listenup.client.design.text.LayoutStart
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.features.contributors.ClickableContributorLine
import com.calypsan.listenup.client.features.nowplaying.LocalPlayerPart
import com.calypsan.listenup.client.features.nowplaying.asBookContributors
import com.calypsan.listenup.client.features.nowplaying.authorLine
import com.calypsan.listenup.client.features.nowplaying.chapterCounter
import com.calypsan.listenup.client.features.nowplaying.chapterTitleLine
import com.calypsan.listenup.client.features.nowplaying.morph.MorphPart
import com.calypsan.listenup.client.features.nowplaying.morph.morphAnchor
import com.calypsan.listenup.client.features.nowplaying.morph.morphReveal
import com.calypsan.listenup.client.features.nowplaying.partState
import com.calypsan.listenup.client.features.nowplaying.shownTitle
import com.calypsan.listenup.client.presentation.player.MorphElement
import com.calypsan.listenup.client.presentation.player.MorphEnd
import com.calypsan.listenup.client.presentation.player.PlayerContributor
import com.calypsan.listenup.client.presentation.player.PlayerSeriesRef
import com.calypsan.listenup.client.presentation.player.PlayerUiState
import com.calypsan.listenup.client.presentation.player.PlayingPartUiState
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_detail_narrated_by
import listenup.composeapp.generated.resources.book_narrated_by_ai
import listenup.composeapp.generated.resources.part_back_to
import listenup.composeapp.generated.resources.player_go_to_series
import listenup.composeapp.generated.resources.player_np_by
import listenup.composeapp.generated.resources.player_np_byline_fold
import listenup.composeapp.generated.resources.player_np_read_by
import listenup.composeapp.generated.resources.player_np_series_book
import org.jetbrains.compose.resources.stringResource

/** The phone cover's side (spec P4), before the available height caps it. */
internal val PlayerCoverSide = 324.dp

/** More names than this fold to the lead and a count (P8, P9). */
private const val BYLINE_FOLD_LIMIT = 3

/** The gap between the phone block's lines. */
private val PhoneLineGap = 6.dp

/** The mic before "Narrated by". */
private val NarratorIconSize = 18.dp

/** Test tag on the phone's cover. */
internal const val PLAYER_COVER_TAG = "player_cover"

/** Test tag on the phone block's narrator line. */
internal const val NARRATOR_LINE_TAG = "player_narrator_line"

/** Test tag on the narrator line's mic, so a test can measure the whole line. */
internal const val NARRATOR_ICON_TAG = "player_narrator_icon"

/**
 * Now Playing's book on a phone: the flat square cover, then the bold title, the chapter's own title, and the mic
 * with "Narrated by …", every name a link, all centred on the cover.
 */
@Composable
fun PlayerBookBlock(
    state: PlayerUiState.Loaded,
    coverSide: Dp,
    onContributor: (String) -> Unit,
    onShowAuthors: () -> Unit,
    onShowNarrators: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        PlayerCover(
            state = state,
            side = coverSide,
            modifier = Modifier.testTag(PLAYER_COVER_TAG).morphAnchor(MorphEnd.NowPlaying, MorphPart.Cover),
        )
        Spacer(Modifier.height(Spacing.xl))
        PlayerTitleBlock(
            state = state,
            onContributor = onContributor,
            onShowAuthors = onShowAuthors,
            onShowNarrators = onShowNarrators,
            alignment = Alignment.CenterHorizontally,
        )
    }
}

/** The cover alone: square, 28dp corners, flat — no shadow, no glow (F4, F6). */
@Composable
internal fun PlayerCover(
    state: PlayerUiState.Loaded,
    side: Dp,
    modifier: Modifier = Modifier,
) {
    BookCoverImage(
        bookId = state.book.id,
        coverPath = state.book.coverPath,
        contentDescription = null,
        title = state.book.title,
        author = state.book.authorLine,
        coverHash = state.book.coverHash,
        modifier =
            modifier
                .size(side)
                .aspectRatio(1f)
                .clip(MaterialTheme.shapes.large)
                // Decorative: the title beside it names the book, so its placeholder never reads it twice.
                .clearAndSetSemantics {},
    )
}

/** The order [PlayerTitleBlock] sets the book in. */
internal enum class TitleArrangement {
    /** The phone's: title · chapter · narrators (centred on the cover). */
    Phone,

    /**
     * The wide player column's (`NP-AndroidTablet`): the series link · the book title · the bylines, then the counter
     * over the chapter title.
     */
    Wide,
}

/** The gap between the wide column's bylines and its chapter (the board's 26dp). */
private val WideChapterGap = 26.dp

/**
 * The phone's three lines (Simon, 2026-10-27, the block before `b051a06a9`): the bold title, the chapter's own title,
 * and the mic with "Narrated by …". [alignment] centres it on the cover (the phone, tabletop and the PDF pane) and
 * starts it in the short wide column; tabletop, the PDF pane and a phone on its side drop the narrator line
 * ([showsBylines]) so the transport still fits. The authors are in More (Go to author), not here.
 *
 * [TitleArrangement.Wide] is the tablet column's order (P10): the first series as a link above a `headlineMedium` title
 * ("The Stormlight Archive · Book 1", which [onSeries] follows), the bylines, then the counter over the chapter title.
 */
@Composable
internal fun PlayerTitleBlock(
    state: PlayerUiState.Loaded,
    onContributor: (String) -> Unit,
    onShowAuthors: () -> Unit,
    onShowNarrators: () -> Unit,
    alignment: Alignment.Horizontal,
    modifier: Modifier = Modifier,
    titleLines: Int = 2,
    showsBylines: Boolean = true,
    arrangement: TitleArrangement = TitleArrangement.Phone,
    onSeries: (String) -> Unit = {},
) {
    if (arrangement == TitleArrangement.Wide) {
        WideTitleBlock(
            state = state,
            onContributor = onContributor,
            onShowAuthors = onShowAuthors,
            onShowNarrators = onShowNarrators,
            onSeries = onSeries,
            titleLines = titleLines,
            modifier = modifier,
        )
        return
    }
    val centred = alignment == Alignment.CenterHorizontally
    val textAlign = if (centred) TextAlign.Center else TextAlign.LayoutStart
    // A centred line spans the block, so TextAlign.Center puts the words themselves on the cover's axis.
    val lineWidth = if (centred) Modifier.fillMaxWidth() else Modifier
    Column(modifier = modifier, horizontalAlignment = alignment) {
        Text(
            text = state.shownTitle(),
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = textAlign,
            maxLines = titleLines,
            overflow = TextOverflow.Ellipsis,
            modifier = lineWidth.morphAnchor(MorphEnd.NowPlaying, MorphPart.Title),
        )
        PartLine(state = state, textAlign = textAlign, modifier = lineWidth.morphReveal(MorphElement.Chapter))
        Spacer(Modifier.height(PhoneLineGap))
        Text(
            text = state.chapterTitleLine(),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = textAlign,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = lineWidth.morphReveal(MorphElement.Chapter),
        )
        val lineArrangement =
            if (centred) Arrangement.spacedBy(0.dp, Alignment.CenterHorizontally) else Arrangement.Start
        if (showsBylines && state.book.narratedByAi) {
            Spacer(Modifier.height(PhoneLineGap))
            NarratedByAi(lineArrangement)
        } else if (showsBylines && state.book.narrators.isNotEmpty()) {
            Spacer(Modifier.height(PhoneLineGap))
            NarratedBy(
                narrators = state.book.narrators,
                onContributor = onContributor,
                onShowNarrators = onShowNarrators,
                arrangement = lineArrangement,
            )
        }
    }
}

/**
 * Under the name of a part, the book it is from. After leaving a part for another chapter of its book, the way back to it
 * instead. Nothing for a book that plays as itself.
 */
@Composable
private fun PartLine(
    state: PlayerUiState.Loaded,
    textAlign: TextAlign,
    modifier: Modifier,
) {
    val playerPart = LocalPlayerPart.current ?: return
    val shown = state.partState()
    val part = shown.part
    val left = shown.left
    if (part != null) {
        Spacer(Modifier.height(PhoneLineGap))
        Text(
            text = fromBook(part = part.name, book = state.book.title),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = textAlign,
            modifier = modifier,
        )
    } else if (left != null) {
        val haptics = LocalHaptics.current
        TextButton(
            onClick = {
                haptics.press()
                playerPart.actions.returnToIt()
            },
            modifier = Modifier.heightIn(min = MinTouchTarget),
        ) { Text(stringResource(Res.string.part_back_to, left.name), textAlign = textAlign) }
    }
}

/** The mic and "Narrated by AI": the narrators' line for a book an AI voice reads, with nothing to tap. */
@Composable
private fun NarratedByAi(arrangement: Arrangement.Horizontal) {
    Row(
        horizontalArrangement = arrangement,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().testTag(NARRATOR_LINE_TAG).morphReveal(MorphElement.Narrator),
    ) {
        NarratorIcon()
        Text(
            text = stringResource(Res.string.book_narrated_by_ai),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NarratorIcon() {
    Icon(
        imageVector = ListenUpIcons.RecordVoiceOverFilled,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(NarratorIconSize).testTag(NARRATOR_ICON_TAG),
    )
}

/** The mic, "Narrated by", and every narrator a link; more than three fold to the narrator picker. */
@Composable
private fun NarratedBy(
    narrators: List<PlayerContributor>,
    onContributor: (String) -> Unit,
    onShowNarrators: () -> Unit,
    arrangement: Arrangement.Horizontal,
) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    ClickableContributorLine(
        contributors = narrators.asBookContributors(),
        onContributorClick = onContributor,
        style = MaterialTheme.typography.bodyMedium,
        nameColor = ink,
        separatorColor = ink,
        modifier = Modifier.fillMaxWidth().testTag(NARRATOR_LINE_TAG).morphReveal(MorphElement.Narrator),
        horizontalArrangement = arrangement,
        leadingIcon = { NarratorIcon() },
        prefix = "${stringResource(Res.string.book_detail_narrated_by)} ",
        foldLimit = BYLINE_FOLD_LIMIT,
        overflowTextRes = Res.string.player_np_byline_fold,
        onOverflowClick = onShowNarrators,
    )
}

/** The wide column's book: series link · title · bylines · counter over the chapter title (`NP-AndroidTablet`). */
@Composable
private fun WideTitleBlock(
    state: PlayerUiState.Loaded,
    onContributor: (String) -> Unit,
    onShowAuthors: () -> Unit,
    onShowNarrators: () -> Unit,
    onSeries: (String) -> Unit,
    titleLines: Int,
    modifier: Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.Start) {
        val series = state.book.series.firstOrNull()
        if (series != null && state.partState() == PlayingPartUiState.WholeBook) {
            SeriesLink(series = series, onSeries = onSeries)
        }
        Text(
            text = state.shownTitle(),
            style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = titleLines,
            overflow = TextOverflow.Ellipsis,
        )
        PartLine(state = state, textAlign = TextAlign.LayoutStart, modifier = Modifier)
        Spacer(Modifier.height(Spacing.xs))
        Bylines(
            state = state,
            onContributor = onContributor,
            onShowAuthors = onShowAuthors,
            onShowNarrators = onShowNarrators,
            arrangement = Arrangement.Start,
        )
        Spacer(Modifier.height(WideChapterGap))
        state.chapterCounter()?.let { counter ->
            Text(
                text = counter,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = state.chapterTitleLine(),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * "The Stormlight Archive · Book 1", or the bare name when the book has no place in the series: a text link to the
 * series page with a 48dp target. TalkBack hears the words, "button", and "double tap to go to series".
 */
@Composable
private fun SeriesLink(
    series: PlayerSeriesRef,
    onSeries: (String) -> Unit,
) {
    val haptics = LocalHaptics.current
    val words =
        series.sequenceLabel?.let { stringResource(Res.string.player_np_series_book, series.name, it) } ?: series.name
    Text(
        text = words,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier
                .minimumInteractiveComponentSize()
                .clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(Res.string.player_go_to_series),
                ) {
                    haptics.press()
                    onSeries(series.id)
                }.wrapContentHeight(Alignment.CenterVertically),
    )
}

/** The author and narrator lines. */
@Composable
private fun Bylines(
    state: PlayerUiState.Loaded,
    onContributor: (String) -> Unit,
    onShowAuthors: () -> Unit,
    onShowNarrators: () -> Unit,
    arrangement: Arrangement.Horizontal,
) {
    Byline(
        people = state.book.authors,
        lead = stringResource(Res.string.player_np_by),
        onContributor = onContributor,
        onShowAll = onShowAuthors,
        arrangement = arrangement,
    )
    if (state.book.narratedByAi) {
        Text(
            text = stringResource(Res.string.book_narrated_by_ai),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Byline(
            people = state.book.narrators,
            lead = stringResource(Res.string.player_np_read_by),
            onContributor = onContributor,
            onShowAll = onShowNarrators,
            arrangement = arrangement,
        )
    }
}

/** "by Brandon Sanderson" / "Read by Michael Kramer & Kate Reading"; more than three fold to the full-cast sheet. */
@Composable
private fun Byline(
    people: List<PlayerContributor>,
    lead: String,
    onContributor: (String) -> Unit,
    onShowAll: () -> Unit,
    arrangement: Arrangement.Horizontal,
) {
    if (people.isEmpty()) return
    ClickableContributorLine(
        contributors = people.asBookContributors(),
        onContributorClick = onContributor,
        style = MaterialTheme.typography.bodyMedium,
        nameColor = MaterialTheme.colorScheme.onSurfaceVariant,
        separatorColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = arrangement,
        prefix = "$lead ",
        foldLimit = BYLINE_FOLD_LIMIT,
        overflowTextRes = Res.string.player_np_byline_fold,
        onOverflowClick = onShowAll,
    )
}
