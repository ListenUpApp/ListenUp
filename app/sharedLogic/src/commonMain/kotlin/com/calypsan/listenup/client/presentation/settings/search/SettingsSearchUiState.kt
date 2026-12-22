package com.calypsan.listenup.client.presentation.settings.search

/** What Search in Settings shows for the words typed so far. */
sealed interface SettingsSearchUiState {
    /** Nothing to look for yet: the field is empty, or holds only spaces and punctuation. */
    data object Idle : SettingsSearchUiState

    /**
     * What is typed matches only a Hardcover setting, and the server hasn't said whether this listener has it. Offline,
     * it stays that way.
     */
    data object Waiting : SettingsSearchUiState

    /** No setting this listener can find matches [query], which is what they typed without the spaces around it. */
    data class NoMatches(
        val query: String,
    ) : SettingsSearchUiState

    /** The settings that match, grouped by section, groups and matches both in the order Settings shows them. */
    data class Results(
        val groups: List<SettingGroup>,
    ) : SettingsSearchUiState {
        /** How many settings match, for a screen reader to say. */
        val count: Int get() = groups.sumOf { it.matches.size }
    }
}

/** The matches under one [section] heading. */
data class SettingGroup(
    val section: String,
    val matches: List<SettingMatch>,
)

/**
 * A setting that matches, ready to draw.
 *
 * @property path Where the row is, such as Account, Devices, when it sits on a deeper page. Empty for a row on
 *   Settings itself: its heading already says where it is.
 * @property titleEmphasis The parts of [title] that matched.
 * @property descriptionEmphasis The parts of [description] that matched.
 * @property matchedKeyword The keyword that was needed to find this, so the result can say why it is here; null when
 *   the title and description were enough.
 */
data class SettingMatch(
    val id: SettingId,
    val title: String,
    val description: String?,
    val path: List<String>,
    val titleEmphasis: List<EmphasisRange>,
    val descriptionEmphasis: List<EmphasisRange>,
    val matchedKeyword: String?,
) {
    /** [description] for the Swift Export boundary: a member named `description` collides with `NSObject.description` and is never exported. */
    val descriptionText: String? get() = description
}

/**
 * A part of a text, from [start] up to but not including [end], counted in UTF-16 units: what Kotlin and JavaScript
 * index a string by, and Swift's `utf16` view.
 */
data class EmphasisRange(
    val start: Int,
    val end: Int,
)
