package com.calypsan.listenup.client.design.components

import androidx.compose.runtime.Composable
import listenup.composeapp.generated.resources.Res
import listenup.composeapp.generated.resources.book_narrated_by_ai
import listenup.composeapp.generated.resources.library_card_read_by
import org.jetbrains.compose.resources.stringResource

/**
 * Who reads a book, on one line: "Read by Kate Reading", or "Narrated by AI" for a book an AI voice reads. Null when
 * the book names nobody.
 */
@Composable
internal fun narratorLine(
    names: String?,
    narratedByAi: Boolean,
): String? =
    when {
        narratedByAi -> stringResource(Res.string.book_narrated_by_ai)
        names.isNullOrBlank() -> null
        else -> stringResource(Res.string.library_card_read_by, names)
    }
