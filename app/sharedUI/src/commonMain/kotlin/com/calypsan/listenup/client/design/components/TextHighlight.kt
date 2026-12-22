package com.calypsan.listenup.client.design.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight

/**
 * Emphasise the first case-insensitive occurrence of [query] inside [text] in the accent colour —
 * the canonical client-side search-match highlight. Returns the plain text unchanged when [query]
 * is blank or absent, so callers can pass it straight into a `Text`.
 *
 * @param text Full label to render.
 * @param query Substring to emphasise (case-insensitive, first match only).
 */
@Composable
fun highlightMatch(
    text: String,
    query: String,
): AnnotatedString {
    val index = text.indexOf(query, ignoreCase = true)
    if (query.isBlank() || index < 0) return AnnotatedString(text)
    return emphasise(text, [index until index + query.length])
}

/**
 * Emphasise [ranges] of [text] as [highlightMatch] does, by weight as well as colour, for a search that says itself
 * which parts matched.
 */
@Composable
internal fun emphasise(
    text: String,
    ranges: List<IntRange>,
): AnnotatedString {
    val style = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold)
    return AnnotatedString(text, ranges.map { AnnotatedString.Range(style, it.first, it.last + 1) })
}
