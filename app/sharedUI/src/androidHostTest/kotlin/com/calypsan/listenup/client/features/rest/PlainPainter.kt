package com.calypsan.listenup.client.features.rest

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp

/** Paints nothing worth looking at, and remembers for whom. */
internal class PlainPainter : RestingPainter {
    val painted = mutableListOf<String>()

    override suspend fun paint(
        book: RestingBook,
        behind: Backdrop?,
    ): RestingPictures {
        painted += book.id
        return RestingPictures(
            bookId = book.id,
            cover = CoverPicture(ImageBitmap(232, 232), 230.dp, 230.dp),
            behind = behind ?: Backdrop.Wall(ImageBitmap(1640, 1093), bookIds = emptySet()),
        )
    }
}
