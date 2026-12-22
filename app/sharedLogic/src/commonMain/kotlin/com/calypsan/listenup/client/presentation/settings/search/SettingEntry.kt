package com.calypsan.listenup.client.presentation.settings.search

/**
 * One setting as a platform shows it, in the words the listener reads there. A platform hands over its entries in
 * the order its own Settings shows them; results keep that order.
 *
 * @property id Which setting this is.
 * @property title The row's name.
 * @property description The line under the name, or null when the row shows none.
 * @property section The heading the row sits under. Entries with the same section form one group of results.
 * @property pages The titles of the deeper pages that lead to the row, outermost first. Empty for a row on
 *   Settings itself.
 * @property keywords Other words people use for it, separated by commas, as the string catalogue keeps them under
 *   `settings_search.keywords_*`.
 */
data class SettingEntry(
    val id: SettingId,
    val title: String,
    val description: String?,
    val section: String,
    val pages: List<String>,
    val keywords: String,
)
