package com.calypsan.listenup.web.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.dom.Label
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.attributes.disabled

/**
 * One attached relation, reduced to what a chip needs.
 *
 * A book's contributors, series, genres, tags, moods and collections are six different types in
 * the ViewModel and one thing on screen: a labelled chip you can remove, over a search box that
 * offers more. Projecting them all to `{ id, label }` is what lets [RelationField] serve all six
 * instead of the form growing six near-identical editors — the same reduction iOS makes with its
 * `EditableRelation`.
 */
data class RelationChip(
    /** The key the caller uses to look the real object back up when this chip is removed. */
    val id: String,
    /** What the reader sees. Precomputed by the caller, so this component formats nothing. */
    val label: String,
    /**
     * The second line on a search result — what tells two identically-named records apart.
     *
     * ⛔ Load-bearing, not ornament. Without it a library with two contributors called "John Smith"
     * offers the editor two identical rows and no way to know which is which; the same is true of
     * two series with the same name, and of a genre that appears under more than one parent. Both
     * native clients show it ("N books", the parent path), and web shipped without it.
     *
     * Null where there is genuinely nothing to add — a record with no books yet, or a top-level
     * genre. Rendered only on search results, never on an attached chip, which has no room and is
     * already disambiguated by having been chosen.
     */
    val subtitle: String? = null,
)

/**
 * Search-and-attach for one relation: the chips already on the book, plus a box to find more.
 *
 * [onCreate] is what separates a relation you may invent from one you may only choose. Genres are
 * system-controlled and collections are curated, so both pass null and the field will only ever
 * offer what already exists. Tags and moods pass a handler, and typing a name that matches nothing
 * offers to create it.
 *
 * [trailing] renders inside each chip, before its remove button — the seam series uses for its
 * sequence number.
 *
 * [options] stands between the label and the chips, for a choice that decides whether they count. While the field is
 * not [enabled], the chips are gray and can't be removed, and nothing can be searched for.
 *
 * ⛔ **Creating is a deliberate, separate affordance — never a side effect of pressing Enter.**
 * These records are global: a mistyped tag invented here shows up in everybody's library, not just
 * on this book. Making it a distinct "Create" button costs one click and makes accidental
 * vocabulary pollution something a reader has to actually choose.
 */
@Composable
fun RelationField(
    label: String,
    attached: List<RelationChip>,
    query: String,
    results: List<RelationChip>,
    onQueryChange: (String) -> Unit,
    onSelect: (RelationChip) -> Unit,
    onRemove: (RelationChip) -> Unit,
    loading: Boolean = false,
    onCreate: ((String) -> Unit)? = null,
    offline: Boolean = false,
    placeholder: String = "Search…",
    id: String? = null,
    enabled: Boolean = true,
    options: (@Composable () -> Unit)? = null,
    trailing: (@Composable (RelationChip) -> Unit)? = null,
) {
    val fieldId = rememberFieldId(id)
    Div(attrs = { classes("f-wrap") }) {
        Label(attrs = {
            classes("f-label")
            attr("for", fieldId)
        }) { Text(label) }

        options?.invoke()

        if (attached.isNotEmpty()) {
            Div(attrs = { classes("rel-chips") }) {
                attached.forEach { chip ->
                    key(chip.id) {
                        Chip(chip = chip, enabled = enabled, onRemove = onRemove, trailing = trailing)
                    }
                }
            }
        }

        Div(attrs = {
            classes("f-box")
            if (!enabled) classes("off")
        }) {
            Input(type = InputType.Text) {
                classes("f-input")
                if (!enabled) disabled()
                value(query)
                attr("placeholder", placeholder)
                attr("id", fieldId)
                // ⛔ This box lives inside a real <form> (Book Edit). Without swallowing Enter,
                // the browser's implicit submission would SAVE THE BOOK when someone hits Enter
                // while searching for a contributor — turning a search box into a save button,
                // and contradicting this field's own rule that nothing happens on Enter.
                onKeyDown { event -> if (event.key == "Enter") event.preventDefault() }
                onInput { event -> onQueryChange(event.value) }
            }
        }

        if (enabled && query.isNotBlank()) {
            Results(
                query = query,
                results = results,
                onSelect = onSelect,
                onCreate = onCreate,
                loading = loading,
                offline = offline,
            )
        }
    }
}

/** One attached relation. While the field is not [enabled] it is gray and has no remove button. */
@Composable
private fun Chip(
    chip: RelationChip,
    enabled: Boolean,
    onRemove: (RelationChip) -> Unit,
    trailing: (@Composable (RelationChip) -> Unit)?,
) {
    Div(attrs = {
        classes("rel-chip")
        if (!enabled) classes("gone")
    }) {
        Text(chip.label)
        // A slot rather than a second component: series is this same chip plus a
        // sequence box, and forking the control over one input would leave two
        // search fields to keep in step.
        trailing?.invoke(chip)
        if (enabled) {
            Button(attrs = {
                classes("rel-x")
                attr("type", "button")
                // Named for the thing it removes: a row of identical "Remove" buttons
                // is unusable by anyone who cannot see which chip they sit on.
                attr("aria-label", "Remove ${chip.label}")
                onClick { onRemove(chip) }
            }) { Icon(WebIcon.X, size = CHIP_REMOVE_ICON_SIZE) }
        }
    }
}

/** What the search found, or what else can be done with [query]. */
@Composable
private fun Results(
    query: String,
    results: List<RelationChip>,
    onSelect: (RelationChip) -> Unit,
    onCreate: ((String) -> Unit)?,
    loading: Boolean,
    offline: Boolean,
) {
    Div(attrs = { classes("rel-results") }) {
        when {
            loading -> {
                Div(attrs = { classes("rel-hint") }) { Text("Searching…") }
            }

            results.isNotEmpty() -> {
                results.forEach { result ->
                    key(result.id) {
                        Button(attrs = {
                            classes("rel-result")
                            attr("type", "button")
                            onClick { onSelect(result) }
                        }) {
                            Span(attrs = { classes("rel-result-n") }) { Text(result.label) }
                            // ⛔ Inside the same control, not beside it: the whole row is one
                            // choice, and a subtitle that were its own element would be a second
                            // tab stop offering nothing.
                            result.subtitle?.let { detail ->
                                Span(attrs = { classes("rel-result-s") }) { Text(detail) }
                            }
                        }
                    }
                }
            }

            onCreate != null -> {
                Button(attrs = {
                    classes("rel-result", "rel-create")
                    attr("type", "button")
                    onClick { onCreate(query) }
                }) { Text("Create \"$query\"") }
            }

            // Nothing found and nothing may be invented — say so, rather than showing an
            // empty box that looks like it is still loading.
            else -> {
                Div(attrs = { classes("rel-hint") }) { Text("No matches.") }
            }
        }
        if (offline) {
            // Never stranded: the search fell back to what this device already holds, and
            // saying so is the difference between "no such series" and "could not ask".
            Div(attrs = { classes("rel-hint") }) { Text("Offline — showing matches held on this device.") }
        }
    }
}

/** The remove glyph inside a 20px chip button. */
private const val CHIP_REMOVE_ICON_SIZE = 12
