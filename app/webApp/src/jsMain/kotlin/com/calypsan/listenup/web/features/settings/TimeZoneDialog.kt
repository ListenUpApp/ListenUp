package com.calypsan.listenup.web.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.domain.stats.TimeZoneCatalog
import com.calypsan.listenup.client.domain.stats.TimeZoneEntry
import com.calypsan.listenup.web.design.Button
import com.calypsan.listenup.web.design.ButtonKind
import com.calypsan.listenup.web.design.EmptyLook
import com.calypsan.listenup.web.design.EmptyState
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.ModalDialog
import com.calypsan.listenup.web.design.WebIcon
import kotlinx.browser.document
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.ScrollIntoViewOptions
import org.w3c.dom.NEAREST
import org.w3c.dom.ScrollLogicalPosition

/**
 * The zone list behind Settings → Listening stats → Time zone: every zone, searchable by city, region or GMT offset,
 * worded as en.json's `settings.time_zone_*`.
 *
 * Before a search, this browser's zone leads under Current location, then every zone; a search shows only the
 * matches, counted. The chosen zone is tinted and checked wherever it appears.
 *
 * The field keeps focus the whole time and drives the list as a combobox, as the command palette's does
 * (`features/search/CommandPalette.kt`): ↑ and ↓ move the highlight, which the field names through
 * `aria-activedescendant`, Enter picks it, and Escape is the dialog's own cancel. A search highlights its first match,
 * so typing a city and pressing Enter is the whole job. A click on a row picks it too.
 *
 * @param entries Every zone, in the order to list them.
 * @param currentId The chosen zone's id, or null when none is known.
 * @param deviceZone This browser's zone, or null when the tz database doesn't know it.
 * @param onPick Invoked with the id of the zone picked; the caller closes the dialog.
 * @param onDismiss Invoked for Cancel and Escape.
 */
@Composable
internal fun TimeZoneDialog(
    entries: List<TimeZoneEntry>,
    currentId: String?,
    deviceZone: TimeZoneEntry?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var highlighted by remember { mutableStateOf<Int?>(null) }
    val searching = query.isNotBlank()
    val matches = remember(entries, query) { TimeZoneCatalog.search(entries, query) }
    val leading = if (!searching) deviceZone else null
    // Every option in the order it reads, so the arrows move down the list a reader sees.
    val options = listOfNotNull(leading) + matches

    ModalDialog(open = true, title = "Time zone", onDismiss = onDismiss, panelClass = "tz-panel") {
        ZoneSearchField(
            query = query,
            activeOptionId = highlighted?.let(::zoneOptionId),
            hasOptions = options.isNotEmpty(),
            onQuery = { typed ->
                query = typed
                highlighted = if (typed.isBlank()) null else 0
            },
            onKey = { key ->
                when (key) {
                    ZoneKey.Down -> {
                        highlighted = highlighted?.let { (it + 1).coerceAtMost(options.lastIndex) } ?: 0
                    }

                    ZoneKey.Up -> {
                        highlighted = highlighted?.let { (it - 1).coerceAtLeast(0) } ?: 0
                    }

                    ZoneKey.Enter -> {
                        highlighted?.let(options::getOrNull)?.let { onPick(it.id) }
                    }
                }
            },
        )
        LaunchedEffect(highlighted) {
            highlighted?.let { document.getElementById(zoneOptionId(it)) }?.scrollIntoView(
                ScrollIntoViewOptions(block = ScrollLogicalPosition.NEAREST),
            )
        }

        if (options.isEmpty()) {
            // A search that found nothing is news a screen reader should hear without hunting for it.
            Div(attrs = { attr("role", "status") }) {
                EmptyState(title = "No time zones match “${query.trim()}”", look = EmptyLook.Inline)
            }
        } else {
            Div(attrs = {
                classes("tz-list")
                attr("id", ZONE_LISTBOX_ID)
                attr("role", "listbox")
                attr("aria-label", "Time zones")
            }) {
                leading?.let { zone ->
                    ZoneGroup(heading = "Current location", headingId = "tz-h-current") {
                        ZoneOption(
                            zone,
                            index = 0,
                            current = zone.id == currentId,
                            highlighted = highlighted == 0,
                            onPick,
                        )
                    }
                }
                val offset = if (leading != null) 1 else 0
                ZoneGroup(heading = listHeading(searching, matches.size), headingId = "tz-h-all") {
                    matches.forEachIndexed { i, zone ->
                        val index = i + offset
                        ZoneOption(
                            zone,
                            index,
                            current = zone.id == currentId,
                            highlighted = highlighted == index,
                            onPick,
                        )
                    }
                }
            }
        }

        Div(attrs = { classes("dlg-actions") }) {
            Button(kind = ButtonKind.Ghost, onClick = onDismiss) { Text("Cancel") }
        }
    }
}

