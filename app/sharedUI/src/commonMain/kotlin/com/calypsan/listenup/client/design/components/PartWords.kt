package com.calypsan.listenup.client.design.components

import androidx.compose.runtime.Composable
import com.calypsan.listenup.client.domain.model.NextInSeries
import com.calypsan.listenup.client.domain.readingorder.EntryNote
import com.calypsan.listenup.client.domain.readingorder.partNote
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.part_from
import listenup.composeapp.generated.resources.part_of_the_book
import org.jetbrains.compose.resources.stringResource

/** "from Low Water and Other Stories", which would say nothing under a part called the same as its book. */
@Composable
internal fun fromBook(
    part: String,
    book: String,
): String =
    if (partNote(part, book) == EntryNote.PartOfTheBook) {
        stringResource(Res.string.part_of_the_book)
    } else {
        stringResource(Res.string.part_from, book)
    }

/** Under the name of a story that comes next: the book it is from. Null for a book. */
@Composable
internal fun NextInSeries.fromLine(): String? = part?.let { fromBook(part = it.name, book = title) }
