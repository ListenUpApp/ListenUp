package com.calypsan.listenup.client.localization

import com.calypsan.listenup.client.domain.readingorder.EntryNote
import java.util.Locale

/**
 * This note of a part of a book, for a surface that has no composition to read the catalog in: [partFrom] ("from %1$s")
 * and [partOfTheBook] are the catalog's words. Null for a whole book's note.
 */
internal fun EntryNote.words(
    partFrom: String,
    partOfTheBook: String,
): String? =
    when (this) {
        is EntryNote.FromBook -> partFrom.format(Locale.getDefault(), bookTitle)
        EntryNote.PartOfTheBook -> partOfTheBook
        is EntryNote.OtherSeries, EntryNote.OutsideThisSeries -> null
    }
