package com.calypsan.listenup.core

private const val COMBINING_MARKS_START = '\u0300'
private const val COMBINING_MARKS_END = '\u036F'

/**
 * Each lower-case Latin letter that carries a mark, or is a ligature, mapped to its plain spelling. Latin-1
 * Supplement first, then Latin Extended-A. Plain Kotlin on purpose: this module compiles for Kotlin/Native,
 * which has no Unicode normaliser.
 */
private val PLAIN_SPELLING: Map<Char, String> =
    buildMap {
        [
            "àáâãäåāăą" to "a",
            "æ" to "ae",
            "çćĉċč" to "c",
            "ðďđ" to "d",
            "èéêëēĕėęě" to "e",
            "ĝğġģ" to "g",
            "ĥħ" to "h",
            "ìíîïĩīĭįı" to "i",
            "ĳ" to "ij",
            "ĵ" to "j",
            "ķĸ" to "k",
            "ĺļľŀł" to "l",
            "ñńņňŉŋ" to "n",
            "òóôõöøōŏő" to "o",
            "œ" to "oe",
            "ŕŗř" to "r",
            "śŝşšſ" to "s",
            "ß" to "ss",
            "ţťŧ" to "t",
            "þ" to "th",
            "ùúûüũūŭůűų" to "u",
            "ŵ" to "w",
            "ýÿŷ" to "y",
            "źżž" to "z",
        ].forEach { [letters, plain] -> letters.forEach { put(it, plain) } }
    }

/**
 * This character with case and accents set aside, as names and searches compare it: `É` is `e`, `ß` is `ss`,
 * and a combining accent is nothing at all. Other scripts are only lower-cased. The result can be shorter or
 * longer than one character, so a caller that reports positions has to count them in the original text.
 */
fun Char.plainSpelling(): String {
    val lower = lowercaseChar()
    return if (lower in COMBINING_MARKS_START..COMBINING_MARKS_END) "" else PLAIN_SPELLING[lower] ?: lower.toString()
}
