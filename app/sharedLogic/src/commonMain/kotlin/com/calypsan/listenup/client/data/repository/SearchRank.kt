package com.calypsan.listenup.client.data.repository

/** What a book is called, and by whom: everything a search looks at before it looks at the description. */
internal data class SearchNames(
    val title: String,
    val series: String? = null,
    val author: String? = null,
    val narrator: String? = null,
    /** Anything else it goes by: a subtitle, genres, a pen name. */
    val others: List<String?> = [],
)

/**
 * How well the names answer a search, best first. Who types a title gets that title: nothing that only shares a
 * series, a person or a few letters with the words comes before it.
 */
internal enum class NameMatch {
    TitleIs,
    TitleStarts,
    TitleHasPhrase,
    TitleHasWordsInOrder,
    TitleHasWords,
    Series,
    Author,
    Narrator,

    /** The words are spread over the title, the series, the people and the other names. */
    Names,

    /** The letters are somewhere in the names, but not where a word begins. */
    Letters,
}

/** A place in the order: how well it matches, then, for a title, how little it has besides what was asked for. */
internal data class SearchRank(
    val match: NameMatch,
    val titleLength: Int,
) : Comparable<SearchRank> {
    override fun compareTo(other: SearchRank): Int =
        compareValuesBy(this, other, SearchRank::match, SearchRank::titleLength)
}

/**
 * The words somebody searches for, ready to be compared with names. Case, accents, punctuation and a leading "The",
 * "A" or "An" make no difference, and every word may be unfinished.
 */
internal class SearchWords(
    text: String,
) {
    private val spoken = comparable(text)
    private val bare = withoutArticle(spoken)
    private val words = telling(wordsOf(bare))
    private val run = bare.filterNot { it == ' ' }

    /** Null when the names don't answer it. */
    fun rank(names: SearchNames): SearchRank? {
        if (words.isEmpty()) return null
        val title = comparable(names.title)
        inTitle(title)?.let { return SearchRank(it, titleLength = title.length) }
        return elsewhere(title, names)?.let { SearchRank(it, titleLength = 0) }
    }

    private fun inTitle(title: String): NameMatch? {
        val bareTitle = withoutArticle(title)
        val titleWords = wordsOf(title)
        return when {
            bareTitle == bare || title == spoken || bareTitle.filterNot { it == ' ' } == run -> NameMatch.TitleIs
            bareTitle.startsWith(bare) || title.startsWith(spoken) -> NameMatch.TitleStarts
            " $title".contains(" $bare") -> NameMatch.TitleHasPhrase
            words.beginWordsInOrder(titleWords) -> NameMatch.TitleHasWordsInOrder
            words.beginWordsOf(titleWords) -> NameMatch.TitleHasWords
            else -> null
        }
    }

    private fun elsewhere(
        title: String,
        names: SearchNames,
    ): NameMatch? {
        val series = comparable(names.series)
        val author = comparable(names.author)
        val narrator = comparable(names.narrator)
        if (words.beginWordsOf(wordsOf(series))) return NameMatch.Series
        if (words.beginWordsOf(wordsOf(author))) return NameMatch.Author
        if (words.beginWordsOf(wordsOf(narrator))) return NameMatch.Narrator
        val all = [title, series, author, narrator] + names.others.map(::comparable)
        return when {
            words.beginWordsOf(all.flatMap(::wordsOf)) -> NameMatch.Names

            // Two letters are inside too many words to say anything.
            run.length < FEWEST_LETTERS -> null

            words.all { word -> all.any { word in it } } -> NameMatch.Letters

            all.any { name -> run in name.filterNot { it == ' ' } } -> NameMatch.Letters

            else -> null
        }
    }
}

private const val FEWEST_LETTERS = 3

private fun List<String>.beginWordsOf(words: List<String>): Boolean =
    all { typed -> words.any { it.startsWith(typed) } }

private fun List<String>.beginWordsInOrder(words: List<String>): Boolean {
    var next = 0
    for (word in words) {
        if (next < size && word.startsWith(this[next])) next++
    }
    return next == size
}

/** The small words between two others, which people leave out or mix up. */
private val SmallWords = setOf("a", "an", "and", "at", "by", "for", "in", "of", "on", "or", "the", "to")

/** [words] without the small ones, except the last, which may be the beginning of a longer word. */
private fun telling(words: List<String>): List<String> =
    words.filterIndexed { index, word -> index == words.lastIndex || word !in SmallWords }

private val Articles = ["the ", "a ", "an "]

private fun withoutArticle(text: String): String =
    Articles.firstOrNull { text.startsWith(it) }?.let(text::removePrefix) ?: text

private fun wordsOf(comparable: String): List<String> = comparable.split(' ').filter(String::isNotEmpty)

/**
 * [text] as words with one space between them: no case, no accents, and no punctuation. An apostrophe disappears
 * inside its word ("O'Brien" is "obrien"); any other sign parts two words.
 */
internal fun comparable(text: String?): String {
    if (text.isNullOrEmpty()) return ""
    return buildString(text.length) {
        for (letter in text.lowercase()) {
            when {
                letter.isLetterOrDigit() -> append(Unaccented[letter] ?: letter)
                letter in SIGNS_WITHIN_WORDS -> Unit
                letter == '&' -> append(if (isEmpty() || endsWith(' ')) "and " else " and ")
                isNotEmpty() && !endsWith(' ') -> append(' ')
            }
        }
    }.trimEnd()
}

/** Apostrophes, straight and curly, and the accents that Unicode writes as a sign of their own after the letter. */
private val SIGNS_WITHIN_WORDS = setOf('\'', '\u2018', '\u2019') + ('\u0300'..'\u036f')

/** The accented letters of Latin-1 and Latin Extended-A, in lower case, and what they are without the accent. */
private val Unaccented: Map<Char, String> =
    buildMap {
        for ([plain, accented] in [
            "a" to "àáâãäåāăą",
            "ae" to "æ",
            "c" to "çćĉċč",
            "d" to "ðďđ",
            "e" to "èéêëēĕėęě",
            "g" to "ĝğġģ",
            "h" to "ĥħ",
            "i" to "ìíîïĩīĭįı",
            "ij" to "ĳ",
            "j" to "ĵ",
            "k" to "ķĸ",
            "l" to "ĺļľŀł",
            "n" to "ñńņňŋ",
            "o" to "òóôõöøōŏő",
            "oe" to "œ",
            "r" to "ŕŗř",
            "s" to "śŝşšș",
            "ss" to "ß",
            "t" to "ţťŧț",
            "th" to "þ",
            "u" to "ùúûüũūŭůűų",
            "w" to "ŵ",
            "y" to "ýÿŷ",
            "z" to "źżž",
        ]) {
            for (letter in accented) put(letter, plain)
        }
    }
