package com.calypsan.listenup.client.presentation.settings.search

import com.calypsan.listenup.core.plainSpelling

/** An [entry] with the [keywords] that lead to it: its own, and any it answers to for a hidden row. */
internal data class SearchableSetting(
    val entry: SettingEntry,
    val keywords: List<String>,
)

/**
 * Finds [query] in [settings]. Case and accents don't matter. Every word typed has to be in the title, the
 * description or one keyword, at the start of a word; only when that finds nothing anywhere may it be inside one.
 *
 * [undecided] are settings that may yet turn out to be there. They are never results, but while one of them matches,
 * finding nothing else is no answer: that is [SettingsSearchUiState.Waiting].
 */
internal fun searchSettings(
    settings: List<SearchableSetting>,
    query: String,
    undecided: List<SearchableSetting> = [],
): SettingsSearchUiState {
    val words = SearchText(query).words()
    if (words.isEmpty()) return SettingsSearchUiState.Idle
    val matches = settings.matching(words)
    if (matches.isEmpty()) {
        return if (undecided.matching(words).isEmpty()) {
            SettingsSearchUiState.NoMatches(query.trim())
        } else {
            SettingsSearchUiState.Waiting
        }
    }
    return SettingsSearchUiState.Results(
        matches
            .groupBy(keySelector = { it.first }, valueTransform = { it.second })
            .map { [section, inSection] -> SettingGroup(section = section, matches = inSection) },
    )
}

/** The settings [words] find, each with its section. */
private fun List<SearchableSetting>.matching(words: List<String>): List<Pair<String, SettingMatch>> =
    mapNotNull { it.match(words, WordPart.START) }
        .ifEmpty { mapNotNull { it.match(words, WordPart.ANYWHERE) } }

/** Which part of a word a typed word may match. */
private enum class WordPart { START, ANYWHERE }

/** This setting's section and match, or null when [words] don't find it. */
private fun SearchableSetting.match(
    words: List<String>,
    part: WordPart,
): Pair<String, SettingMatch>? {
    val title = SearchText(entry.title)
    val description = entry.description?.let(::SearchText)
    val [visible, missing] = words.partition { title.has(it, part) || description?.has(it, part) == true }

    // A keyword that says it all explains the match by itself, so nothing else is emphasised: "dark mode" finds Theme
    // for that keyword, not for the "dark" in its description.
    val wholeKeyword = if (missing.isEmpty()) null else keywordWith(words, part)
    val keyword = if (missing.isEmpty()) null else wholeKeyword ?: keywordWith(missing, part) ?: return null
    val emphasised = if (wholeKeyword == null) visible else []

    return entry.section to
        SettingMatch(
            id = entry.id,
            title = entry.title,
            description = entry.description,
            path = if (entry.pages.isEmpty()) [] else [entry.section] + entry.pages,
            titleEmphasis = title.emphasis(emphasised, part),
            descriptionEmphasis = description?.emphasis(emphasised, part).orEmpty(),
            matchedKeyword = keyword,
        )
}

private fun SearchableSetting.keywordWith(
    words: List<String>,
    part: WordPart,
): String? =
    keywords.firstOrNull { keyword ->
        val text = SearchText(keyword)
        words.all { text.has(it, part) }
    }

/**
 * A text with case and accents set aside, remembering where each character came from: "ß" reads as two letters and a
 * combining accent as none, so a position in what is compared isn't a position in what is shown.
 */
private class SearchText(
    private val original: String,
) {
    private val sources = mutableListOf<Int>()
    private val folded =
        buildString {
            original.forEachIndexed { index, char ->
                val plain = char.plainSpelling()
                append(plain)
                repeat(plain.length) { sources += index }
            }
        }

    /** The words in this text, each once. */
    fun words(): List<String> =
        folded
            .map { if (it.isInWord()) it else ' ' }
            .joinToString("")
            .split(' ')
            .filter { it.isNotEmpty() }
            .distinct()

    fun has(
        word: String,
        part: WordPart,
    ): Boolean = positionsOf(word, part).any()

    /** Where [words] are in the original text. Neighbours with only spaces between them read as one. */
    fun emphasis(
        words: List<String>,
        part: WordPart,
    ): List<EmphasisRange> =
        words
            .flatMap { word -> positionsOf(word, part).map { originalRange(it, word.length) } }
            .sortedBy { it.start }
            .fold([]) { merged: List<EmphasisRange>, next ->
                val last = merged.lastOrNull()
                if (last != null && (next.start <= last.end || original.substring(last.end, next.start).isBlank())) {
                    merged.dropLast(1) + EmphasisRange(start = last.start, end = maxOf(last.end, next.end))
                } else {
                    merged + next
                }
            }

    private fun positionsOf(
        word: String,
        part: WordPart,
    ): Sequence<Int> =
        generateSequence(folded.indexOf(word)) { folded.indexOf(word, startIndex = it + 1) }
            .takeWhile { it >= 0 }
            .filter { part == WordPart.ANYWHERE || it == 0 || !folded[it - 1].isInWord() }

    private fun originalRange(
        position: Int,
        length: Int,
    ): EmphasisRange {
        var end = sources[position + length - 1] + 1
        // An accent written as its own character belongs to the letter before it.
        while (end < original.length && original[end].plainSpelling().isEmpty()) end++
        return EmphasisRange(start = sources[position], end = end)
    }
}

/** Letters and digits, and the vowel signs and surrogate halves that some scripts write them with. */
private fun Char.isInWord(): Boolean = isLetterOrDigit() || isSurrogate() || category in WORD_MARKS

private val WORD_MARKS =
    setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK)
