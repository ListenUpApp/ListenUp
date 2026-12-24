package com.calypsan.listenup.domain.readingorder

/**
 * The one rule for the name of a part of a book in a reading order (#1728), shared by client and server: trimmed, and
 * 1..[MAX_LENGTH] characters. Two parts may share a name. A client that suggests a chapter's name has to cut it to fit.
 */
object ReadingOrderPartName {
    /** Longest name a part may have, in UTF-16 chars, after trimming. Chapter names run longer than order names. */
    const val MAX_LENGTH: Int = 200

    /** The trimmed name, or null when it is blank or longer than [MAX_LENGTH]. */
    fun validate(raw: String): String? = raw.trim().takeIf { it.isNotEmpty() && it.length <= MAX_LENGTH }
}