/** The keys the field answers to. */
private enum class ZoneKey { Down, Up, Enter }

/** The search field: the combobox that owns the list, with a magnifier as Search's own field has. */
@Composable
private fun ZoneSearchField(
    query: String,
    activeOptionId: String?,
    hasOptions: Boolean,
    onQuery: (String) -> Unit,
    onKey: (ZoneKey) -> Unit,
) {
    Div(attrs = { classes("f-wrap") }) {
        Div(attrs = { classes("f-box") }) {
            Icon(WebIcon.Search, size = SEARCH_ICON_SIZE, attrs = { classes("f-ico") })
            Input(type = InputType.Text) {
                classes("f-input")
                value(query)
                attr("placeholder", "Search city, region or GMT offset")
                attr("aria-label", "Search time zones")
                // Not a value worth remembering between visits, nor a word to spell-check.
                attr("autocomplete", "off")
                attr("spellcheck", "false")
                attr("role", "combobox")
                attr("aria-autocomplete", "list")
                attr("aria-controls", ZONE_LISTBOX_ID)
                attr("aria-expanded", hasOptions.toString())
                activeOptionId?.let { attr("aria-activedescendant", it) }
                onInput { event -> onQuery(event.value) }
                onKeyDown { event ->
                    val key =
                        when (event.key) {
                            "ArrowDown" -> ZoneKey.Down
                            "ArrowUp" -> ZoneKey.Up
                            "Enter" -> ZoneKey.Enter
                            else -> null
                        } ?: return@onKeyDown
                    event.preventDefault()
                    onKey(key)
                }
                // Opening the dialog is asking to search: the field takes focus as it mounts.
                ref { element ->
                    element.focus()
                    onDispose { }
                }
            }
        }
    }
}

/** A labelled run of options: Current location, or the full list (or the matches) under its own heading. */
@Composable
private fun ZoneGroup(
    heading: String,
    headingId: String,
    content: @Composable () -> Unit,
) {
    Div(attrs = {
        attr("role", "group")
        attr("aria-labelledby", headingId)
    }) {
        Div(attrs = {
            classes("tz-h")
            attr("id", headingId)
        }) { Text(heading) }
        content()
    }
}

/**
 * One zone: its city, its region, and its offset. The highlight is where Enter lands (`aria-selected`, as the
 * palette's rows); the chosen zone is tinted and checked, and named as current.
 */
@Composable
private fun ZoneOption(
    zone: TimeZoneEntry,
    index: Int,
    current: Boolean,
    highlighted: Boolean,
    onPick: (String) -> Unit,
) {
    Div(attrs = {
        classes("tz-opt")
        if (current) classes("is-current")
        if (highlighted) classes("is-highlighted")
        attr("id", zoneOptionId(index))
        attr("role", "option")
        attr("aria-selected", highlighted.toString())
        if (current) attr("aria-current", "true")
        onClick { onPick(zone.id) }
    }) {
        Span(attrs = { classes("tz-name") }) {
            Span(attrs = { classes("tz-city") }) { Text(zone.city) }
            Span(attrs = { classes("tz-region") }) { Text("· ${zone.region}") }
        }
        Span(attrs = { classes("tz-offset") }) { Text(zone.offsetLabel) }
        if (current) Icon(WebIcon.Check, size = CHECK_ICON_SIZE, attrs = { classes("tz-check") })
    }
}

/** The full list's heading: every zone before a search, the count of matches during one. */
private fun listHeading(
    searching: Boolean,
    count: Int,
): String =
    when {
        !searching -> "All time zones"
        count == 1 -> "1 match"
        else -> "$count matches"
    }

private fun zoneOptionId(index: Int): String = "tz-opt-$index"

private const val ZONE_LISTBOX_ID = "tz-list"

private const val SEARCH_ICON_SIZE = 18

private const val CHECK_ICON_SIZE = 18
