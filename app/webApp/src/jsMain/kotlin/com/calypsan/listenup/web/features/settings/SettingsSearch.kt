package com.calypsan.listenup.web.features.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.calypsan.listenup.client.presentation.settings.search.EmphasisRange
import com.calypsan.listenup.client.presentation.settings.search.SettingId
import com.calypsan.listenup.client.presentation.settings.search.SettingMatch
import com.calypsan.listenup.client.presentation.settings.search.SettingsSearchUiState
import com.calypsan.listenup.web.design.EmptyState
import com.calypsan.listenup.web.design.Icon
import com.calypsan.listenup.web.design.WebIcon
import org.jetbrains.compose.web.attributes.InputType
import org.jetbrains.compose.web.attributes.placeholder
import org.jetbrains.compose.web.dom.B
import org.jetbrains.compose.web.dom.Button
import org.jetbrains.compose.web.dom.Div
import org.jetbrains.compose.web.dom.H2
import org.jetbrains.compose.web.dom.Input
import org.jetbrains.compose.web.dom.Section
import org.jetbrains.compose.web.dom.Span
import org.jetbrains.compose.web.dom.Text
import org.w3c.dom.HTMLInputElement

/**
 * What Settings needs to be searched: the words typed, what they find, and what the reader does about it. [onChoose]
 * only ever leads to a setting; it changes none.
 */
class SettingsSearch(
    val query: String,
    val results: SettingsSearchUiState,
    val onQuery: (String) -> Unit,
    val onChoose: (SettingId) -> Unit,
) {
    /** Whether results stand in for the sections. Words that hold nothing to look for, such as "!", do not. */
    val isSearching: Boolean get() = query.isNotBlank() && results !is SettingsSearchUiState.Idle
}

/**
 * The search field, and the results under it while there are any. The words are en.json's `settings_search.*`.
 *
 * Escape clears the query from the field and from any result, and leaves the reader in the field. An Escape with
 * nothing to clear is somebody else's.
 */
@Composable
internal fun SettingsSearchArea(search: SettingsSearch) {
    var field by remember { mutableStateOf<HTMLInputElement?>(null) }
    val clear: () -> Unit = {
        search.onQuery("")
        field?.focus()
    }
    Div(attrs = {
        classes("set-search")
        onKeyDown { event ->
            if (event.key == "Escape" && search.query.isNotEmpty() && !event.isComposing) {
                event.preventDefault()
                event.stopPropagation()
                clear()
            }
        }
    }) {
        Div(attrs = { classes("f-wrap") }) {
            Div(attrs = { classes("f-box") }) {
                Icon(WebIcon.Search, size = FIELD_ICON_SIZE, attrs = { classes("f-ico") })
                Input(type = InputType.Text) {
                    classes("f-input")
                    value(search.query)
                    placeholder(FIELD_LABEL)
                    attr("aria-label", FIELD_LABEL)
                    attr("autocomplete", "off")
                    attr("spellcheck", "false")
                    attr("enterkeyhint", "search")
                    onInput { event -> search.onQuery(event.value) }
                    ref { element ->
                        field = element
                        onDispose { field = null }
                    }
                }
                if (search.query.isNotEmpty()) {
                    Button(attrs = {
                        classes("f-eye")
                        attr("type", "button")
                        attr("aria-label", "Clear")
                        onClick { clear() }
                    }) { Icon(WebIcon.X, size = FIELD_ICON_SIZE) }
                }
            }
        }
        // On the page before it has anything to say: a region that arrives with its words is not read out.
        Span(attrs = {
            classes("sr-only")
            attr("role", "status")
        }) { if (search.isSearching) Text(spokenResult(search.results)) }

        if (search.isSearching) Results(search.results, search.onChoose)
    }
}

@Composable
private fun Results(
    results: SettingsSearchUiState,
    onChoose: (SettingId) -> Unit,
) {
    when (results) {
        SettingsSearchUiState.Idle -> {}

        SettingsSearchUiState.Waiting -> {
            EmptyState(title = WAITING, body = "Some settings only show up once it answers.")
        }

        is SettingsSearchUiState.NoMatches -> {
            EmptyState(title = noMatches(results), body = "Check the spelling, or try a shorter word.")
        }

        is SettingsSearchUiState.Results -> {
            results.groups.forEach { group ->
                Section(attrs = { classes("set-section") }) {
                    H2(attrs = { classes("set-section-h") }) { Text(group.section) }
                    Div(attrs = { classes("set-hits") }) {
                        group.matches.forEach { match -> Result(match, onChoose) }
                    }
                }
            }
        }
    }
}

/** One setting found: its name, then its description, the page it is on, and the keyword that found it, where it has them. */
@Composable
private fun Result(
    match: SettingMatch,
    onChoose: (SettingId) -> Unit,
) {
    Button(attrs = {
        classes("set-link")
        attr("type", "button")
        onClick { onChoose(match.id) }
    }) {
        Span(attrs = { classes("set-link-t") }) { Emphasised(match.title, match.titleEmphasis) }
        match.description?.let { line ->
            Span(attrs = { classes("set-link-sub") }) { Emphasised(line, match.descriptionEmphasis) }
        }
        if (match.path.isNotEmpty()) {
            Span(attrs = { classes("set-hit-path") }) {
                match.path.forEachIndexed { i, part ->
                    if (i > 0) Span(attrs = { classes("set-hit-sep") }) { Text("/") }
                    Text(part)
                }
            }
        }
        match.matchedKeyword?.let { keyword ->
            Span(attrs = { classes("set-hit-why") }) { Text("Matches “$keyword”") }
        }
    }
}

/** [text] with the parts that matched in heavier type. */
@Composable
private fun Emphasised(
    text: String,
    ranges: List<EmphasisRange>,
) {
    var at = 0
    ranges.forEach { range ->
        if (range.start > at) Text(text.substring(at, range.start))
        B(attrs = { classes("set-hit-m") }) { Text(text.substring(range.start, range.end)) }
        at = range.end
    }
    if (at < text.length) Text(text.substring(at))
}

private fun spokenResult(results: SettingsSearchUiState): String =
    when (results) {
        SettingsSearchUiState.Idle -> ""
        SettingsSearchUiState.Waiting -> WAITING
        is SettingsSearchUiState.NoMatches -> noMatches(results)
        is SettingsSearchUiState.Results -> if (results.count == 1) "1 result" else "${results.count} results"
    }

private fun noMatches(results: SettingsSearchUiState.NoMatches): String = "No settings match “${results.query}”"

private const val WAITING = "Waiting for your server"

private const val FIELD_LABEL = "Search settings"

private const val FIELD_ICON_SIZE = 18
