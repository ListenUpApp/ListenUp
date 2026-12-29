package com.calypsan.listenup.client.design.components

import androidx.compose.runtime.Composable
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
    if (part == book) stringResource(Res.string.part_of_the_book) else stringResource(Res.string.part_from, book)
