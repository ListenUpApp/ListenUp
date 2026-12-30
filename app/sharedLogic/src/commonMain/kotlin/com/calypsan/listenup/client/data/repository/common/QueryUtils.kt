package com.calypsan.listenup.client.data.repository.common

/**
 * Utilities for search query handling.
 *
 * Provides consistent query sanitization and FTS5 formatting
 * across all repositories that perform search operations.
 */
internal object QueryUtils {
    /** Maximum allowed query length. */
    const val MAX_QUERY_LENGTH = 100

    /** The shortest run of letters the index holds. */
    private const val TRIGRAM_LENGTH = 3

    /** What may stand right before a word, a tag of formatted text included. */
    private const val BEFORE_WORDS = " \n\"'(-/>\u2018\u201c\u2014"

    /**
     * Sanitize a user-provided search query.
     *
     * - Trims whitespace
     * - Limits length to prevent abuse
     *
     * Unlike an earlier version of this function, no characters are stripped here.
     * FTS5 special characters (quotes, asterisks, parens, colons, punctuation like
     * "." or "-") are made safe by [toFtsQuery]'s per-token quoting, not by removing
     * them — stripping a "." out of "R.R." or a "'" out of "O'Brien" would corrupt
     * the name the user is searching for.
     *
     * @param query Raw user input
     * @param maxLength Maximum allowed length (default 100)
     * @return Sanitized query safe for FTS5
     */
    fun sanitize(
        query: String,
        maxLength: Int = MAX_QUERY_LENGTH,
    ): String =
        query
            .trim()
            .take(maxLength)

    /**
     * Convert a user query to FTS5 prefix-match syntax.
     *
     * Each whitespace-separated token becomes a double-quoted FTS5 string literal
     * with a trailing asterisk for prefix matching: "brandon sanderson" ->
     * `"brandon"* "sanderson"*`. Multiple quoted terms are ANDed together implicitly,
     * preserving the existing multi-token match semantics.
     *
     * Quoting every token — rather than emitting it as a bareword — is what makes
     * this safe for punctuated names. An FTS5 bareword may contain only ASCII
     * alphanumerics, `_`, and codepoints above 127; a "." or "-" or "'" in a bareword
     * aborts the query parser. Inside a quoted string those characters are just
     * literal text, so "George R.R. Martin" becomes `"George"* "R.R."* "Martin"*`
     * instead of failing with a syntax error. A literal `"` in the input is doubled
     * per FTS5's escaping rule so the quoted string stays well-formed; a literal `*`
     * typed by the user lands inside the quotes too, so it is matched as ordinary
     * text rather than acting as a wildcard.
     *
     * @param query Sanitized query (should call [sanitize] first)
     * @return FTS5-formatted query with prefix matching
     */
    fun toFtsQuery(query: String): String =
        query
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .joinToString(" ") { token -> quotePrefixTerm(token) }

    /**
     * An FTS5 query for text in which every word of [query] begins a word; null when no word is long enough for the
     * trigram index to say so.
     *
     * The index knows letters, not words, so each word is asked for right after what usually stands before one, or at
     * the start of a column. Words of one or two letters are left out: they are everywhere, and may be a mistake.
     */
    fun toWordStartQuery(query: String): String? =
        query
            .split(Regex("\\s+"))
            .map { token -> token.trim { !it.isLetterOrDigit() } }
            .filter { it.length >= TRIGRAM_LENGTH }
            .ifEmpty { null }
            ?.joinToString(" AND ") { token ->
                val afterSomething = BEFORE_WORDS.map { sign -> quoted("$sign$token") }
                "(^${quoted(token)} OR ${afterSomething.joinToString(" OR ")})"
            }

    /** Wraps [token] as a double-quoted FTS5 prefix term, doubling any embedded quote. */
    private fun quotePrefixTerm(token: String): String = "${quoted(token)}*"

    private fun quoted(text: String): String = '"' + text.replace("\"", "\"\"") + '"'

    /**
     * Convert to FTS5 query with sanitization in one step.
     *
     * Convenience function combining [sanitize] and [toFtsQuery].
     *
     * @param query Raw user input
     * @return Sanitized FTS5-formatted query
     */
    fun toSanitizedFtsQuery(query: String): String = toFtsQuery(sanitize(query))

    /**
     * A SQL `LIKE` pattern, with `\` as its escape character, for text that has [query] anywhere in it. What `LIKE`
     * would take for a wildcard is an ordinary character. `LIKE` ignores case for A to Z only.
     */
    fun toContainsPattern(query: String): String {
        val literal = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return "%$literal%"
    }
}

/**
 * Extension function for convenient query sanitization.
 */
internal fun String.sanitizeForSearch(maxLength: Int = QueryUtils.MAX_QUERY_LENGTH): String =
    QueryUtils.sanitize(this, maxLength)

/**
 * Extension function to convert to FTS query.
 */
internal fun String.toFtsQuery(): String = QueryUtils.toFtsQuery(this)
