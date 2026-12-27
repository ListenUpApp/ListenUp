package com.calypsan.listenup.client.features.chaptereditor

import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.client.presentation.chaptereditor.TrackBelow
import com.calypsan.listenup.client.presentation.chaptereditor.trackBelow
import listenup.composeapp.generated.resources.chapter_editor_part_merged_automatic
import listenup.composeapp.generated.resources.chapter_editor_part_merged_by_hand
import listenup.composeapp.generated.resources.chapter_editor_part_separate_by_hand
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.calypsan.listenup.client.design.components.DISABLED_CONTENT_ALPHA
import com.calypsan.listenup.client.design.components.ExplainedName
import com.calypsan.listenup.client.design.components.ExplainedOption
import com.calypsan.listenup.client.design.components.ListenUpButton
import com.calypsan.listenup.client.design.components.reason
import com.calypsan.listenup.client.design.haptics.LocalHaptics
import com.calypsan.listenup.client.design.theme.ContentShapes
import com.calypsan.listenup.client.design.theme.Spacing
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.domain.model.FeatureAvailability
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterMarkerTier
import com.calypsan.listenup.client.presentation.chaptereditor.PartSuggestion
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.chapter_editor_marker_edit
import listenup.composeapp.generated.resources.chapter_editor_marker_edit_named
import listenup.composeapp.generated.resources.chapter_editor_suggestion_accept
import listenup.composeapp.generated.resources.chapter_editor_suggestion_body
import listenup.composeapp.generated.resources.chapter_editor_suggestion_dismiss
import listenup.composeapp.generated.resources.chapter_editor_suggestion_list_end
import listenup.composeapp.generated.resources.chapter_editor_suggestion_title
import listenup.composeapp.generated.resources.server_support_learn_more
import org.jetbrains.compose.resources.stringResource

private val HEADER_MIN_HEIGHT = 48.dp

/**
 * What a marker header and the part offer do.
 *
 * @property onEdit open the sheet for the marker this chapter carries at this tier.
 * @property onAcceptSuggestion "Use as parts".
 * @property onDismissSuggestion "Not now".
 * @property headings whether the server can keep markers; while it can't, a header explains instead of opening its sheet.
 */
@Immutable
data class ChapterMarkerActions(
    val onEdit: (String, ChapterMarkerTier) -> Unit = { _, _ -> },
    val onAcceptSuggestion: () -> Unit = {},
    val onDismissSuggestion: () -> Unit = {},
    val headings: FeatureAvailability = FeatureAvailability.Available,
)

/** The header rows [chapter] opens, Book above Part. Most chapters add nothing here. */
internal fun LazyListScope.chapterMarkerHeaders(
    chapter: Chapter,
    actions: ChapterMarkerActions,
) {
    ChapterMarkerTier.entries.reversed().forEach { tier ->
        tier.titleOn(chapter)?.let { title ->
            item(key = "marker-$tier-${chapter.id}", contentType = "marker-header") {
                ChapterMarkerHeader(
                    title = title,
                    tier = tier,
                    trackBelow = if (tier == ChapterMarkerTier.Part) chapter.trackBelow() else null,
                    headings = actions.headings,
                    onEdit = { actions.onEdit(chapter.id, tier) },
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/**
 * A marker in the list: the whole row is the way into its sheet, so there is one large target
 * rather than a small button beside a label that looks tappable and is not.
 */
@Composable
private fun ChapterMarkerHeader(
    title: String,
    tier: ChapterMarkerTier,
    trackBelow: TrackBelow?,
    headings: FeatureAvailability,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHaptics.current
    val [container, content] = tier.headerColors()
    val editLabel = stringResource(Res.string.chapter_editor_marker_edit_named, title)

    val learnMore = stringResource(Res.string.server_support_learn_more)

    ExplainedOption(name = ExplainedName.PartAndBookTitles, availability = headings) { explain ->
        Row(
            modifier
                .fillMaxWidth()
                .heightIn(min = HEADER_MIN_HEIGHT)
                .clip(MaterialTheme.shapes.medium)
                .background(container)
                .clickable(onClickLabel = if (explain == null) editLabel else learnMore) {
                    haptics.press()
                    (explain ?: onEdit)()
                }.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = content,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                trackBelow?.outcome()?.let { outcome ->
                    Text(text = outcome, style = MaterialTheme.typography.bodySmall, color = content)
                }
                headings.reason()?.let { reason ->
                    Text(text = reason, style = MaterialTheme.typography.bodySmall, color = content)
                }
            }
            Text(
                text = stringResource(Res.string.chapter_editor_marker_edit),
                modifier = Modifier.alpha(if (explain == null) 1f else DISABLED_CONTENT_ALPHA),
                style = MaterialTheme.typography.labelLarge,
                color = content,
            )
        }
    }
}

/** What became of the track below and who decided it, or null where nothing did: Automatic found no matching name. */
@Composable
private fun TrackBelow.outcome(): String? =
    when (choice) {
        PartOpening.AUTOMATIC if !isMerged -> null
        PartOpening.AUTOMATIC -> stringResource(Res.string.chapter_editor_part_merged_automatic)
        PartOpening.MERGED -> stringResource(Res.string.chapter_editor_part_merged_by_hand)
        PartOpening.SEPARATE -> stringResource(Res.string.chapter_editor_part_separate_by_hand)
    }

/** Container and content colours: a Book sits a step above the Parts inside it. */
@Composable
private fun ChapterMarkerTier.headerColors(): Pair<Color, Color> {
    val colors = MaterialTheme.colorScheme
    return when (this) {
        ChapterMarkerTier.Part -> colors.secondaryContainer to colors.onSecondaryContainer
        ChapterMarkerTier.Book -> colors.tertiaryContainer to colors.onTertiaryContainer
    }
}

/** The offer to mark chapters that look like parts. It stays an offer until one of its buttons. */
@Composable
internal fun PartSuggestionCard(
    suggestion: PartSuggestion,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxWidth()
            .clip(ContentShapes.card)
            .background(colors.surfaceContainerHigh)
            .padding(Spacing.lg),
    ) {
        Text(
            text = stringResource(Res.string.chapter_editor_suggestion_title, suggestion.titles.size),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(Res.string.chapter_editor_suggestion_body, spokenList(suggestion.titles)),
            modifier = Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.chapter_editor_suggestion_dismiss))
            }
            ListenUpButton(
                text = stringResource(Res.string.chapter_editor_suggestion_accept),
                onClick = onAccept,
                fillMaxWidth = false,
            )
        }
    }
}

/** "Part I, Part II and Part III". There are always at least two, or there is no offer. */
@Composable
private fun spokenList(titles: List<String>): String =
    stringResource(
        Res.string.chapter_editor_suggestion_list_end,
        titles.dropLast(1).joinToString(", "),
        titles.last(),
    )
