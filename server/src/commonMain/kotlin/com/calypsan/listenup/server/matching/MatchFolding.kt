package com.calypsan.listenup.server.matching

import com.calypsan.listenup.core.plainSpelling

/**
 * Lower-cases [this] and removes what makes two spellings of one name differ: combining marks, and
 * the precomposed Latin letters that carry them. Catalogues and file tags disagree on accents far
 * more often than they disagree on the person. Other scripts pass through unchanged.
 */
internal fun String.foldForMatching(): String =
    buildString {
        for (char in this@foldForMatching) append(char.plainSpelling())
    }
