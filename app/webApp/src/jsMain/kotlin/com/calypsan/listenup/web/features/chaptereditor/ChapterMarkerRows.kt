package com.calypsan.listenup.web.features.chaptereditor

import androidx.compose.runtime.Composable
import com.calypsan.listenup.api.dto.PartOpening
import com.calypsan.listenup.client.domain.model.Chapter
import com.calypsan.listenup.client.presentation.chaptereditor.ChapterMarkerTier
import com.calypsan.listenup.client.presentation.chaptereditor.PartSuggestion
import com.calypsan.listenup.client.presentation.chaptereditor.TrackBelow
import com.calypsan.listenup.client.presentation.chaptereditor.trackBelow
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.ButtonSize
import com.calypsan.listenup.web.design.MenuAction
import com.calypsan.listenup.web.design.PopupMenu
import com.calypsan.listenup.web.design.WebIcon
import com.calypsan.listenup.web.design.buttonClasses
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.P
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text

/**
 * What the editor's marker controls call, named as the ViewModel names them. Grouped so the page and
 * the session each take one more value rather than seven.
 *
 * @property onSave the chapter carrying the marker, its tier, its name, and the chapter it starts at.
 * @property onChooseTrackBelow what is set for the track below the part this chapter opens.
 * @property onTurnTrackBelow merges that track into the part's header, or takes it out again.
 */
class ChapterMarkerCalls(
    val onStart: (String, ChapterMarkerTier, String) -> Unit,
    val onSave: (String, ChapterMarkerTier, String, String) -> Unit,
    val onRemove: (String, ChapterMarkerTier) -> Unit,
    val onAcceptSuggestion: () -> Unit,
    val onDismissSuggestion: () -> Unit,
    val onChooseTrackBelow: (String, PartOpening) -> Unit,
    val onTurnTrackBelow: (String) -> Unit,
)

/** The marker rows [chapter] opens, Book above Part. Most chapters draw nothing here. */
@Composable
internal fun ChapterMarkerRows(
    chapter: Chapter,
    markers: ChapterMarkerCalls,
    onAction: (RowAction) -> Unit,
) {
    ChapterMarkerTier.entries.reversed().forEach { tier ->
        tier.titleOn(chapter)?.let { title ->
            ChapterMarkerRow(
                title = title,
                tier = tier,
                trackBelow = if (tier == ChapterMarkerTier.Part) chapter.trackBelow() else null,
                onChooseTrackBelow = { markers.onChooseTrackBelow(chapter.id, it) },
                onRename = { onAction(RowAction.NamingMarker(chapter.id, tier, isNew = false)) },
                onMove = { onAction(RowAction.MovingMarker(chapter.id, tier)) },
                onRemove = { markers.onRemove(chapter.id, tier) },
            )
        }
    }
}

/** One marker, and its actions in the open: a wide screen has the room to not hide them. */
@Composable
private fun ChapterMarkerRow(
    title: String,
    tier: ChapterMarkerTier,
    trackBelow: TrackBelow?,
    onChooseTrackBelow: (PartOpening) -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onRemove: () -> Unit,
) {
    Div(attrs = {
        classes("chm")
        if (tier == ChapterMarkerTier.Book) classes("is-book")
    }) {
        Div(attrs = { classes("chm-main") }) {
            Span(attrs = { classes("chm-t") }) { Text(title) }
            trackBelow?.outcome()?.let { Span(attrs = { classes("chm-d") }) { Text(it) } }
        }
        Div(attrs = { classes("chm-acts") }) {
            trackBelow?.let { TrackBelowMenu(it.choice, onChooseTrackBelow) }
            Button(kind = ButtonKind.Ghost, size = ButtonSize.Sm, onClick = onRename) { Text("Rename") }
            Button(kind = ButtonKind.Ghost, size = ButtonSize.Sm, onClick = onMove) { Text("Move") }
            Button(
                kind = ButtonKind.Ghost,
                size = ButtonSize.Sm,
                onClick = onRemove,
                attrs = { classes("chm-remove") },
            ) { Text("Remove marker") }
        }
    }
}

/** "Track below: Automatic", and the menu that changes it. A choice applies at once; Undo takes it back. */
@Composable
private fun TrackBelowMenu(
    current: PartOpening,
    onChoose: (PartOpening) -> Unit,
) {
    val label = "Track below: ${current.label()}"
    PopupMenu(
        items =
            PartOpening.entries.map { choice ->
                MenuAction(
                    label = choice.label(),
                    icon = WebIcon.Check.takeIf { choice == current },
                    onSelect = { if (choice != current) onChoose(choice) },
                    checked = choice == current,
                )
            },
        label = label,
        icon = WebIcon.ChevronDown,
        triggerClasses = buttonClasses(ButtonKind.Ghost, ButtonSize.Sm),
        triggerText = label,
        trailingIcon = true,
        note =
            "Automatic merges when the names match. The track keeps its place. " +
                "Skipping and the sleep timer still stop at it.",
    )
}

private fun PartOpening.label(): String =
    when (this) {
        PartOpening.AUTOMATIC -> "Automatic"
        PartOpening.MERGED -> "Merge into header"
        PartOpening.SEPARATE -> "Keep as chapter"
    }

/** What became of the track below and who decided it, or null where nothing did: Automatic found no matching name. */
private fun TrackBelow.outcome(): String? =
    when (choice) {
        PartOpening.AUTOMATIC -> "Merged with track below · Automatic".takeIf { isMerged }
        PartOpening.MERGED -> "Merged with track below · Set by hand"
        PartOpening.SEPARATE -> "Track below kept separate · Set by hand"
    }

/** The offer to mark chapters that look like parts. It stays an offer until one of its buttons. */
@Composable
internal fun PartSuggestionStrip(
    suggestion: PartSuggestion,
    markers: ChapterMarkerCalls,
) {
    Div(attrs = {
        classes("ched-suggest")
        attr("role", "status")
    }) {
        Div(attrs = { classes("ched-suggest-tx") }) {
            P(attrs = { classes("ched-suggest-t") }) { Text("${suggestion.titles.size} chapters look like parts") }
            P(attrs = { classes("ched-suggest-b") }) {
                Text("${spokenList(suggestion.titles)}. Each becomes its part’s header and plays from there.")
            }
        }
        Button(kind = ButtonKind.Ghost, onClick = markers.onDismissSuggestion) { Text("Not now") }
        Button(kind = ButtonKind.Primary, onClick = markers.onAcceptSuggestion) { Text("Use as parts") }
    }
}

/** "Part I, Part II and Part III". There are always at least two, or there is no offer. */
private fun spokenList(titles: List<String>): String = "${titles.dropLast(1).joinToString(", ")} and ${titles.last()}"
