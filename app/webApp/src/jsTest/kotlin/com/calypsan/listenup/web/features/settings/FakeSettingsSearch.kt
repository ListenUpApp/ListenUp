package com.calypsan.listenup.web.features.settings

import com.calypsan.listenup.client.presentation.settings.search.EmphasisRange
import com.calypsan.listenup.client.presentation.settings.search.SettingEntry
import com.calypsan.listenup.client.presentation.settings.search.SettingGroup
import com.calypsan.listenup.client.presentation.settings.search.SettingMatch
import com.calypsan.listenup.client.presentation.settings.search.SettingsSearchUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A settings search over whatever entries the page hands it: a setting matches when its title, description or one of
 * its keywords contains the words typed. Plainer than the shared matcher, which has its own specs, but it answers as
 * the page types. What the page told it is there to look at.
 */
internal class FakeSettingsSearch {
    var entries: List<SettingEntry> = []
        private set
    var query: String = ""
        private set
    var opened = 0
        private set
    var closed = 0
        private set

    /** Whether the server has yet to say which settings there are, so that finding nothing is no answer. */
    var awaitsServer = false
        set(value) {
            field = value
            search()
        }

    private val state = MutableStateFlow<SettingsSearchUiState>(SettingsSearchUiState.Idle)
    val results: StateFlow<SettingsSearchUiState> get() = state

    val open: OpenSettingsSearch = {
        opened++
        SettingsSearchSession(
            results = state,
            onEntries = { handed ->
                entries = handed
                search()
            },
            onQuery = { typed ->
                query = typed
                search()
            },
            close = { closed++ },
        )
    }

    private fun search() {
        val words = query.trim()
        val groups =
            entries
                .mapNotNull { entry -> entry.matching(words)?.let { entry.section to it } }
                .groupBy({ it.first }, { it.second })
                .map { [section, matches] -> SettingGroup(section, matches) }
        state.value =
            when {
                words.none { it.isLetterOrDigit() } -> SettingsSearchUiState.Idle
                groups.isNotEmpty() -> SettingsSearchUiState.Results(groups)
                awaitsServer -> SettingsSearchUiState.Waiting
                else -> SettingsSearchUiState.NoMatches(words)
            }
    }

    private fun SettingEntry.matching(words: String): SettingMatch? {
        val inTitle = title.rangeOf(words)
        val inDescription = description?.rangeOf(words).orEmpty()
        val keyword =
            if (inTitle.isEmpty() && inDescription.isEmpty()) {
                keywords.split(", ").firstOrNull { it.contains(words, ignoreCase = true) } ?: return null
            } else {
                null
            }
        return SettingMatch(
            id = id,
            title = title,
            description = description,
            path = if (pages.isEmpty()) [] else listOf(section) + pages,
            titleEmphasis = inTitle,
            descriptionEmphasis = inDescription,
            matchedKeyword = keyword,
        )
    }

    private fun String.rangeOf(words: String): List<EmphasisRange> {
        val at = indexOf(words, ignoreCase = true)
        return if (at < 0) [] else [EmphasisRange(at, at + words.length)]
    }
}

/** A search nobody has typed in, for specs about the rest of Settings. */
internal val NO_SEARCH = SettingsSearch(query = "", results = SettingsSearchUiState.Idle, onQuery = {}, onChoose = {})
