package com.calypsan.listenup.client.presentation.match

import com.calypsan.listenup.api.dto.match.EditionFormat

/** More narrators than this are named as a "Full cast" rather than listed. */
private const val FULL_CAST_ABOVE = 2

/** What the narrator slot of a candidate line says. */
enum class NarratorCredit {
    /** The narrators' names, comma-separated. */
    Names,

    /** "Full cast". */
    FullCast,

    /** "Narrated by AI": an AI voice reads this edition. */
    Ai,

    /** Nothing: no narrator is known. */
    None,
}

/**
 * The one rule for a candidate's narrator slot, so Android, iOS and web say the same thing.
 *
 * One or two names are listed; more than two read as a full cast. A dramatized edition that lists nobody
 * is a full-cast production, and saying nothing would read as "narrator unknown".
 */
fun narratorCredit(
    narrators: List<String>,
    format: EditionFormat?,
    narratedByAi: Boolean,
): NarratorCredit =
    when {
        narratedByAi -> NarratorCredit.Ai
        narrators.size > FULL_CAST_ABOVE -> NarratorCredit.FullCast
        narrators.isNotEmpty() -> NarratorCredit.Names
        format == EditionFormat.DRAMATIZED -> NarratorCredit.FullCast
        else -> NarratorCredit.None
    }

/**
 * Whether a candidate line names its edition format. It does not when there is none to name, nor when the
 * narrator slot already says "Full cast" only because the edition is dramatized (saying both repeats itself).
 */
fun showsEditionFormat(
    narrators: List<String>,
    format: EditionFormat?,
    narratedByAi: Boolean,
): Boolean = format != null && (narratedByAi || !(narrators.isEmpty() && format == EditionFormat.DRAMATIZED))

/** Whether your copy and a match name the same readers. An AI voice is the same as another, and never a person. */
fun sameNarrators(
    yours: YourCopyUi?,
    theirs: CandidateUi,
): Boolean =
    when {
        yours == null -> false
        yours.narratedByAi || theirs.narratedByAi -> yours.narratedByAi == theirs.narratedByAi
        yours.narrators.isEmpty() -> false
        else -> yours.narrators.map(String::lowercase) == theirs.narrators.map(String::lowercase)
    }
